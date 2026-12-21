package no.fdk.catalogbackend.resource.informationmodel

import com.jayway.jsonpath.JsonPath
import no.fdk.catalogbackend.config.ApplicationProperties
import no.fdk.catalogbackend.core.history.ResourceHistoryStore
import no.fdk.catalogbackend.core.model.HistoryPerson
import no.fdk.catalogbackend.core.model.JsonPatchOperation
import no.fdk.catalogbackend.core.model.OpEnum
import no.fdk.catalogbackend.core.model.SortDirection
import no.fdk.catalogbackend.testsupport.ElasticsearchTestcontainer
import no.fdk.catalogbackend.testsupport.PostgresTestcontainer
import no.fdk.catalogbackend.testsupport.jwt.Access
import no.fdk.catalogbackend.testsupport.jwt.CATALOG_ID
import no.fdk.catalogbackend.testsupport.jwt.JwtToken
import no.fdk.catalogbackend.testsupport.jwt.OTHER_CATALOG_ID
import no.fdk.catalogbackend.testsupport.startMockServer
import no.fdk.catalogbackend.testsupport.stopMockServer
import org.hamcrest.Matchers.containsInAnyOrder
import org.hamcrest.Matchers.containsString
import org.hamcrest.Matchers.hasItem
import org.hamcrest.Matchers.not
import org.junit.jupiter.api.AfterAll
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc
import org.springframework.context.annotation.Import
import org.springframework.http.HttpHeaders
import org.springframework.http.MediaType
import org.springframework.test.context.ActiveProfiles
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.delete
import org.springframework.test.web.servlet.get
import org.springframework.test.web.servlet.patch
import org.springframework.test.web.servlet.post
import org.springframework.transaction.annotation.Transactional
import kotlin.test.assertEquals
import kotlin.test.assertTrue

@Tag("integration")
@ActiveProfiles("test")
@SpringBootTest
@AutoConfigureMockMvc
@Import(PostgresTestcontainer::class, ElasticsearchTestcontainer::class)
@Transactional
class InformationModelContractTest(
    @param:Autowired val mockMvc: MockMvc,
    @param:Autowired val applicationProperties: ApplicationProperties,
    @param:Autowired val historyStore: ResourceHistoryStore,
) {
    companion object {
        @JvmStatic
        @BeforeAll
        fun setup() = startMockServer()

        @JvmStatic
        @AfterAll
        fun teardown() = stopMockServer()
    }

    private fun bearer(access: Access = Access.ORG_WRITE) = "Bearer ${JwtToken(access)}"

    private fun createModel(body: String = minimalModelJson()): String = mockMvc
        .post("/catalogs/$CATALOG_ID/information-models") {
            header(HttpHeaders.AUTHORIZATION, bearer())
            contentType = MediaType.APPLICATION_JSON
            content = body
        }.andExpect {
            status { isCreated() }
        }
        .andReturn()
        .response
        .getHeader(HttpHeaders.LOCATION)!!

    private fun minimalModelJson() =
        """
        {
          "content": {
            "title": {"nb": "Modell"},
            "description": {"nb": "Modellbeskrivelse"}
          }
        }
        """.trimIndent()

    @Test
    fun `location of a registered model is exposed to cross-origin callers`() {
        val response = mockMvc
            .post("/catalogs/$CATALOG_ID/information-models") {
                header(HttpHeaders.AUTHORIZATION, bearer())
                header(HttpHeaders.ORIGIN, "https://example.org")
                contentType = MediaType.APPLICATION_JSON
                content = minimalModelJson()
            }.andExpect {
                status { isCreated() }
                header { exists(HttpHeaders.LOCATION) }
            }.andReturn()
            .response

        // Compare whole names: "Location" is also a substring of "Content-Location".
        val exposed = response.getHeaders(HttpHeaders.ACCESS_CONTROL_EXPOSE_HEADERS).flatMap { it.split(",") }.map { it.trim() }
        assertTrue(HttpHeaders.LOCATION in exposed, "Exposed headers were $exposed")
    }

    @Test
    fun `full crud lifecycle`() {
        val location = createModel()
        assertTrue(location.startsWith("/catalogs/$CATALOG_ID/information-models/"))
        val id = location.substringAfterLast("/")

        mockMvc
            .get(location) { header(HttpHeaders.AUTHORIZATION, bearer(Access.ORG_READ)) }
            .andExpect {
                status { isOk() }
                jsonPath("$.content.title.nb") { value("Modell") }
                jsonPath("$.content.description.nb") { value("Modellbeskrivelse") }
                jsonPath("$.published") { value(false) }
                jsonPath("$.uri") { value("${applicationProperties.resourceIdentifierHost}/information-models/$id") }
            }

        mockMvc
            .patch(location) {
                header(HttpHeaders.AUTHORIZATION, bearer())
                contentType = MediaType.APPLICATION_JSON
                content = """[{"op":"replace","path":"/content/title/nb","value":"Oppdatert"}]"""
            }.andExpect {
                status { isOk() }
                jsonPath("$.content.title.nb") { value("Oppdatert") }
            }

        mockMvc
            .patch(location) {
                header(HttpHeaders.AUTHORIZATION, bearer())
                contentType = MediaType.APPLICATION_JSON
                content =
                    """[{"op":"add","path":"/content/status","value":"http://publications.europa.eu/resource/authority/product-status/PRODUCTION"}]"""
            }.andExpect {
                status { isOk() }
                jsonPath("$.content.status") { value("http://publications.europa.eu/resource/authority/product-status/PRODUCTION") }
            }

        mockMvc
            .patch(location) {
                header(HttpHeaders.AUTHORIZATION, bearer())
                contentType = MediaType.APPLICATION_JSON
                content =
                    """[{"op":"replace","path":"/content/status","value":"http://publications.europa.eu/resource/authority/product-status/PHASED_OUT"}]"""
            }.andExpect {
                status { isOk() }
                jsonPath("$.content.status") { value("http://publications.europa.eu/resource/authority/product-status/PHASED_OUT") }
            }

        mockMvc
            .patch(location) {
                header(HttpHeaders.AUTHORIZATION, bearer())
                contentType = MediaType.APPLICATION_JSON
                content = """[{"op":"remove","path":"/content/status"}]"""
            }.andExpect {
                status { isOk() }
                jsonPath("$.content.status") { doesNotExist() }
            }

        mockMvc
            .patch(location) {
                header(HttpHeaders.AUTHORIZATION, bearer())
                contentType = MediaType.APPLICATION_JSON
                content = """[{"op":"add","path":"/content/homepage","value":"https://example.com/models/model-1"}]"""
            }.andExpect {
                status { isOk() }
                jsonPath("$.content.homepage") { value("https://example.com/models/model-1") }
            }

        mockMvc
            .patch(location) {
                header(HttpHeaders.AUTHORIZATION, bearer())
                contentType = MediaType.APPLICATION_JSON
                content = """[{"op":"replace","path":"/content/homepage","value":"https://example.com/models/updated"}]"""
            }.andExpect {
                status { isOk() }
                jsonPath("$.content.homepage") { value("https://example.com/models/updated") }
            }

        mockMvc
            .patch(location) {
                header(HttpHeaders.AUTHORIZATION, bearer())
                contentType = MediaType.APPLICATION_JSON
                content = """[{"op":"remove","path":"/content/homepage"}]"""
            }.andExpect {
                status { isOk() }
                jsonPath("$.content.homepage") { doesNotExist() }
            }

        mockMvc
            .patch(location) {
                header(HttpHeaders.AUTHORIZATION, bearer())
                contentType = MediaType.APPLICATION_JSON
                content = """[{"op":"add","path":"/content/creator","value":"https://example.com/organizations/910244132"}]"""
            }.andExpect {
                status { isOk() }
                jsonPath("$.content.creator") { value("https://example.com/organizations/910244132") }
            }

        mockMvc
            .patch(location) {
                header(HttpHeaders.AUTHORIZATION, bearer())
                contentType = MediaType.APPLICATION_JSON
                content = """[{"op":"replace","path":"/content/creator","value":"https://example.com/organizations/123456789"}]"""
            }.andExpect {
                status { isOk() }
                jsonPath("$.content.creator") { value("https://example.com/organizations/123456789") }
            }

        mockMvc
            .patch(location) {
                header(HttpHeaders.AUTHORIZATION, bearer())
                contentType = MediaType.APPLICATION_JSON
                content = """[{"op":"remove","path":"/content/creator"}]"""
            }.andExpect {
                status { isOk() }
                jsonPath("$.content.creator") { doesNotExist() }
            }

        mockMvc
            .patch(location) {
                header(HttpHeaders.AUTHORIZATION, bearer())
                contentType = MediaType.APPLICATION_JSON
                content =
                    """[{"op":"add","path":"/content/relations","value":[{"type":"http://purl.org/dc/terms/replaces","source":"https://example.com/information-models/old"}]}]"""
            }.andExpect {
                status { isOk() }
                jsonPath("$.content.relations.length()") { value(1) }
                jsonPath("$.content.relations[0].type") { value("http://purl.org/dc/terms/replaces") }
                jsonPath("$.content.relations[0].source") { value("https://example.com/information-models/old") }
            }

        mockMvc
            .patch(location) {
                header(HttpHeaders.AUTHORIZATION, bearer())
                contentType = MediaType.APPLICATION_JSON
                content =
                    """[{"op":"replace","path":"/content/relations","value":[{"type":"http://purl.org/dc/terms/isReplacedBy","source":"https://example.com/information-models/new"},{"type":"http://purl.org/dc/terms/hasPart","source":"https://example.com/information-models/part"}]}]"""
            }.andExpect {
                status { isOk() }
                jsonPath("$.content.relations.length()") { value(2) }
                jsonPath("$.content.relations[0].type") { value("http://purl.org/dc/terms/isReplacedBy") }
                jsonPath("$.content.relations[1].source") { value("https://example.com/information-models/part") }
            }

        mockMvc
            .patch(location) {
                header(HttpHeaders.AUTHORIZATION, bearer())
                contentType = MediaType.APPLICATION_JSON
                content = """[{"op":"remove","path":"/content/relations"}]"""
            }.andExpect {
                status { isOk() }
                jsonPath("$.content.relations") { doesNotExist() }
            }

        mockMvc
            .patch(location) {
                header(HttpHeaders.AUTHORIZATION, bearer())
                contentType = MediaType.APPLICATION_JSON
                content =
                    """[{"op":"add","path":"/content/hasFormat","value":[{"title":{"nb":"PNG-visning"},"language":"http://publications.europa.eu/resource/authority/language/NOB","format":"http://publications.europa.eu/resource/authority/file-type/PNG","seeAlso":"https://example.com/models/model-1.png"}]}]"""
            }.andExpect {
                status { isOk() }
                jsonPath("$.content.hasFormat.length()") { value(1) }
                jsonPath("$.content.hasFormat[0].title.nb") { value("PNG-visning") }
                jsonPath("$.content.hasFormat[0].seeAlso") { value("https://example.com/models/model-1.png") }
            }

        mockMvc
            .patch(location) {
                header(HttpHeaders.AUTHORIZATION, bearer())
                contentType = MediaType.APPLICATION_JSON
                content =
                    """[{"op":"replace","path":"/content/hasFormat","value":[{"title":{"nb":"JSON Schema"},"format":"http://publications.europa.eu/resource/authority/file-type/JSON","seeAlso":"https://example.com/models/model-1.json"}]}]"""
            }.andExpect {
                status { isOk() }
                jsonPath("$.content.hasFormat.length()") { value(1) }
                jsonPath("$.content.hasFormat[0].title.nb") { value("JSON Schema") }
                jsonPath("$.content.hasFormat[0].seeAlso") { value("https://example.com/models/model-1.json") }
            }

        mockMvc
            .patch(location) {
                header(HttpHeaders.AUTHORIZATION, bearer())
                contentType = MediaType.APPLICATION_JSON
                content = """[{"op":"remove","path":"/content/hasFormat"}]"""
            }.andExpect {
                status { isOk() }
                jsonPath("$.content.hasFormat") { doesNotExist() }
            }

        mockMvc
            .patch(location) {
                header(HttpHeaders.AUTHORIZATION, bearer())
                contentType = MediaType.APPLICATION_JSON
                content = """[{"op":"add","path":"/content/issued","value":"2026-01-10"}]"""
            }.andExpect {
                status { isOk() }
                jsonPath("$.content.issued") { value("2026-01-10") }
            }

        mockMvc
            .patch(location) {
                header(HttpHeaders.AUTHORIZATION, bearer())
                contentType = MediaType.APPLICATION_JSON
                content = """[{"op":"replace","path":"/content/issued","value":"2026-02-01"}]"""
            }.andExpect {
                status { isOk() }
                jsonPath("$.content.issued") { value("2026-02-01") }
            }

        mockMvc
            .patch(location) {
                header(HttpHeaders.AUTHORIZATION, bearer())
                contentType = MediaType.APPLICATION_JSON
                content = """[{"op":"remove","path":"/content/issued"}]"""
            }.andExpect {
                status { isOk() }
                jsonPath("$.content.issued") { doesNotExist() }
            }

        mockMvc
            .patch(location) {
                header(HttpHeaders.AUTHORIZATION, bearer())
                contentType = MediaType.APPLICATION_JSON
                content = """[{"op":"add","path":"/content/modified","value":"2026-03-15"}]"""
            }.andExpect {
                status { isOk() }
                jsonPath("$.content.modified") { value("2026-03-15") }
            }

        mockMvc
            .patch(location) {
                header(HttpHeaders.AUTHORIZATION, bearer())
                contentType = MediaType.APPLICATION_JSON
                content = """[{"op":"replace","path":"/content/modified","value":"2026-04-01"}]"""
            }.andExpect {
                status { isOk() }
                jsonPath("$.content.modified") { value("2026-04-01") }
            }

        mockMvc
            .patch(location) {
                header(HttpHeaders.AUTHORIZATION, bearer())
                contentType = MediaType.APPLICATION_JSON
                content = """[{"op":"remove","path":"/content/modified"}]"""
            }.andExpect {
                status { isOk() }
                jsonPath("$.content.modified") { doesNotExist() }
            }

        mockMvc
            .get("/catalogs/$CATALOG_ID/information-models") {
                header(HttpHeaders.AUTHORIZATION, bearer(Access.ORG_READ))
            }.andExpect {
                status { isOk() }
                jsonPath("$.length()") { value(1) }
            }

        mockMvc
            .delete(location) { header(HttpHeaders.AUTHORIZATION, bearer()) }
            .andExpect { status { isNoContent() } }

        mockMvc
            .get(location) { header(HttpHeaders.AUTHORIZATION, bearer(Access.ORG_READ)) }
            .andExpect { status { isNotFound() } }
    }

    @Test
    fun `versions are listed and looked up by version id`() {
        val location = createModel()
        val id = location.substringAfterLast("/")
        mockMvc
            .patch(location) {
                header(HttpHeaders.AUTHORIZATION, bearer())
                contentType = MediaType.APPLICATION_JSON
                content = """[{"op":"replace","path":"/version/number","value":"2.3.4"}]"""
            }.andExpect { status { isOk() } }

        val versionId = mockMvc
            .get("$location/versions") { header(HttpHeaders.AUTHORIZATION, bearer(Access.ORG_READ)) }
            .andExpect {
                status { isOk() }
                jsonPath("$.length()") { value(1) }
                jsonPath("$[0].resourceId") { value(id) }
                jsonPath("$[0].number") { value("2.3.4") }
                jsonPath("$[0].published") { value(false) }
                jsonPath("$[0].archived") { value(false) }
                jsonPath("$[0].latestPublished") { value(false) }
            }.andReturn()
            .response
            .contentAsString
            .let { JsonPath.read<String>(it, "$[0].id") }

        mockMvc
            .get("$location/versions/$versionId") { header(HttpHeaders.AUTHORIZATION, bearer(Access.ORG_READ)) }
            .andExpect {
                status { isOk() }
                jsonPath("$.id") { value(id) }
                jsonPath("$.content.title.nb") { value("Modell") }
                jsonPath("$.version.number") { value("2.3.4") }
            }
    }

    @Test
    fun `an unknown version or one of another resource is not found`() {
        val location = createModel()
        val otherVersionId = mockMvc
            .get("${createModel()}/versions") { header(HttpHeaders.AUTHORIZATION, bearer(Access.ORG_READ)) }
            .andReturn()
            .response
            .contentAsString
            .let { JsonPath.read<String>(it, "$[0].id") }

        mockMvc
            .get("$location/versions/unknown") { header(HttpHeaders.AUTHORIZATION, bearer(Access.ORG_READ)) }
            .andExpect { status { isNotFound() } }
        mockMvc
            .get("$location/versions/$otherVersionId") { header(HttpHeaders.AUTHORIZATION, bearer(Access.ORG_READ)) }
            .andExpect { status { isNotFound() } }
        mockMvc
            .get("/catalogs/$CATALOG_ID/information-models/unknown/versions") { header(HttpHeaders.AUTHORIZATION, bearer(Access.ORG_READ)) }
            .andExpect { status { isNotFound() } }
    }

    @Test
    fun `version routes require read access to the catalog`() {
        val location = createModel()

        mockMvc.get("$location/versions").andExpect { status { isUnauthorized() } }
        mockMvc.get("$location/versions/any").andExpect { status { isUnauthorized() } }
        mockMvc
            .get("$location/versions") { header(HttpHeaders.AUTHORIZATION, bearer(Access.WRONG_ORG_WRITE)) }
            .andExpect { status { isForbidden() } }
        mockMvc
            .get("$location/versions/any") { header(HttpHeaders.AUTHORIZATION, bearer(Access.WRONG_ORG_WRITE)) }
            .andExpect { status { isForbidden() } }
    }

    @Test
    fun `registration may set the first version number`() {
        val location = createModel("""{"version":{"number":"1.2.0"},"content":{"title":{"nb":"Modell"}}}""")

        mockMvc
            .get(location) { header(HttpHeaders.AUTHORIZATION, bearer(Access.ORG_READ)) }
            .andExpect {
                status { isOk() }
                jsonPath("$.version.number") { value("1.2.0") }
                jsonPath("$.content.title.nb") { value("Modell") }
                jsonPath("$.content.version") { doesNotExist() }
            }
    }

    @Test
    fun `a registration without a version number starts at 0_1_0`() {
        val location = createModel()

        mockMvc
            .get(location) { header(HttpHeaders.AUTHORIZATION, bearer(Access.ORG_READ)) }
            .andExpect { jsonPath("$.version.number") { value("0.1.0") } }
    }

    @Test
    fun `a malformed version number is rejected on registration and patch`() {
        mockMvc
            .post("/catalogs/$CATALOG_ID/information-models") {
                header(HttpHeaders.AUTHORIZATION, bearer())
                contentType = MediaType.APPLICATION_JSON
                content = """{"version":{"number":"1.2"},"content":{"title":{"nb":"Modell"}}}"""
            }.andExpect { status { isBadRequest() } }

        mockMvc
            .patch(createModel()) {
                header(HttpHeaders.AUTHORIZATION, bearer())
                contentType = MediaType.APPLICATION_JSON
                content = """[{"op":"replace","path":"/version/number","value":"1.2"}]"""
            }.andExpect { status { isBadRequest() } }
    }

    @Test
    fun `the response separates the resource state from the version state`() {
        val location = createModel()
        mockMvc
            .post("$location/publish") { header(HttpHeaders.AUTHORIZATION, bearer()) }
            .andExpect {
                status { isOk() }
                jsonPath("$.published") { value(true) }
                jsonPath("$.publishedDate") { exists() }
                jsonPath("$.latestPublishedVersionId") { exists() }
                jsonPath("$.version.published") { value(true) }
                jsonPath("$.version.publishedDate") { exists() }
                jsonPath("$.version.latestPublished") { value(true) }
                jsonPath("$.version.archived") { value(false) }
            }
    }

    @Test
    fun `a model without a title or with an invalid uri is not published`() {
        val location = createModel("""{"content":{"description":{"nb":"Uten tittel"},"homepage":"example.com"}}""")

        mockMvc
            .post("$location/publish") { header(HttpHeaders.AUTHORIZATION, bearer()) }
            .andExpect {
                status { isBadRequest() }
                jsonPath("$.detail") { value(containsString("/content/title is required")) }
                jsonPath("$.detail") { value(containsString("/content/homepage is not a valid absolute URI: example.com")) }
            }
        mockMvc
            .get(location) { header(HttpHeaders.AUTHORIZATION, bearer(Access.ORG_READ)) }
            .andExpect { jsonPath("$.published") { value(false) } }
    }

    @Test
    fun `a null list entry is rejected on register and patch, so the validator never sees one`() {
        mockMvc
            .post("/catalogs/$CATALOG_ID/information-models") {
                header(HttpHeaders.AUTHORIZATION, bearer())
                contentType = MediaType.APPLICATION_JSON
                content = """{"content":{"title":{"nb":"Modell"},"contactPoints":[null]}}"""
            }.andExpect { status { isBadRequest() } }

        val location = createModel()
        mockMvc
            .patch(location) {
                header(HttpHeaders.AUTHORIZATION, bearer())
                contentType = MediaType.APPLICATION_JSON
                content = """[{"op":"add","path":"/content/contactPoints","value":[null]}]"""
            }.andExpect { status { isBadRequest() } }
    }

    @Test
    fun `a published model cannot be patched into an unpublishable state`() {
        val location = createModel()
        mockMvc.post("$location/publish") { header(HttpHeaders.AUTHORIZATION, bearer()) }.andExpect { status { isOk() } }

        mockMvc
            .patch(location) {
                header(HttpHeaders.AUTHORIZATION, bearer())
                contentType = MediaType.APPLICATION_JSON
                content = """[{"op":"add","path":"/content/homepage","value":"example.com"}]"""
            }.andExpect { status { isBadRequest() } }
        mockMvc
            .get(location) { header(HttpHeaders.AUTHORIZATION, bearer(Access.ORG_READ)) }
            .andExpect { jsonPath("$.content.homepage") { doesNotExist() } }
    }

    @Test
    fun `only content and the version number can be patched`() {
        val location = createModel()

        listOf("/id", "/published", "/uri", "/latestPublishedVersionId", "/version/archived", "/version/id", "/version").forEach { path ->
            mockMvc
                .patch(location) {
                    header(HttpHeaders.AUTHORIZATION, bearer())
                    contentType = MediaType.APPLICATION_JSON
                    content = """[{"op":"replace","path":"$path","value":"x"}]"""
                }.andExpect { status { isBadRequest() } }
        }
    }

    @Test
    fun `the openapi document names the information model schemas`() {
        mockMvc
            .get("/v3/api-docs")
            .andExpect {
                status { isOk() }
                jsonPath("$.components.schemas.InformationModel.properties.content['\$ref']") {
                    value("#/components/schemas/InformationModelValues")
                }
                jsonPath("$.components.schemas.InformationModel.properties.version['\$ref']") {
                    value("#/components/schemas/ResourceVersionInfo")
                }
                jsonPath("$.components.schemas.InformationModelRegistration.properties.content['\$ref']") {
                    value("#/components/schemas/InformationModelValues")
                }
                jsonPath("$.components.schemas.ResourceVersionInfo.properties.number.type") { value("string") }
                jsonPath(
                    "$.paths['/catalogs/{catalogId}/information-models/{id}'].get.responses['200'].content['application/json'].schema['\$ref']",
                ) {
                    value("#/components/schemas/InformationModel")
                }
            }
    }

    @Test
    fun `count endpoint scopes non-root callers to their organizations`() {
        createModel()
        mockMvc
            .post("/catalogs/$OTHER_CATALOG_ID/information-models") {
                header(HttpHeaders.AUTHORIZATION, bearer(Access.WRONG_ORG_WRITE))
                contentType = MediaType.APPLICATION_JSON
                content = """{"content":{"title":{"nb":"Other"}}}"""
            }.andExpect { status { isCreated() } }

        mockMvc
            .get("/catalogs/count") { header(HttpHeaders.AUTHORIZATION, bearer(Access.ORG_READ)) }
            .andExpect {
                status { isOk() }
                jsonPath("$[*].catalogId") { value(containsInAnyOrder(CATALOG_ID)) }
                jsonPath("$[*].catalogId") { value(not(hasItem(OTHER_CATALOG_ID))) }
                jsonPath("$[?(@.catalogId == '$CATALOG_ID')].counts.${INFORMATION_MODEL.key}") { value(hasItem(1)) }
            }

        mockMvc
            .get("/catalogs/count") { header(HttpHeaders.AUTHORIZATION, bearer(Access.ROOT)) }
            .andExpect {
                status { isOk() }
                jsonPath("$[*].catalogId") { value(containsInAnyOrder(CATALOG_ID, OTHER_CATALOG_ID)) }
                jsonPath("$[?(@.catalogId == '$CATALOG_ID')].counts.${INFORMATION_MODEL.key}") { value(hasItem(1)) }
                jsonPath("$[?(@.catalogId == '$OTHER_CATALOG_ID')].counts.${INFORMATION_MODEL.key}") { value(hasItem(1)) }
            }
    }

    @Test
    fun `registering and patching a model records its history under the token's user`() {
        val id = createModel().substringAfterLast("/")
        mockMvc
            .patch("/catalogs/$CATALOG_ID/information-models/$id") {
                header(HttpHeaders.AUTHORIZATION, bearer())
                contentType = MediaType.APPLICATION_JSON
                content =
                    """[{"op":"replace","path":"/content/title/nb","value":"Oppdatert"},{"op":"replace","path":"/version/number","value":"0.2.0"}]"""
            }.andExpect { status { isOk() } }

        val history = historyStore.page(INFORMATION_MODEL, CATALOG_ID, id, page = 0, size = 10, direction = SortDirection.ASC).hits

        assertEquals(
            listOf(
                setOf(
                    JsonPatchOperation(OpEnum.ADD, "/version/number", "0.1.0"),
                    JsonPatchOperation(OpEnum.ADD, "/content/title", mapOf("nb" to "Modell")),
                    JsonPatchOperation(OpEnum.ADD, "/content/description", mapOf("nb" to "Modellbeskrivelse")),
                ),
                setOf(
                    JsonPatchOperation(OpEnum.REPLACE, "/version/number", "0.2.0"),
                    JsonPatchOperation(OpEnum.REPLACE, "/content/title/nb", "Oppdatert"),
                ),
            ),
            history.map { it.operations.toSet() },
        )
        assertTrue(history.all { it.person == HistoryPerson("1924782563", null, "TEST USER") })
    }
}
