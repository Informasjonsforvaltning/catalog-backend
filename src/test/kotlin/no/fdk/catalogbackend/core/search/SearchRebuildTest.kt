package no.fdk.catalogbackend.core.search

import co.elastic.clients.elasticsearch.ElasticsearchClient
import no.fdk.catalogbackend.core.persistence.CatalogResourceEntity
import no.fdk.catalogbackend.core.service.CatalogResourceService
import no.fdk.catalogbackend.core.spi.ResourceRegistry
import no.fdk.catalogbackend.testsupport.ElasticsearchTestcontainer
import no.fdk.catalogbackend.testsupport.PostgresTestcontainer
import no.fdk.catalogbackend.testsupport.fake.FAKE_RESOURCE
import no.fdk.catalogbackend.testsupport.fake.FakeResourceEntity
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.context.annotation.Import
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.security.test.context.support.WithMockUser
import org.springframework.test.context.ActiveProfiles
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

@Tag("integration")
@ActiveProfiles("test")
@SpringBootTest
@WithMockUser
@Import(PostgresTestcontainer::class, ElasticsearchTestcontainer::class)
class SearchRebuildTest(
    @param:Autowired val manager: SearchIndexManager,
    @param:Autowired val initializer: SearchIndexInitializer,
    @param:Autowired val registry: ResourceRegistry,
    @param:Autowired val service: CatalogResourceService,
    @param:Autowired val client: ElasticsearchClient,
    @param:Autowired val leases: SearchRebuildLease,
    @param:Autowired val jdbcClient: JdbcClient,
) {
    private val catalogId = "search-rebuild"
    private val alias get() = manager.alias(FAKE_RESOURCE)

    @AfterEach
    fun deleteResources() {
        service.findAll(FAKE_RESOURCE, catalogId).forEach { service.delete(FAKE_RESOURCE, catalogId, it.resource.id) }
    }

    private fun register(title: String): CatalogResourceEntity =
        service.register(FAKE_RESOURCE, catalogId, mapOf("title" to title)).resource

    private fun physicalIndices(): Set<String> = client.indices().get { it.index(SearchIndexLayout.physicalPattern(alias)) }
        .indices().keys.filter { SearchIndexLayout.isPhysicalOf(it, alias) }.toSet()

    private fun exists(index: String) = client.indices().exists { it.index(index) }.value()

    @Suppress("UNCHECKED_CAST")
    private fun source(id: String): Map<String, Any?>? =
        client.get({ it.index(alias).id(id) }, Map::class.java).source() as Map<String, Any?>?

    @Suppress("UNCHECKED_CAST")
    private fun indexedTitle(id: String) = (source(id)?.get("content") as Map<String, Any?>?)?.get("exactTitle")

    private fun pointAliasAt(index: String) {
        val current = manager.aliasTargets(FAKE_RESOURCE)
        client.indices().updateAliases { request ->
            current.forEach { old -> request.actions { action -> action.remove { it.index(old).alias(alias) } } }
            request.actions { action -> action.add { it.index(index).alias(alias) } }
        }
    }

    @Test
    fun `every type's alias is on one index of its current mapping`() {
        registry.resourceTypes.forEach { assertTrue(manager.isCurrent(it), "$it is not current") }
    }

    @Test
    fun `a rebuild indexes every resource into a new index, moves the alias and deletes the old index`() {
        val first = register("First")
        val second = register("Second")
        val before = manager.aliasTargets(FAKE_RESOURCE)

        assertTrue(manager.rebuild(FAKE_RESOURCE))

        val after = manager.aliasTargets(FAKE_RESOURCE)
        assertEquals(1, after.size)
        assertNotEquals(before, after)
        before.forEach { assertFalse(exists(it), "$it was not deleted") }
        assertEquals("First", indexedTitle(first.id))
        assertEquals("Second", indexedTitle(second.id))
        assertEquals(catalogId, source(first.id)?.get("catalogId"))
    }

    @Test
    fun `a new index keeps delete tombstones longer than any late write`() {
        assertTrue(manager.rebuild(FAKE_RESOURCE))
        val index = manager.aliasTargets(FAKE_RESOURCE).single()

        val settings = client.indices().getSettings { it.index(index) }.get(index)?.settings()?.index()

        assertEquals(SearchIndexLayout.GC_DELETES, settings?.gcDeletes()?.time())
    }

    @Test
    fun `an index of another mapping is left in place until a reindex`() {
        val stale = SearchIndexLayout.physicalName(alias, "000000000000", 1)
        client.indices().create { it.index(stale) }
        pointAliasAt(stale)
        try {
            assertTrue(initializer.ensureIndices())

            assertEquals(setOf(stale), manager.aliasTargets(FAKE_RESOURCE))
        } finally {
            assertTrue(manager.rebuild(FAKE_RESOURCE))
        }
        assertFalse(exists(stale))
    }

    @Test
    fun `a type without an index gets one`() {
        manager.aliasTargets(FAKE_RESOURCE).forEach { index -> client.indices().delete { it.index(index) } }
        val resource = register("Created")

        assertTrue(initializer.ensureIndices())

        assertTrue(manager.isCurrent(FAKE_RESOURCE))
        assertEquals("Created", indexedTitle(resource.id))
    }

    @Test
    fun `a rebuild leaves the indices of a longer alias alone, and never writes to them`() {
        val other = SearchIndexLayout.physicalName("$alias-other", manager.hash(FAKE_RESOURCE), 1)
        client.indices().create { it.index(other).aliases(SearchIndexLayout.writeAlias(other)) { a -> a } }
        try {
            assertTrue(manager.rebuild(FAKE_RESOURCE))

            assertTrue(exists(other))
            assertFalse(SearchIndexLayout.writeAlias(other) in manager.writeTargets(FAKE_RESOURCE))
        } finally {
            client.indices().delete { it.index(other) }
        }
    }

    @Test
    fun `an index auto-created under the alias's name is replaced by the alias`() {
        manager.aliasTargets(FAKE_RESOURCE).forEach { index -> client.indices().delete { it.index(index) } }
        client.indices().create { it.index(alias) }

        assertTrue(manager.rebuild(FAKE_RESOURCE))

        assertTrue(manager.isCurrent(FAKE_RESOURCE))
    }

    @Test
    fun `a rebuild is skipped while another instance holds the type's lease`() {
        val before = manager.aliasTargets(FAKE_RESOURCE)
        val lease = leases.tryAcquire(FAKE_RESOURCE)!!
        try {
            assertFalse(manager.rebuild(FAKE_RESOURCE))
        } finally {
            leases.release(lease)
        }

        assertEquals(before, manager.aliasTargets(FAKE_RESOURCE))
    }

    @Test
    fun `a rebuild that loses its lease deletes its new index and leaves the alias alone`() {
        register("Kept")
        val before = manager.aliasTargets(FAKE_RESOURCE)
        val physicalBefore = physicalIndices()
        val lease = leases.tryAcquire(FAKE_RESOURCE)!!
        jdbcClient.sql("UPDATE search_index_rebuild_lease SET owner = 'another-instance' WHERE resource_type = :type")
            .param("type", FAKE_RESOURCE.key)
            .update()
        try {
            assertFailsWith<IllegalStateException> { manager.rebuild(lease) }
        } finally {
            jdbcClient.sql("DELETE FROM search_index_rebuild_lease WHERE resource_type = :type").param("type", FAKE_RESOURCE.key).update()
        }

        assertEquals(before, manager.aliasTargets(FAKE_RESOURCE))
        assertEquals(physicalBefore, physicalIndices())
    }

    @Test
    fun `a write carrying an older state never overwrites a newer document`() {
        val resource = register("Current")
        assertTrue(manager.rebuild(FAKE_RESOURCE))
        val version = registry.versionStore(FAKE_RESOURCE).findCurrentVersion(resource.id)!!.apply { data = mapOf("title" to "Stale") }
        manager.bulk(listOf(manager.indexOperation(alias, FAKE_RESOURCE, resource, version, documentVersion = 0)))

        assertEquals("Current", indexedTitle(resource.id))
    }
}
