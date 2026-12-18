package no.fdk.catalogbackend.core.web

import com.jayway.jsonpath.JsonPath
import no.fdk.catalogbackend.testsupport.ElasticsearchTestcontainer
import no.fdk.catalogbackend.testsupport.PostgresTestcontainer
import no.fdk.catalogbackend.testsupport.jwt.Access
import no.fdk.catalogbackend.testsupport.jwt.CATALOG_ID
import no.fdk.catalogbackend.testsupport.jwt.JwtToken
import no.fdk.catalogbackend.testsupport.startMockServer
import no.fdk.catalogbackend.testsupport.stopMockServer
import org.junit.jupiter.api.AfterAll
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.BeforeEach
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
import org.springframework.test.web.servlet.delete
import org.springframework.test.web.servlet.get
import org.springframework.test.web.servlet.patch
import org.springframework.test.web.servlet.post
import org.springframework.transaction.annotation.Transactional
import kotlin.test.assertEquals

@Tag("integration")
@ActiveProfiles("test")
@SpringBootTest
@AutoConfigureMockMvc
@Import(PostgresTestcontainer::class, ElasticsearchTestcontainer::class)
@Transactional
class ResourceHistoryContractTest(@param:Autowired val mockMvc: MockMvc, @param:Autowired val jdbcClient: JdbcClient) {
    companion object {
        @JvmStatic
        @BeforeAll
        fun setup() = startMockServer()

        @JvmStatic
        @AfterAll
        fun teardown() = stopMockServer()
    }

    @BeforeEach
    fun emptyCatalogHistory() {
        jdbcClient.sql("DELETE FROM resource_history WHERE catalog_id = :catalogId").param("catalogId", CATALOG_ID).update()
    }

    private fun bearer(access: Access = Access.ORG_WRITE) = "Bearer ${JwtToken(access)}"

    private fun create(pathSegment: String = "fake-resources", title: String = "Title"): String = mockMvc
        .post("/catalogs/$CATALOG_ID/$pathSegment") {
            header(HttpHeaders.AUTHORIZATION, bearer())
            contentType = MediaType.APPLICATION_JSON
            content = """{"content":{"title":"$title"}}"""
        }.andExpect { status { isCreated() } }
        .andReturn()
        .response
        .getHeader(HttpHeaders.LOCATION)!!
        .substringAfterLast("/")

    private fun retitle(id: String, title: String, pathSegment: String = "fake-resources") {
        mockMvc
            .patch("/catalogs/$CATALOG_ID/$pathSegment/$id") {
                header(HttpHeaders.AUTHORIZATION, bearer())
                contentType = MediaType.APPLICATION_JSON
                content = """[{"op":"replace","path":"/content/title","value":"$title"}]"""
            }.andExpect { status { isOk() } }
    }

    private fun get(path: String, access: Access? = Access.ORG_READ): ResultActionsDsl =
        mockMvc.get("/catalogs/$CATALOG_ID$path") { if (access != null) header(HttpHeaders.AUTHORIZATION, bearer(access)) }

    private fun body(path: String): String = get(path).andExpect { status { isOk() } }.andReturn().response.contentAsString

    private fun titles(json: String): List<String> =
        JsonPath.read<List<Any?>>(json, "$.hits[*].operations[?(@.path == '/content/title')].value").map { it.toString() }

    @Test
    fun `a resource's history pages newest first, and oldest first when asked`() {
        val id = create(title = "First")
        retitle(id, "Second")
        retitle(id, "Third")
        create(title = "Other")

        val firstPage = body("/fake-resources/$id/history?size=2")
        val lastPage = body("/fake-resources/$id/history?size=2&page=1")
        val oldestFirst = body("/fake-resources/$id/history?sortOrder=ASC")
        val oldestFirstLowercase = body("/fake-resources/$id/history?sortOrder=asc")

        assertEquals(listOf("Third", "Second"), titles(firstPage))
        assertEquals(mapOf("number" to 0, "size" to 2, "totalElements" to 3, "totalPages" to 2), JsonPath.read(firstPage, "$.page"))
        assertEquals(listOf("First"), titles(lastPage))
        assertEquals(listOf("First", "Second", "Third"), titles(oldestFirst))
        assertEquals(titles(oldestFirst), titles(oldestFirstLowercase))
    }

    @Test
    fun `an entry names the resource, the change and the token's user`() {
        val id = create(title = "First")
        retitle(id, "Second")
        val historyId = JsonPath.read<String>(body("/fake-resources/$id/history"), "$.hits[0].id")

        get("/fake-resources/$id/history/$historyId").andExpect {
            status { isOk() }
            jsonPath("$.id") { value(historyId) }
            jsonPath("$.catalogId") { value(CATALOG_ID) }
            jsonPath("$.resourceId") { value(id) }
            jsonPath("$.person.id") { value("1924782563") }
            jsonPath("$.person.name") { value("TEST USER") }
            jsonPath("$.datetime") { exists() }
            jsonPath("$.operations.length()") { value(1) }
            jsonPath("$.operations[0].op") { value("replace") }
            jsonPath("$.operations[0].path") { value("/content/title") }
            jsonPath("$.operations[0].value") { value("Second") }
        }
    }

    @Test
    fun `the catalog feed holds every resource of the type, newest first`() {
        val a = create(title = "A")
        val b = create(title = "B")
        retitle(a, "A2")
        create("archiving-fake-resources", title = "Archiving")

        val feed = body("/history/fake-resources")
        val paged = body("/history/fake-resources?size=1&page=2")

        assertEquals(listOf(a, b, a), JsonPath.read(feed, "$.hits[*].resourceId"))
        assertEquals(listOf("A2", "B", "A"), titles(feed))
        assertEquals(mapOf("number" to 2, "size" to 1, "totalElements" to 3, "totalPages" to 3), JsonPath.read(paged, "$.page"))
        assertEquals(listOf("A"), titles(paged))
        assertEquals(listOf("Archiving"), titles(body("/history/archiving-fake-resources")))
    }

    @Test
    fun `information models are served by the same routes`() {
        val location = mockMvc
            .post("/catalogs/$CATALOG_ID/information-models") {
                header(HttpHeaders.AUTHORIZATION, bearer())
                contentType = MediaType.APPLICATION_JSON
                content = """{"content":{"title":{"nb":"Modell"}}}"""
            }.andExpect { status { isCreated() } }
            .andReturn()
            .response
            .getHeader(HttpHeaders.LOCATION)!!
        val id = location.substringAfterLast("/")

        get("/information-models/$id/history").andExpect {
            status { isOk() }
            jsonPath("$.hits.length()") { value(1) }
            jsonPath("$.hits[0].resourceId") { value(id) }
        }
        get("/history/information-models").andExpect {
            status { isOk() }
            jsonPath("$.hits[0].resourceId") { value(id) }
        }
    }

    @Test
    fun `unknown types, resources and entries are 404`() {
        val id = create()
        val other = create()
        val historyId = JsonPath.read<String>(body("/fake-resources/$id/history"), "$.hits[0].id")

        get("/history/unknown").andExpect { status { isNotFound() } }
        get("/unknown/$id/history").andExpect { status { isNotFound() } }
        get("/fake-resources/missing/history").andExpect { status { isNotFound() } }
        get("/archiving-fake-resources/$id/history").andExpect { status { isNotFound() } }
        get("/fake-resources/$id/history/unknown").andExpect { status { isNotFound() } }
        get("/fake-resources/$other/history/$historyId").andExpect { status { isNotFound() } }
    }

    @Test
    fun `a deleted resource has no history left`() {
        val id = create()
        mockMvc
            .delete("/catalogs/$CATALOG_ID/fake-resources/$id") { header(HttpHeaders.AUTHORIZATION, bearer()) }
            .andExpect { status { isNoContent() } }

        get("/fake-resources/$id/history").andExpect { status { isNotFound() } }
        get("/history/fake-resources").andExpect { jsonPath("$.page.totalElements") { value(0) } }
    }

    @Test
    fun `bad paging is a 400`() {
        val id = create()
        listOf("page=-1", "page=first", "size=0", "size=101", "sortOrder=up").forEach { query ->
            get("/fake-resources/$id/history?$query").andExpect { status { isBadRequest() } }
            get("/history/fake-resources?$query").andExpect { status { isBadRequest() } }
        }
    }

    @Test
    fun `the paging parameters are documented as query parameters`() {
        val docs = mockMvc.get("/v3/api-docs").andExpect { status { isOk() } }.andReturn().response.contentAsString
        listOf("/catalogs/{catalogId}/history/{pathSegment}", "/catalogs/{catalogId}/{pathSegment}/{id}/history").forEach { path ->
            assertEquals(
                listOf("page", "size", "sortOrder"),
                JsonPath.read<List<String>>(docs, "$.paths['$path'].get.parameters[?(@.in == 'query')].name").sorted(),
            )
            assertEquals(
                listOf(listOf("ASC", "DESC")),
                JsonPath.read<List<List<String>>>(docs, "$.paths['$path'].get.parameters[?(@.name == 'sortOrder')].schema.enum"),
            )
        }
    }

    @Test
    fun `history needs read access to the catalog`() {
        val id = create()
        listOf("/fake-resources/$id/history", "/history/fake-resources").forEach { path ->
            get(path, access = null).andExpect { status { isUnauthorized() } }
            get(path, Access.WRONG_ORG_WRITE).andExpect { status { isForbidden() } }
            get(path, Access.ROOT).andExpect { status { isOk() } }
            get(path, Access.ORG_WRITE).andExpect { status { isOk() } }
        }
    }
}
