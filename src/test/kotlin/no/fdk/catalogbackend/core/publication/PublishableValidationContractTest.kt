package no.fdk.catalogbackend.core.publication

import com.github.tomakehurst.wiremock.client.WireMock.aResponse
import com.github.tomakehurst.wiremock.client.WireMock.post
import com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor
import com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo
import no.fdk.catalogbackend.testsupport.ElasticsearchTestcontainer
import no.fdk.catalogbackend.testsupport.PostgresTestcontainer
import no.fdk.catalogbackend.testsupport.fake.ArchivingFakeResourceRepository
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

/** The fake types require a title to publish or archive, see `requireTitle`. */
@Tag("integration")
@ActiveProfiles("test")
@SpringBootTest
@AutoConfigureMockMvc
@Import(PostgresTestcontainer::class, ElasticsearchTestcontainer::class)
class PublishableValidationContractTest(
    @param:Autowired val mockMvc: MockMvc,
    @param:Autowired val fakeRepository: FakeResourceRepository,
    @param:Autowired val archivingRepository: ArchivingFakeResourceRepository,
) {
    companion object {
        @JvmStatic
        @BeforeAll
        fun setup() = startMockServer()

        @JvmStatic
        @AfterAll
        fun teardown() = stopMockServer()
    }

    private val fakes = "/catalogs/$CATALOG_ID/fake-resources"
    private val archivingFakes = "/catalogs/$CATALOG_ID/archiving-fake-resources"

    @BeforeEach
    fun setUp() {
        fakeRepository.deleteAll()
        archivingRepository.deleteAll()
        mockServer().resetRequests()
        mockServer().stubFor(post(urlPathEqualTo("/organizations/$CATALOG_ID/datasources")).willReturn(aResponse().withStatus(200)))
        mockServer().stubFor(
            post(urlPathEqualTo("/organizations/$CATALOG_ID/datasources/start-harvesting")).willReturn(aResponse().withStatus(200)),
        )
    }

    private fun bearer() = "Bearer ${JwtToken(Access.ORG_WRITE)}"

    private fun register(base: String, content: String): String = mockMvc
        .post(base) {
            header(HttpHeaders.AUTHORIZATION, bearer())
            contentType = MediaType.APPLICATION_JSON
            this.content = """{"content":$content}"""
        }.andExpect { status { isCreated() } }
        .andReturn()
        .response
        .getHeader(HttpHeaders.LOCATION)!!
        .substringAfterLast("/")

    private fun publish(base: String, id: String) = mockMvc.post("$base/$id/publish") { header(HttpHeaders.AUTHORIZATION, bearer()) }

    private fun archive(id: String) = mockMvc.post("$archivingFakes/$id/archive") { header(HttpHeaders.AUTHORIZATION, bearer()) }

    private fun patch(base: String, id: String, operation: String) = mockMvc.patch("$base/$id") {
        header(HttpHeaders.AUTHORIZATION, bearer())
        contentType = MediaType.APPLICATION_JSON
        content = "[$operation]"
    }

    private fun get(path: String) = mockMvc.get(path) { header(HttpHeaders.AUTHORIZATION, bearer()) }

    private fun verifyHarvests(count: Int) =
        mockServer().verify(count, postRequestedFor(urlPathEqualTo("/organizations/$CATALOG_ID/datasources/start-harvesting")))

    @Test
    fun `an invalid open version of an archivable type is neither published nor renumbered`() {
        val id = register(archivingFakes, """{"description":"No title"}""")

        publish(archivingFakes, id).andExpect { status { isBadRequest() } }

        get("$archivingFakes/$id").andExpect {
            status { isOk() }
            jsonPath("$.published") { value(false) }
            jsonPath("$.version.number") { value("0.1.0") }
            jsonPath("$.version.archived") { value(false) }
            jsonPath("$.version.published") { value(false) }
        }
        get("$archivingFakes/$id/history").andExpect { jsonPath("$.page.totalElements") { value(1) } }
        verifyHarvests(0)

        patch(archivingFakes, id, """{"op":"add","path":"/content/title","value":"Title"}""").andExpect { status { isOk() } }
        publish(archivingFakes, id).andExpect {
            status { isOk() }
            jsonPath("$.version.number") { value("1.0.0") }
            jsonPath("$.version.archived") { value(true) }
        }
    }

    @Test
    fun `an invalid version cannot be archived`() {
        val id = register(archivingFakes, """{"description":"No title"}""")

        archive(id).andExpect { status { isBadRequest() } }

        get("$archivingFakes/$id").andExpect { jsonPath("$.version.archived") { value(false) } }
    }

    @Test
    fun `an invalid non-archivable resource is not published`() {
        val id = register(fakes, """{"description":"No title"}""")

        publish(fakes, id).andExpect { status { isBadRequest() } }

        get("$fakes/$id").andExpect {
            jsonPath("$.published") { value(false) }
            jsonPath("$.version.published") { value(false) }
        }
        verifyHarvests(0)
    }

    @Test
    fun `a published non-archivable resource cannot be patched into an unpublishable state`() {
        val id = register(fakes, """{"title":"Title"}""")
        publish(fakes, id).andExpect { status { isOk() } }
        mockServer().resetRequests()

        patch(fakes, id, """{"op":"remove","path":"/content/title"}""").andExpect { status { isBadRequest() } }

        get("$fakes/$id").andExpect { jsonPath("$.content.title") { value("Title") } }
        verifyHarvests(0)
    }

    @Test
    fun `an unpublished resource may be patched into an unpublishable state`() {
        val id = register(fakes, """{"title":"Title"}""")

        patch(fakes, id, """{"op":"remove","path":"/content/title"}""").andExpect {
            status { isOk() }
            jsonPath("$.content.title") { doesNotExist() }
        }
    }
}
