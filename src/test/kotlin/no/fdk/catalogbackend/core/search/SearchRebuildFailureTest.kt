package no.fdk.catalogbackend.core.search

import co.elastic.clients.elasticsearch.ElasticsearchClient
import co.elastic.clients.elasticsearch.core.BulkRequest
import co.elastic.clients.elasticsearch.indices.ElasticsearchIndicesClient
import co.elastic.clients.elasticsearch.indices.UpdateAliasesRequest
import no.fdk.catalogbackend.core.service.CatalogResourceService
import no.fdk.catalogbackend.testsupport.ElasticsearchTestcontainer
import no.fdk.catalogbackend.testsupport.PostgresTestcontainer
import no.fdk.catalogbackend.testsupport.fake.FAKE_RESOURCE
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.mockito.Mockito.reset
import org.mockito.kotlin.any
import org.mockito.kotlin.doAnswer
import org.mockito.kotlin.doReturn
import org.mockito.kotlin.doThrow
import org.mockito.kotlin.spy
import org.mockito.kotlin.whenever
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.context.annotation.Import
import org.springframework.security.test.context.support.WithMockUser
import org.springframework.test.context.ActiveProfiles
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean
import java.io.IOException
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

@Tag("integration")
@ActiveProfiles("test")
@SpringBootTest
@WithMockUser
@Import(PostgresTestcontainer::class, ElasticsearchTestcontainer::class)
class SearchRebuildFailureTest(@param:Autowired val manager: SearchIndexManager, @param:Autowired val service: CatalogResourceService) {
    @MockitoSpyBean
    lateinit var client: ElasticsearchClient

    private val catalogId = "search-rebuild-failure"
    private val alias get() = manager.alias(FAKE_RESOURCE)

    @AfterEach
    fun restore() {
        reset(client)
        service.findAll(FAKE_RESOURCE, catalogId).forEach { service.delete(FAKE_RESOURCE, catalogId, it.resource.id) }
        assertTrue(manager.rebuild(FAKE_RESOURCE))
    }

    private fun physicalIndices(): Set<String> = client.indices().get { it.index(SearchIndexLayout.physicalPattern(alias)) }
        .indices().keys.filter { SearchIndexLayout.isPhysicalOf(it, alias) }.toSet()

    private fun stubIndices(): ElasticsearchIndicesClient {
        val indices = spy(client.indices())
        doReturn(indices).whenever(client).indices()
        return indices
    }

    @Test
    fun `a rebuild failing before the swap deletes its new index and leaves the alias alone`() {
        service.register(FAKE_RESOURCE, catalogId, mapOf("title" to "Kept"))
        val before = manager.aliasTargets(FAKE_RESOURCE)
        val physicalBefore = physicalIndices()
        doThrow(IOException("bulk failed")).whenever(client).bulk(any<BulkRequest>())

        assertFailsWith<IOException> { manager.rebuild(FAKE_RESOURCE) }

        assertEquals(before, manager.aliasTargets(FAKE_RESOURCE))
        assertEquals(physicalBefore, physicalIndices())
    }

    @Test
    fun `a rebuild failing after the alias moved keeps the index the alias serves`() {
        val before = manager.aliasTargets(FAKE_RESOURCE)
        val indices = stubIndices()
        doAnswer { invocation ->
            invocation.callRealMethod()
            throw IOException("response lost")
        }.whenever(indices).updateAliases(any<UpdateAliasesRequest>())

        assertFailsWith<IOException> { manager.rebuild(FAKE_RESOURCE) }

        val after = manager.aliasTargets(FAKE_RESOURCE)
        assertEquals(1, after.size)
        assertNotEquals(before, after)
        assertTrue(after.single() in physicalIndices())
    }
}
