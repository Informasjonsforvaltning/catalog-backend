package no.fdk.catalogbackend.core.web

import com.github.tomakehurst.wiremock.client.WireMock.aResponse
import com.github.tomakehurst.wiremock.client.WireMock.post
import com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo
import no.fdk.catalogbackend.testsupport.ElasticsearchTestcontainer
import no.fdk.catalogbackend.testsupport.PostgresTestcontainer
import no.fdk.catalogbackend.testsupport.checkIfIsomorphicAndPrintDiff
import no.fdk.catalogbackend.testsupport.fake.ArchivingFakeResourceRepository
import no.fdk.catalogbackend.testsupport.jwt.Access
import no.fdk.catalogbackend.testsupport.jwt.CATALOG_ID
import no.fdk.catalogbackend.testsupport.jwt.JwtToken
import no.fdk.catalogbackend.testsupport.mockServer
import no.fdk.catalogbackend.testsupport.startMockServer
import no.fdk.catalogbackend.testsupport.stopMockServer
import org.apache.jena.rdf.model.Model
import org.apache.jena.rdf.model.ModelFactory
import org.apache.jena.vocabulary.DCTerms
import org.hamcrest.Matchers.containsString
import org.junit.jupiter.api.AfterAll
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource
import org.slf4j.LoggerFactory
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
import java.io.StringReader
import kotlin.test.assertEquals
import kotlin.test.assertTrue

@Tag("integration")
@ActiveProfiles("test")
@SpringBootTest
@AutoConfigureMockMvc
@Import(PostgresTestcontainer::class, ElasticsearchTestcontainer::class)
class VersionRdfContractTest(@param:Autowired val mockMvc: MockMvc, @param:Autowired val repository: ArchivingFakeResourceRepository) {
    private val logger = LoggerFactory.getLogger(javaClass)

    companion object {
        @JvmStatic
        @BeforeAll
        fun setup() = startMockServer()

        @JvmStatic
        @AfterAll
        fun teardown() = stopMockServer()
    }

    private val base = "/catalogs/$CATALOG_ID/archiving-fake-resources"
    private val host = "http://localhost:5050/archiving-fake-resources"

    @BeforeEach
    fun setUp() {
        repository.deleteAll()
        mockServer().stubFor(post(urlPathEqualTo("/organizations/$CATALOG_ID/datasources")).willReturn(aResponse().withStatus(200)))
        mockServer().stubFor(
            post(urlPathEqualTo("/organizations/$CATALOG_ID/datasources/start-harvesting")).willReturn(aResponse().withStatus(200)),
        )
    }

    private fun bearer() = "Bearer ${JwtToken(Access.ORG_WRITE)}"

    private fun publish(id: String) =
        mockMvc.post("$base/$id/publish") { header(HttpHeaders.AUTHORIZATION, bearer()) }.andExpect { status { isOk() } }

    /** A resource with published versions 1.0.0 ("Title") and 1.0.1 ("Second"). */
    private fun createWithTwoPublishedVersions(): String {
        val id = mockMvc
            .post(base) {
                header(HttpHeaders.AUTHORIZATION, bearer())
                contentType = MediaType.APPLICATION_JSON
                content = """{"content":{"title":"Title"}}"""
            }.andExpect { status { isCreated() } }
            .andReturn()
            .response
            .getHeader(HttpHeaders.LOCATION)!!
            .substringAfterLast("/")
        publish(id)
        createNextVersion(id)
        mockMvc.patch("$base/$id") {
            header(HttpHeaders.AUTHORIZATION, bearer())
            contentType = MediaType.APPLICATION_JSON
            content = """[{"op":"replace","path":"/content/title","value":"Second"}]"""
        }.andExpect { status { isOk() } }
        publish(id)
        return id
    }

    private fun createNextVersion(id: String) =
        mockMvc.post("$base/$id/versions") { header(HttpHeaders.AUTHORIZATION, bearer()) }.andExpect { status { isCreated() } }

    private fun graph(path: String): Model {
        val body = mockMvc
            .get("/graphs$path") { header(HttpHeaders.ACCEPT, "text/turtle") }
            .andExpect { status { isOk() } }
            .andReturn()
            .response
            .contentAsString
        return ModelFactory.createDefaultModel().read(StringReader(body), null, "TURTLE")
    }

    private fun contentLocation(path: String): String? = mockMvc
        .get("/graphs$path") { header(HttpHeaders.ACCEPT, "text/turtle") }
        .andExpect { status { isOk() } }
        .andReturn()
        .response
        .getHeader(HttpHeaders.CONTENT_LOCATION)

    private fun expectNotFound(path: String) =
        mockMvc.get("/graphs$path") { header(HttpHeaders.ACCEPT, "text/turtle") }.andExpect { status { isNotFound() } }

    private fun Model.title(uri: String): String? = getResource(uri).getProperty(DCTerms.title)?.string

    private fun Model.uriSubjects(): Set<String> = listSubjects().toList().mapNotNull { it.uri }.toSet()

    @Test
    fun `the resource graph serves the latest published version under the stored uri`() {
        val id = createWithTwoPublishedVersions()

        val model = graph("/archiving-fake-resources/$id")

        assertEquals("Second", model.title("$host/$id"))
        assertEquals(setOf("$host/$id"), model.uriSubjects())
    }

    @Test
    fun `an earlier published version is served unchanged under the same stored uri`() {
        val id = createWithTwoPublishedVersions()

        val expected = ModelFactory.createDefaultModel().read(
            StringReader(
                requireNotNull(javaClass.classLoader.getResource("rdf/archiving_fake_version.ttl")).readText().replace("{id}", id),
            ),
            null,
            "TURTLE",
        )
        assertTrue(checkIfIsomorphicAndPrintDiff(graph("/archiving-fake-resources/$id?version=1.0.0"), expected, "fake-version", logger))
    }

    @Test
    fun `the latest version is also served when asked for by number under the same stored uri`() {
        val id = createWithTwoPublishedVersions()

        val model = graph("/archiving-fake-resources/$id?version=1.0.1")

        assertEquals("Second", model.title("$host/$id"))
        assertEquals(setOf("$host/$id"), model.uriSubjects())
    }

    @Test
    fun `an open or archived but unpublished version is not served`() {
        val id = createWithTwoPublishedVersions()
        createNextVersion(id)

        expectNotFound("/archiving-fake-resources/$id?version=1.0.2")
        mockMvc.post("$base/$id/archive") { header(HttpHeaders.AUTHORIZATION, bearer()) }.andExpect { status { isOk() } }
        expectNotFound("/archiving-fake-resources/$id?version=1.0.2")

        assertEquals("Second", graph("/archiving-fake-resources/$id").title("$host/$id"))
    }

    @Test
    fun `unpublishing hides every version and publishing again restores them`() {
        val id = createWithTwoPublishedVersions()

        mockMvc.post("$base/$id/unpublish") { header(HttpHeaders.AUTHORIZATION, bearer()) }.andExpect { status { isOk() } }
        expectNotFound("/archiving-fake-resources/$id")
        expectNotFound("/archiving-fake-resources/$id?version=1.0.0")
        expectNotFound("/archiving-fake-resources/$id?version=1.0.1")

        publish(id)
        assertEquals("Second", graph("/archiving-fake-resources/$id").title("$host/$id"))
        assertEquals("Title", graph("/archiving-fake-resources/$id?version=1.0.0").title("$host/$id"))
    }

    @Test
    fun `content location names the version each graph holds`() {
        val id = createWithTwoPublishedVersions()

        assertEquals("/graphs/archiving-fake-resources/$id?version=1.0.1", contentLocation("/archiving-fake-resources/$id"))
        assertEquals("/graphs/archiving-fake-resources/$id?version=1.0.0", contentLocation("/archiving-fake-resources/$id?version=1.0.0"))
        assertEquals("/graphs/archiving-fake-resources/$id?version=1.0.1", contentLocation("/archiving-fake-resources/$id?version=1.0.1"))
    }

    @Test
    fun `content location is exposed to cross-origin callers`() {
        val id = createWithTwoPublishedVersions()

        mockMvc
            .get("/graphs/archiving-fake-resources/$id") {
                header(HttpHeaders.ACCEPT, "text/turtle")
                header(HttpHeaders.ORIGIN, "https://example.org")
            }.andExpect {
                status { isOk() }
                header { string(HttpHeaders.ACCESS_CONTROL_EXPOSE_HEADERS, containsString(HttpHeaders.CONTENT_LOCATION)) }
            }
    }

    @ParameterizedTest
    @ValueSource(strings = ["1.0.2", "2.0.0", "0.1.0"])
    fun `an unknown or never published version is not found`(version: String) {
        val id = createWithTwoPublishedVersions()

        expectNotFound("/archiving-fake-resources/$id?version=$version")
    }

    @ParameterizedTest
    @ValueSource(strings = ["", "1.0", "01.0.0", "1.0.0-rc1", "99999999999.0.0", "-1.0.0", "latest"])
    fun `a malformed version is a bad request`(version: String) {
        val id = createWithTwoPublishedVersions()

        mockMvc
            .get("/graphs/archiving-fake-resources/$id?version=$version") { header(HttpHeaders.ACCEPT, "text/turtle") }
            .andExpect { status { isBadRequest() } }
    }

    @Test
    fun `the catalog graph serves the latest published version of each member`() {
        val id = createWithTwoPublishedVersions()

        assertEquals("Second", graph("/catalogs/$CATALOG_ID/archiving-fake-resources").title("$host/$id"))
    }
}
