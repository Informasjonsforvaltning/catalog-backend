package no.fdk.catalogbackend.resource.informationmodel

import co.elastic.clients.elasticsearch.ElasticsearchClient
import no.fdk.catalogbackend.core.search.SearchIndexManager
import no.fdk.catalogbackend.core.search.SearchIndexWorker
import no.fdk.catalogbackend.testsupport.ElasticsearchTestcontainer
import no.fdk.catalogbackend.testsupport.PostgresTestcontainer
import no.fdk.catalogbackend.testsupport.jwt.Access
import no.fdk.catalogbackend.testsupport.jwt.CATALOG_ID
import no.fdk.catalogbackend.testsupport.jwt.JwtToken
import no.fdk.catalogbackend.testsupport.startMockServer
import no.fdk.catalogbackend.testsupport.stopMockServer
import org.hamcrest.Matchers.contains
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
import kotlin.random.Random

@Tag("integration")
@ActiveProfiles("test")
@SpringBootTest
@AutoConfigureMockMvc
@Import(PostgresTestcontainer::class, ElasticsearchTestcontainer::class)
class InformationModelSearchContractTest(
    @param:Autowired val mockMvc: MockMvc,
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

        const val DEVELOPMENT = "http://publications.europa.eu/resource/authority/product-status/DEVELOPMENT"
        const val COMPLETED = "http://publications.europa.eu/resource/authority/product-status/COMPLETED"
    }

    private val word = (1..10).map { 'a' + Random.nextInt(26) }.joinToString("")
    private val created = mutableListOf<String>()

    @AfterEach
    fun deleteModels() {
        if (created.isNotEmpty()) jdbcClient.sql("DELETE FROM information_models WHERE id IN (:ids)").param("ids", created).update()
    }

    private fun register(title: String, status: String? = null, description: String? = null): String {
        val content = listOfNotNull(
            """"title": {"nb": "$title"}""",
            description?.let { """"description": {"en": "$it"}""" },
            status?.let { """"status": "$it"""" },
        ).joinToString(", ")
        val location = mockMvc.post("/catalogs/$CATALOG_ID/information-models") {
            header(HttpHeaders.AUTHORIZATION, "Bearer ${JwtToken(Access.ORG_WRITE)}")
            contentType = MediaType.APPLICATION_JSON
            this.content = """{"content": {$content}}"""
        }.andExpect { status { isCreated() } }.andReturn().response.getHeader(HttpHeaders.LOCATION)!!
        return location.substringAfterLast('/').also { created += it }
    }

    private fun indexNow() {
        worker.drain()
        client.indices().refresh { it.index(manager.alias(INFORMATION_MODEL)) }
    }

    private fun search(body: String): ResultActionsDsl = mockMvc.post("/catalogs/$CATALOG_ID/information-models/search") {
        header(HttpHeaders.AUTHORIZATION, "Bearer ${JwtToken(Access.ORG_READ)}")
        contentType = MediaType.APPLICATION_JSON
        content = body
    }

    @Test
    fun `models are found by title and description, in any language, as full responses`() {
        val byTitle = register("$word informasjonsmodell")
        val byDescription = register("Annen modell", description = "About $word")
        indexNow()

        search("""{"query": "$word"}""").andExpect {
            status { isOk() }
            jsonPath("$.hits[*].id") { value(contains(byTitle, byDescription)) }
            jsonPath("$.hits[0].content.title.nb") { value("$word informasjonsmodell") }
            jsonPath("$.hits[0].version.number") { value("0.1.0") }
            jsonPath("$.page.totalElements") { value(2) }
        }
    }

    @Test
    fun `models filter by status`() {
        val development = register("$word under arbeid", status = DEVELOPMENT)
        register("$word ferdig", status = COMPLETED)
        indexNow()

        search("""{"query": "$word", "filters": {"status": "$DEVELOPMENT"}}""").andExpect {
            status { isOk() }
            jsonPath("$.hits[*].id") { value(contains(development)) }
        }
    }

    @Test
    fun `subjects are not a filter`() {
        search("""{"filters": {"subjects": ["https://www.wikidata.org/entity/Q183560"]}}""").andExpect {
            status { isBadRequest() }
            jsonPath("$.detail") { value("Unknown filter subjects, known: published, status") }
        }
    }

    @Test
    fun `the search page has a named OpenAPI schema`() {
        mockMvc.get("/v3/api-docs").andExpect {
            status { isOk() }
            jsonPath("$.components.schemas.InformationModelSearchPage.properties.hits.items['\$ref']") {
                value("#/components/schemas/InformationModel")
            }
            jsonPath("$.paths['/catalogs/{catalogId}/information-models/search'].post") { exists() }
        }
    }

    @Test
    fun `models are suggested by the start of their title`() {
        val id = register("$word datamodell")
        indexNow()

        mockMvc.get("/catalogs/$CATALOG_ID/information-models/suggestions") {
            header(HttpHeaders.AUTHORIZATION, "Bearer ${JwtToken(Access.ORG_READ)}")
            param("q", "$word data")
        }.andExpect {
            status { isOk() }
            jsonPath("$[*].id") { value(contains(id)) }
            jsonPath("$[0].label.nb") { value("$word datamodell") }
        }
    }
}
