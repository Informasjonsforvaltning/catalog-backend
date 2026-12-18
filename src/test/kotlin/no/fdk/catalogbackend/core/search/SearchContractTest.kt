package no.fdk.catalogbackend.core.search

import co.elastic.clients.elasticsearch.ElasticsearchClient
import com.jayway.jsonpath.JsonPath
import no.fdk.catalogbackend.core.publication.PublicationService
import no.fdk.catalogbackend.core.service.CatalogResourceService
import no.fdk.catalogbackend.testsupport.ElasticsearchTestcontainer
import no.fdk.catalogbackend.testsupport.PostgresTestcontainer
import no.fdk.catalogbackend.testsupport.asUser
import no.fdk.catalogbackend.testsupport.fake.FAKE_RESOURCE
import no.fdk.catalogbackend.testsupport.jwt.Access
import no.fdk.catalogbackend.testsupport.jwt.CATALOG_ID
import no.fdk.catalogbackend.testsupport.jwt.JwtToken
import no.fdk.catalogbackend.testsupport.jwt.OTHER_CATALOG_ID
import no.fdk.catalogbackend.testsupport.startMockServer
import no.fdk.catalogbackend.testsupport.stopMockServer
import no.fdk.catalogbackend.testsupport.update
import org.junit.jupiter.api.AfterAll
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc
import org.springframework.context.annotation.Import
import org.springframework.http.HttpHeaders
import org.springframework.http.MediaType
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.test.context.ActiveProfiles
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.ResultActionsDsl
import org.springframework.test.web.servlet.get
import org.springframework.test.web.servlet.post
import tools.jackson.module.kotlin.jacksonObjectMapper
import tools.jackson.module.kotlin.readValue
import kotlin.random.Random
import kotlin.test.assertEquals
import kotlin.test.assertTrue

@Tag("integration")
@ActiveProfiles("test")
@SpringBootTest
@AutoConfigureMockMvc
@Import(PostgresTestcontainer::class, ElasticsearchTestcontainer::class)
class SearchContractTest(
    @param:Autowired val mockMvc: MockMvc,
    @param:Autowired val service: CatalogResourceService,
    @param:Autowired val publicationService: PublicationService,
    @param:Autowired val worker: SearchIndexWorker,
    @param:Autowired val manager: SearchIndexManager,
    @param:Autowired val client: ElasticsearchClient,
    @param:Autowired val jdbcClient: JdbcClient,
) {
    companion object {
        @JvmStatic
        @BeforeAll
        fun setup() = startMockServer()

        @JvmStatic
        @AfterAll
        fun teardown() = stopMockServer()
    }

    private val word = (1..10).map { 'a' + Random.nextInt(26) }.joinToString("")
    private val created = mutableListOf<String>()

    @AfterEach
    fun deleteResources() {
        if (created.isNotEmpty()) {
            jdbcClient.sql("DELETE FROM fake_resources WHERE id IN (:ids)").param("ids", created).update()
            jdbcClient.sql("DELETE FROM resource_history WHERE resource_id IN (:ids)").param("ids", created).update()
        }
    }

    private fun register(title: String, description: String? = null, catalogId: String = CATALOG_ID): String =
        asUser { service.register(FAKE_RESOURCE, catalogId, mapOf("title" to title, "description" to description)).resource.id }
            .also { created += it }

    private fun indexNow() {
        worker.drain()
        client.indices().refresh { it.index(manager.alias(FAKE_RESOURCE)) }
    }

    private fun search(body: String, access: Access = Access.ORG_READ): ResultActionsDsl =
        mockMvc.post("/catalogs/$CATALOG_ID/fake-resources/search") {
            header(HttpHeaders.AUTHORIZATION, "Bearer ${JwtToken(access)}")
            contentType = MediaType.APPLICATION_JSON
            content = body
        }

    private fun hits(body: String): Map<String, Any?> {
        val json = search(body).andExpect { status { isOk() } }.andReturn().response.contentAsString
        return jacksonObjectMapper().readValue(json)
    }

    @Suppress("UNCHECKED_CAST")
    private fun ids(page: Map<String, Any?>): List<String> = (page["hits"] as List<Map<String, Any?>>).map { it["id"] as String }

    @Suppress("UNCHECKED_CAST")
    private fun meta(page: Map<String, Any?>) = page["page"] as Map<String, Any?>

    @Test
    fun `search needs read access to the catalog`() {
        mockMvc.post("/catalogs/$CATALOG_ID/fake-resources/search") {
            contentType = MediaType.APPLICATION_JSON
            content = "{}"
        }.andExpect { status { isUnauthorized() } }

        search("{}", Access.WRONG_ORG_WRITE).andExpect { status { isForbidden() } }
    }

    @Test
    fun `a whole phrase ranks above the start of a word, and a word that does not match leaves the resource out`() {
        val prefixOnly = register("$word personalia")
        val phrase = register("$word person")
        register("$word annet")
        indexNow()

        val page = hits("""{"query": "$word person"}""")

        assertEquals(listOf(phrase, prefixOnly), ids(page))
        assertEquals(2, meta(page)["totalElements"])
    }

    @Test
    fun `text fields are searched with their weight, title above description`() {
        val inDescription = register("Noe annet", description = "$word beskrivelse")
        val inTitle = register("$word tittel")
        indexNow()

        assertEquals(listOf(inTitle, inDescription), ids(hits("""{"query": "$word"}""")))
    }

    @Test
    fun `a hit is exactly what GET returns for the resource`() {
        val id = register("$word exact", description = "Same as GET")
        indexNow()

        @Suppress("UNCHECKED_CAST")
        val hit = (hits("""{"query": "$word"}""")["hits"] as List<Map<String, Any?>>).single()
        val get = mockMvc.get("/catalogs/$CATALOG_ID/fake-resources/$id") {
            header(HttpHeaders.AUTHORIZATION, "Bearer ${JwtToken(Access.ORG_READ)}")
        }.andReturn().response.contentAsString

        assertEquals(jacksonObjectMapper().readValue<Map<String, Any?>>(get), hit)
    }

    @Test
    fun `another catalog's resources are never found`() {
        val own = register("$word own")
        register("$word other", catalogId = OTHER_CATALOG_ID)
        indexNow()

        assertEquals(listOf(own), ids(hits("""{"query": "$word"}""")))
    }

    @Test
    fun `filters on published and on the type's own fields`() {
        val published = register("$word published")
        val draft = register("$word draft")
        asUser { publicationService.publish(FAKE_RESOURCE, CATALOG_ID, published) }
        indexNow()

        assertEquals(listOf(published), ids(hits("""{"query": "$word", "filters": {"published": true}}""")))
        assertEquals(listOf(draft), ids(hits("""{"query": "$word", "filters": {"published": false}}""")))
        assertEquals(listOf(draft), ids(hits("""{"query": "$word", "filters": {"title": ["$word draft"]}}""")))
    }

    @Test
    fun `hits sort by title and page without overlap`() {
        val (b, c, a) = listOf("Bravo", "Charlie", "Alfa").map { register("$word $it") }
        indexNow()
        val sorted = """"query": "$word", "sort": {"field": "TITLE"}, "size": 2"""

        val first = hits("""{$sorted, "page": 0}""")
        val second = hits("""{$sorted, "page": 1}""")

        assertEquals(listOf(a, b), ids(first))
        assertEquals(listOf(c), ids(second))
        assertEquals(mapOf("number" to 0, "size" to 2, "totalElements" to 3, "totalPages" to 2), meta(first))
        assertEquals(listOf(c, b, a), ids(hits("""{"query": "$word", "sort": {"field": "TITLE", "direction": "DESC"}}""")))
    }

    @Test
    fun `a change is found after the outbox is drained, and a deleted resource no longer is`() {
        val id = register("$word before")
        indexNow()
        asUser { service.update(FAKE_RESOURCE, CATALOG_ID, id, mapOf("title" to "$word after")) }
        indexNow()

        assertEquals(listOf(id), ids(hits("""{"query": "$word after"}""")))
        assertTrue(ids(hits("""{"query": "$word before"}""")).isEmpty())

        asUser { service.delete(FAKE_RESOURCE, CATALOG_ID, id) }
        indexNow()
        assertTrue(ids(hits("""{"query": "$word"}""")).isEmpty())
    }

    @Test
    fun `bad searches are rejected`() {
        search("""{"filters": {"status": ["x"]}}""").andExpect {
            status { isBadRequest() }
            jsonPath("$.detail") { value("Unknown filter status, known: published, title") }
        }
        search("""{"filters": {"published": "yes"}}""").andExpect { status { isBadRequest() } }
        search("""{"filters": {"title": true}}""").andExpect {
            status { isBadRequest() }
            jsonPath("$.detail") { value("Filter title takes a string or a list of strings") }
        }
        search("""{"size": 101}""").andExpect { status { isBadRequest() } }
        search("""{"sort": {"field": "NOPE"}}""").andExpect { status { isBadRequest() } }
    }

    @Test
    fun `an empty body lists the catalog's resources`() {
        register("$word listed")
        indexNow()

        val page = hits("{}")

        assertEquals(0, meta(page)["number"])
        assertEquals(20, meta(page)["size"])
        assertTrue((meta(page)["totalElements"] as Number).toLong() >= 1)
        JsonPath.read<List<String>>(jacksonObjectMapper().writeValueAsString(page), "$.hits[*].catalogId").forEach {
            assertEquals(CATALOG_ID, it)
        }
    }

    @Test
    fun `search is unavailable while the type has no index`() {
        val alias = manager.alias(FAKE_RESOURCE)
        client.indices().get { it.index(SearchIndexLayout.physicalPattern(alias)) }.indices().keys
            .forEach { index -> client.indices().delete { it.index(index) } }
        try {
            search("{}").andExpect {
                status { isServiceUnavailable() }
                jsonPath("$.detail") { value("Search is unavailable, try again later") }
            }
        } finally {
            manager.rebuild(FAKE_RESOURCE)
        }
    }

    private fun suggest(query: String, published: Boolean? = null, access: Access = Access.ORG_READ): ResultActionsDsl =
        mockMvc.get("/catalogs/$CATALOG_ID/fake-resources/suggestions") {
            header(HttpHeaders.AUTHORIZATION, "Bearer ${JwtToken(access)}")
            param("q", query)
            published?.let { param("published", it.toString()) }
        }

    private fun suggestions(query: String, published: Boolean? = null): List<Map<String, Any?>> =
        jacksonObjectMapper().readValue(suggest(query, published).andExpect { status { isOk() } }.andReturn().response.contentAsString)

    @Test
    fun `suggestions find labels by what was typed so far`() {
        val id = register("$word forslag")
        register("$word forslag", catalogId = OTHER_CATALOG_ID)
        indexNow()

        assertEquals(
            listOf(
                mapOf(
                    "id" to id,
                    "published" to false,
                    "label" to mapOf("nb" to "$word forslag", "nn" to null, "en" to null, "no" to null),
                ),
            ),
            suggestions(word.take(6)),
        )
        assertEquals(listOf(id), suggestions("$word fors").map { it["id"] })
        assertTrue(suggestions("$word annet").isEmpty())
    }

    @Test
    fun `suggestions filter on published`() {
        val published = register("$word publisert")
        val draft = register("$word utkast")
        asUser { publicationService.publish(FAKE_RESOURCE, CATALOG_ID, published) }
        indexNow()

        assertEquals(listOf(published), suggestions(word, published = true).map { it["id"] })
        assertEquals(listOf(draft), suggestions(word, published = false).map { it["id"] })
    }

    @Test
    fun `a malformed document in the index is left out of suggestions`() {
        val id = register("$word gyldig")
        indexNow()
        val alias = manager.alias(FAKE_RESOURCE)
        val malformed = "malformed-$word"
        client.index { it.index(alias).id(malformed).document(mapOf("catalogId" to CATALOG_ID, "label" to mapOf("nb" to "$word ugyldig"))) }
        client.indices().refresh { it.index(alias) }
        try {
            assertEquals(listOf(id), suggestions(word).map { it["id"] })
        } finally {
            client.delete { it.index(alias).id(malformed) }
        }
    }

    @Test
    fun `suggestions need read access, and a blank query suggests nothing`() {
        suggest(word, access = Access.WRONG_ORG_WRITE).andExpect { status { isForbidden() } }
        assertTrue(suggestions("  ").isEmpty())
    }
}
