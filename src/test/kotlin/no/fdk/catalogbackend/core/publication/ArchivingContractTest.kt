package no.fdk.catalogbackend.core.publication

import com.github.tomakehurst.wiremock.client.WireMock.aResponse
import com.github.tomakehurst.wiremock.client.WireMock.post
import com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor
import com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo
import no.fdk.catalogbackend.testsupport.PostgresTestcontainer
import no.fdk.catalogbackend.testsupport.fake.ArchivingFakeResourceRepository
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
import org.springframework.test.web.servlet.delete
import org.springframework.test.web.servlet.get
import org.springframework.test.web.servlet.patch
import org.springframework.test.web.servlet.post
import kotlin.test.assertTrue

@Tag("integration")
@ActiveProfiles("test")
@SpringBootTest
@AutoConfigureMockMvc
@Import(PostgresTestcontainer::class)
class ArchivingContractTest(@param:Autowired val mockMvc: MockMvc, @param:Autowired val repository: ArchivingFakeResourceRepository) {
    companion object {
        @JvmStatic
        @BeforeAll
        fun setup() = startMockServer()

        @JvmStatic
        @AfterAll
        fun teardown() = stopMockServer()
    }

    private val base = "/catalogs/$CATALOG_ID/archiving-fake-resources"

    @BeforeEach
    fun setUp() {
        repository.deleteAll()
        mockServer().resetRequests()
        mockServer().stubFor(post(urlPathEqualTo("/organizations/$CATALOG_ID/datasources")).willReturn(aResponse().withStatus(200)))
        mockServer().stubFor(
            post(urlPathEqualTo("/organizations/$CATALOG_ID/datasources/start-harvesting")).willReturn(aResponse().withStatus(200)),
        )
    }

    private fun bearer() = "Bearer ${JwtToken(Access.ORG_WRITE)}"

    private fun createPublished(): String {
        val id = mockMvc
            .post(base) {
                header(HttpHeaders.AUTHORIZATION, bearer())
                contentType = MediaType.APPLICATION_JSON
                content = """{"title":"Title"}"""
            }.andExpect { status { isCreated() } }
            .andReturn()
            .response
            .getHeader(HttpHeaders.LOCATION)!!
            .substringAfterLast("/")
        mockMvc
            .post("$base/$id/publish") { header(HttpHeaders.AUTHORIZATION, bearer()) }
            .andExpect {
                status { isOk() }
                jsonPath("$.version.major") { value(1) }
                jsonPath("$.archived") { value(true) }
            }
        mockServer().resetRequests()
        return id
    }

    private fun patch(id: String, path: String, value: String) = mockMvc.patch("$base/$id") {
        header(HttpHeaders.AUTHORIZATION, bearer())
        contentType = MediaType.APPLICATION_JSON
        content = """[{"op":"replace","path":"$path","value":"$value"}]"""
    }

    private fun createVersion(id: String): String = mockMvc
        .post("$base/$id/versions") { header(HttpHeaders.AUTHORIZATION, bearer()) }
        .andExpect { status { isCreated() } }
        .andReturn()
        .response
        .getHeader(HttpHeaders.LOCATION)!!

    private fun verifyHarvests(count: Int) =
        mockServer().verify(count, postRequestedFor(urlPathEqualTo("/organizations/$CATALOG_ID/datasources/start-harvesting")))

    @Test
    fun `content of an archived version cannot be patched`() {
        val id = createPublished()

        patch(id, "/title", "Changed").andExpect { status { isBadRequest() } }
    }

    @Test
    fun `working fields of an archived version can be patched without a harvest`() {
        val id = createPublished()

        patch(id, "/internalNote", "Checked").andExpect {
            status { isOk() }
            jsonPath("$.internalNote") { value("Checked") }
            jsonPath("$.title") { value("Title") }
            jsonPath("$.archived") { value(true) }
        }

        verifyHarvests(0)
    }

    @Test
    fun `the next version is created once and conflicts while open`() {
        val id = createPublished()

        val location = createVersion(id)

        assertTrue(location.startsWith("$base/$id/versions/"))
        mockMvc.get("$base/$id") { header(HttpHeaders.AUTHORIZATION, bearer()) }.andExpect {
            status { isOk() }
            jsonPath("$.version.patch") { value(1) }
            jsonPath("$.archived") { value(false) }
            jsonPath("$.published") { value(true) }
        }
        mockMvc.post("$base/$id/versions") { header(HttpHeaders.AUTHORIZATION, bearer()) }.andExpect {
            status { isConflict() }
        }
    }

    @Test
    fun `editing an unpublished next version of a published resource does not trigger harvest`() {
        val id = createPublished()
        createVersion(id)

        patch(id, "/title", "Draft").andExpect { status { isOk() } }

        verifyHarvests(0)
    }

    @Test
    fun `publishing the next version of a published resource triggers harvest`() {
        val id = createPublished()
        createVersion(id)

        mockMvc.post("$base/$id/publish") { header(HttpHeaders.AUTHORIZATION, bearer()) }.andExpect {
            status { isOk() }
            jsonPath("$.version.patch") { value(1) }
            jsonPath("$.archived") { value(true) }
        }

        verifyHarvests(1)
    }

    @Test
    fun `deleting the next version returns to the archived version`() {
        val id = createPublished()
        val location = createVersion(id)

        mockMvc.delete(location) { header(HttpHeaders.AUTHORIZATION, bearer()) }.andExpect { status { isNoContent() } }
        mockMvc.get("$base/$id") { header(HttpHeaders.AUTHORIZATION, bearer()) }.andExpect {
            status { isOk() }
            jsonPath("$.version.patch") { value(0) }
            jsonPath("$.archived") { value(true) }
        }
        mockMvc.delete(location) { header(HttpHeaders.AUTHORIZATION, bearer()) }.andExpect { status { isNotFound() } }
    }

    @Test
    fun `archiving without publishing freezes the content and does not harvest`() {
        val id = mockMvc
            .post(base) {
                header(HttpHeaders.AUTHORIZATION, bearer())
                contentType = MediaType.APPLICATION_JSON
                content = """{"title":"Title"}"""
            }.andExpect { status { isCreated() } }
            .andReturn()
            .response
            .getHeader(HttpHeaders.LOCATION)!!
            .substringAfterLast("/")

        mockMvc.post("$base/$id/archive") { header(HttpHeaders.AUTHORIZATION, bearer()) }.andExpect {
            status { isOk() }
            jsonPath("$.archived") { value(true) }
            jsonPath("$.published") { value(false) }
        }
        patch(id, "/title", "Changed").andExpect { status { isBadRequest() } }
        mockMvc.post("$base/$id/archive") { header(HttpHeaders.AUTHORIZATION, bearer()) }.andExpect { status { isBadRequest() } }

        verifyHarvests(0)
    }

    @Test
    fun `a resource with an archived version cannot be deleted`() {
        val id = createPublished()

        mockMvc.delete("$base/$id") { header(HttpHeaders.AUTHORIZATION, bearer()) }.andExpect { status { isBadRequest() } }
        mockMvc.get("$base/$id") { header(HttpHeaders.AUTHORIZATION, bearer()) }.andExpect { status { isOk() } }
    }
}
