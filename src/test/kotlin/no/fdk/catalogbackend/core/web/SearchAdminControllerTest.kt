package no.fdk.catalogbackend.core.web

import no.fdk.catalogbackend.core.model.ResourceType
import no.fdk.catalogbackend.core.search.SearchIndexManager
import no.fdk.catalogbackend.core.search.SearchRebuildLease
import no.fdk.catalogbackend.core.spi.ResourceRegistry
import no.fdk.catalogbackend.testsupport.ElasticsearchTestcontainer
import no.fdk.catalogbackend.testsupport.PostgresTestcontainer
import no.fdk.catalogbackend.testsupport.fake.FAKE_RESOURCE
import no.fdk.catalogbackend.testsupport.jwt.Access
import no.fdk.catalogbackend.testsupport.jwt.JwtToken
import no.fdk.catalogbackend.testsupport.startMockServer
import no.fdk.catalogbackend.testsupport.stopMockServer
import org.hamcrest.Matchers.containsInAnyOrder
import org.hamcrest.Matchers.containsString
import org.junit.jupiter.api.AfterAll
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc
import org.springframework.context.annotation.Import
import org.springframework.http.HttpHeaders
import org.springframework.test.context.ActiveProfiles
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.ResultActionsDsl
import org.springframework.test.web.servlet.post
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

@Tag("integration")
@ActiveProfiles("test")
@SpringBootTest
@AutoConfigureMockMvc
@Import(PostgresTestcontainer::class, ElasticsearchTestcontainer::class)
class SearchAdminControllerTest(
    @param:Autowired val mockMvc: MockMvc,
    @param:Autowired val manager: SearchIndexManager,
    @param:Autowired val registry: ResourceRegistry,
    @param:Autowired val leases: SearchRebuildLease,
) {
    companion object {
        @JvmStatic
        @BeforeAll
        fun setup() = startMockServer()

        @JvmStatic
        @AfterAll
        fun teardown() = stopMockServer()
    }

    private fun reindex(access: Access?, type: String? = null): ResultActionsDsl = mockMvc.post("/search/reindex") {
        access?.let { header(HttpHeaders.AUTHORIZATION, "Bearer ${JwtToken(it)}") }
        type?.let { param("type", it) }
    }

    // Waits for the background rebuilds, so none is still running when another test touches the same alias.
    private fun awaitRebuilt(before: Map<ResourceType, Set<String>>) {
        val deadline = System.currentTimeMillis() + 20_000
        while (before.any { (type, targets) -> manager.aliasTargets(type) == targets } && System.currentTimeMillis() < deadline) {
            Thread.sleep(100)
        }
        before.forEach { (type, targets) ->
            assertNotEquals(targets, manager.aliasTargets(type), "$type was not rebuilt")
            assertTrue(manager.isCurrent(type))
        }
    }

    @Test
    fun `only a platform admin may reindex`() {
        reindex(null).andExpect { status { isUnauthorized() } }
        reindex(Access.ORG_ADMIN).andExpect { status { isForbidden() } }
    }

    @Test
    fun `reindexing every type rebuilds each of them in the background`() {
        val before = registry.resourceTypes.associateWith { manager.aliasTargets(it) }

        reindex(Access.ROOT).andExpect {
            status { isAccepted() }
            jsonPath("$") { value(containsInAnyOrder("information-models", "fake-resources", "archiving-fake-resources")) }
        }

        awaitRebuilt(before)
    }

    @Test
    fun `reindexing one type rebuilds its index in the background`() {
        val before = mapOf(FAKE_RESOURCE to manager.aliasTargets(FAKE_RESOURCE))

        reindex(Access.ROOT, "fake-resources").andExpect {
            status { isAccepted() }
            jsonPath("$[0]") { value("fake-resources") }
        }

        awaitRebuilt(before)
    }

    @Test
    fun `a type another instance is rebuilding is a conflict`() {
        val before = manager.aliasTargets(FAKE_RESOURCE)
        val lease = leases.tryAcquire(FAKE_RESOURCE)!!
        try {
            reindex(Access.ROOT, "fake-resources").andExpect {
                status { isConflict() }
                jsonPath("$.detail") { value(containsString("fake-resources")) }
            }
        } finally {
            leases.release(lease)
        }
        assertEquals(before, manager.aliasTargets(FAKE_RESOURCE))
    }

    @Test
    fun `reindexing every type skips the ones another instance is rebuilding`() {
        val others = registry.resourceTypes.filter { it != FAKE_RESOURCE }
        val before = others.associateWith { manager.aliasTargets(it) }
        val lease = leases.tryAcquire(FAKE_RESOURCE)!!
        try {
            reindex(Access.ROOT).andExpect {
                status { isAccepted() }
                jsonPath("$") { value(containsInAnyOrder("information-models", "archiving-fake-resources")) }
            }
            awaitRebuilt(before)
        } finally {
            leases.release(lease)
        }
    }

    @Test
    fun `an unknown type is a bad request`() {
        reindex(Access.ROOT, "nope").andExpect {
            status { isBadRequest() }
            jsonPath("$.detail") { value("Unknown resource type nope") }
        }
    }
}
