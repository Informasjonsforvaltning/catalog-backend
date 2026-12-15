package no.fdk.catalogbackend.core.publication

import com.github.tomakehurst.wiremock.client.WireMock.aResponse
import com.github.tomakehurst.wiremock.client.WireMock.containing
import com.github.tomakehurst.wiremock.client.WireMock.equalToJson
import com.github.tomakehurst.wiremock.client.WireMock.post
import com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor
import com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo
import com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo
import com.jayway.jsonpath.JsonPath
import no.fdk.catalogbackend.testsupport.ElasticsearchTestcontainer
import no.fdk.catalogbackend.testsupport.PostgresTestcontainer
import no.fdk.catalogbackend.testsupport.fake.FakeResourceRepository
import no.fdk.catalogbackend.testsupport.jwt.Access
import no.fdk.catalogbackend.testsupport.jwt.CATALOG_ID
import no.fdk.catalogbackend.testsupport.jwt.JwtToken
import no.fdk.catalogbackend.testsupport.mockServer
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
import org.springframework.test.context.ActiveProfiles
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.get
import org.springframework.test.web.servlet.patch
import org.springframework.test.web.servlet.post
import java.time.Instant
import kotlin.test.assertEquals

@Tag("integration")
@ActiveProfiles("test")
@SpringBootTest
@AutoConfigureMockMvc
@Import(PostgresTestcontainer::class, ElasticsearchTestcontainer::class)
class PublicationContractTest(@param:Autowired val mockMvc: MockMvc, @param:Autowired val fakeResourceRepository: FakeResourceRepository) {
    companion object {
        @JvmStatic
        @BeforeAll
        fun setup() = startMockServer()

        @JvmStatic
        @AfterAll
        fun teardown() = stopMockServer()
    }

    @BeforeEach
    fun setUp() {
        fakeResourceRepository.deleteAll()
        mockServer().resetRequests()
        mockServer().stubFor(
            post(urlPathEqualTo("/organizations/$CATALOG_ID/datasources"))
                .willReturn(aResponse().withStatus(200)),
        )
        mockServer().stubFor(
            post(urlPathEqualTo("/organizations/$CATALOG_ID/datasources/start-harvesting"))
                .willReturn(aResponse().withStatus(200)),
        )
    }

    private fun bearer() = "Bearer ${JwtToken(Access.ORG_WRITE)}"

    private fun createResource(title: String = "Title"): String {
        val location = mockMvc
            .post("/catalogs/$CATALOG_ID/fake-resources") {
                header(HttpHeaders.AUTHORIZATION, bearer())
                contentType = MediaType.APPLICATION_JSON
                content = """{"content":{"title":"$title"}}"""
            }.andExpect { status { isCreated() } }
            .andReturn()
            .response
            .getHeader(HttpHeaders.LOCATION)!!
        return location.substringAfterLast("/")
    }

    @Test
    fun `first publish registers a data source and triggers harvest`() {
        val id = createResource()

        mockMvc
            .post("/catalogs/$CATALOG_ID/fake-resources/$id/publish") {
                header(HttpHeaders.AUTHORIZATION, bearer())
            }.andExpect {
                status { isOk() }
                jsonPath("$.published") { value(true) }
                jsonPath("$.publishedDate") { exists() }
            }

        mockServer().verify(
            postRequestedFor(urlEqualTo("/organizations/$CATALOG_ID/datasources"))
                .withHeader(HttpHeaders.CONTENT_TYPE, containing("application/json"))
                .withHeader(HttpHeaders.AUTHORIZATION, containing("Bearer "))
                .withRequestBody(
                    equalToJson(
                        """
                        {
                          "dataSourceType": "FAKE-AP-NO",
                          "dataType": "fake",
                          "url": "http://localhost:5050/graphs/catalogs/$CATALOG_ID/fake-resources",
                          "acceptHeaderValue": "text/turtle",
                          "publisherId": "$CATALOG_ID",
                          "description": "Automatically generated data source for $CATALOG_ID"
                        }
                        """.trimIndent(),
                    ),
                ),
        )
        mockServer().verify(
            postRequestedFor(urlEqualTo("/organizations/$CATALOG_ID/datasources/start-harvesting"))
                .withRequestBody(
                    equalToJson(
                        """
                        {
                          "url": "http://localhost:5050/graphs/catalogs/$CATALOG_ID/fake-resources",
                          "dataType": "fake"
                        }
                        """.trimIndent(),
                    ),
                ),
        )
    }

    @Test
    fun `second publish in the same catalog only triggers harvest`() {
        val first = createResource("One")
        val second = createResource("Two")

        mockMvc
            .post("/catalogs/$CATALOG_ID/fake-resources/$first/publish") {
                header(HttpHeaders.AUTHORIZATION, bearer())
            }.andExpect { status { isOk() } }

        mockServer().resetRequests()

        mockMvc
            .post("/catalogs/$CATALOG_ID/fake-resources/$second/publish") {
                header(HttpHeaders.AUTHORIZATION, bearer())
            }.andExpect { status { isOk() } }

        mockServer().verify(0, postRequestedFor(urlEqualTo("/organizations/$CATALOG_ID/datasources")))
        mockServer().verify(
            1,
            postRequestedFor(urlEqualTo("/organizations/$CATALOG_ID/datasources/start-harvesting")),
        )
    }

    @Test
    fun `publishing an already published resource is a bad request`() {
        val id = createResource()
        mockMvc
            .post("/catalogs/$CATALOG_ID/fake-resources/$id/publish") {
                header(HttpHeaders.AUTHORIZATION, bearer())
            }.andExpect { status { isOk() } }

        mockMvc
            .post("/catalogs/$CATALOG_ID/fake-resources/$id/publish") {
                header(HttpHeaders.AUTHORIZATION, bearer())
            }.andExpect { status { isBadRequest() } }
    }

    @Test
    fun `republish keeps the original publishedDate`() {
        val id = createResource()
        val firstPublishedDate = Instant.parse(
            JsonPath.read<String>(
                mockMvc
                    .post("/catalogs/$CATALOG_ID/fake-resources/$id/publish") {
                        header(HttpHeaders.AUTHORIZATION, bearer())
                    }.andExpect {
                        status { isOk() }
                        jsonPath("$.publishedDate") { exists() }
                    }.andReturn()
                    .response
                    .contentAsString,
                "$.publishedDate",
            ),
        )

        mockMvc
            .post("/catalogs/$CATALOG_ID/fake-resources/$id/unpublish") {
                header(HttpHeaders.AUTHORIZATION, bearer())
            }.andExpect { status { isOk() } }

        val republishedDate = Instant.parse(
            JsonPath.read<String>(
                mockMvc
                    .post("/catalogs/$CATALOG_ID/fake-resources/$id/publish") {
                        header(HttpHeaders.AUTHORIZATION, bearer())
                    }.andExpect {
                        status { isOk() }
                        jsonPath("$.published") { value(true) }
                    }.andReturn()
                    .response
                    .contentAsString,
                "$.publishedDate",
            ),
        )

        assertEquals(firstPublishedDate, republishedDate)
    }

    @Test
    fun `unpublish triggers harvest and rejects a second unpublish`() {
        val id = createResource()
        mockMvc
            .post("/catalogs/$CATALOG_ID/fake-resources/$id/publish") {
                header(HttpHeaders.AUTHORIZATION, bearer())
            }.andExpect { status { isOk() } }

        mockServer().resetRequests()

        mockMvc
            .post("/catalogs/$CATALOG_ID/fake-resources/$id/unpublish") {
                header(HttpHeaders.AUTHORIZATION, bearer())
            }.andExpect {
                status { isOk() }
                jsonPath("$.published") { value(false) }
                jsonPath("$.publishedDate") { exists() }
            }

        mockServer().verify(
            1,
            postRequestedFor(urlEqualTo("/organizations/$CATALOG_ID/datasources/start-harvesting")),
        )

        mockMvc
            .post("/catalogs/$CATALOG_ID/fake-resources/$id/unpublish") {
                header(HttpHeaders.AUTHORIZATION, bearer())
            }.andExpect { status { isBadRequest() } }
    }

    @Test
    fun `a non-archivable resource has one version, listed and served by id`() {
        val id = createResource()
        val base = "/catalogs/$CATALOG_ID/fake-resources/$id"
        mockMvc.post("$base/publish") { header(HttpHeaders.AUTHORIZATION, bearer()) }.andExpect { status { isOk() } }

        val versionId = mockMvc
            .get("$base/versions") { header(HttpHeaders.AUTHORIZATION, "Bearer ${JwtToken(Access.ORG_READ)}") }
            .andExpect {
                status { isOk() }
                jsonPath("$.length()") { value(1) }
                jsonPath("$[0].number") { value("0.1.0") }
                jsonPath("$[0].published") { value(true) }
                jsonPath("$[0].archived") { value(false) }
                jsonPath("$[0].latestPublished") { value(true) }
            }.andReturn()
            .response
            .contentAsString
            .let { JsonPath.read<String>(it, "$[0].id") }

        mockMvc
            .get("$base/versions/$versionId") { header(HttpHeaders.AUTHORIZATION, "Bearer ${JwtToken(Access.ORG_READ)}") }
            .andExpect {
                status { isOk() }
                jsonPath("$.id") { value(id) }
                jsonPath("$.latestPublishedVersionId") { value(versionId) }
                jsonPath("$.version.id") { value(versionId) }
                jsonPath("$.content.title") { value("Title") }
            }
    }

    @Test
    fun `patching a published resource re-triggers harvest`() {
        val id = createResource()
        mockMvc
            .post("/catalogs/$CATALOG_ID/fake-resources/$id/publish") {
                header(HttpHeaders.AUTHORIZATION, bearer())
            }.andExpect { status { isOk() } }

        mockServer().resetRequests()

        mockMvc
            .patch("/catalogs/$CATALOG_ID/fake-resources/$id") {
                header(HttpHeaders.AUTHORIZATION, bearer())
                contentType = MediaType.APPLICATION_JSON
                content = """[{"op":"replace","path":"/content/title","value":"Updated"}]"""
            }.andExpect {
                status { isOk() }
                jsonPath("$.content.title") { value("Updated") }
            }

        mockServer().verify(
            1,
            postRequestedFor(urlEqualTo("/organizations/$CATALOG_ID/datasources/start-harvesting")),
        )
    }

    @Test
    fun `patching an unpublished resource does not trigger harvest`() {
        val id = createResource()
        mockServer().resetRequests()

        mockMvc
            .patch("/catalogs/$CATALOG_ID/fake-resources/$id") {
                header(HttpHeaders.AUTHORIZATION, bearer())
                contentType = MediaType.APPLICATION_JSON
                content = """[{"op":"replace","path":"/content/title","value":"Draft"}]"""
            }.andExpect { status { isOk() } }

        mockServer().verify(
            0,
            postRequestedFor(urlPathEqualTo("/organizations/$CATALOG_ID/datasources/start-harvesting")),
        )
    }
}
