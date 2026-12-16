package no.fdk.catalogbackend.core.persistence

import jakarta.persistence.EntityManager
import jakarta.persistence.PersistenceException
import no.fdk.catalogbackend.core.spi.ResourceRegistry
import no.fdk.catalogbackend.testsupport.ElasticsearchTestcontainer
import no.fdk.catalogbackend.testsupport.PostgresTestcontainer
import no.fdk.catalogbackend.testsupport.fake.FAKE_RESOURCE
import no.fdk.catalogbackend.testsupport.fake.FakeResourceEntity
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.context.annotation.Import
import org.springframework.test.context.ActiveProfiles
import org.springframework.transaction.annotation.Transactional
import java.time.Instant
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

@Tag("integration")
@ActiveProfiles("test")
@SpringBootTest
@Import(PostgresTestcontainer::class, ElasticsearchTestcontainer::class)
@Transactional
class JpaResourceStoreTest(@param:Autowired val registry: ResourceRegistry, @param:Autowired val entityManager: EntityManager) {
    private val store = { registry.store(FAKE_RESOURCE) }
    private val catalogId = "910244132"

    private fun persist(id: String, published: Boolean = false, catalog: String = catalogId) = store().save(
        store().newEntity().apply {
            this.id = id
            this.catalogId = catalog
            this.published = published
            this.created = Instant.now()
        },
    )

    private fun persistVersion(resourceId: String, catalog: String = catalogId) = registry.versionStore(FAKE_RESOURCE).save(
        registry.versionStore(FAKE_RESOURCE).newVersion().apply {
            this.id = "$resourceId-v1"
            this.resourceId = resourceId
            this.catalogId = catalog
            this.created = Instant.now()
        },
    )

    @Test
    fun `a resource can point at its own version as the latest published one`() {
        val resource = persist("resource-1")
        resource.latestPublishedVersionId = persistVersion("resource-1").id

        store().save(resource)
        entityManager.flush()
    }

    @Test
    fun `a resource cannot point at another resource's version as the latest published one`() {
        val resource = persist("resource-1")
        persist("resource-2")
        resource.latestPublishedVersionId = persistVersion("resource-2").id

        val exception = assertFailsWith<PersistenceException> {
            store().save(resource)
            entityManager.flush()
        }
        assertTrue(generateSequence<Throwable>(exception) { it.cause }.any { "fk_fake_resources_latest_published" in it.message.orEmpty() })
    }

    @Test
    fun `a version cannot carry a different catalog than its resource`() {
        persist("resource-1")
        entityManager.flush()

        val exception = assertFailsWith<PersistenceException> {
            persistVersion("resource-1", catalog = "other")
            entityManager.flush()
        }
        assertTrue(generateSequence<Throwable>(exception) { it.cause }.any { "fk_fake_resource_versions_resource" in it.message.orEmpty() })
    }

    @Test
    fun `paging by id skips nothing when a row of an earlier page is deleted`() {
        listOf("keyset-a", "keyset-b", "keyset-c").forEach { persist(it) }
        entityManager.flush()

        val first = store().findPageAfter("keyset-", 2)
        assertEquals(listOf("keyset-a", "keyset-b"), first.map { it.id })
        store().delete(first.first())
        entityManager.flush()

        val second = store().findPageAfter(first.last().id, 2).filter { it.id.startsWith("keyset-") }
        assertEquals(listOf("keyset-c"), second.map { it.id })
    }

    @Test
    fun `newEntity produces the type's own entity`() {
        assertTrue(store().newEntity() is FakeResourceEntity)
    }

    @Test
    fun `hasPublished is false until something is published in that catalog`() {
        persist("resource-1", published = false)

        assertFalse(store().hasPublished(catalogId))

        persist("resource-2", published = true)

        assertTrue(store().hasPublished(catalogId))
    }

    @Test
    fun `hasPublished is scoped to one catalog`() {
        persist("resource-1", published = true, catalog = "other")

        assertFalse(store().hasPublished(catalogId))
    }

    @Test
    fun `counts are grouped without loading rows`() {
        persist("resource-1")
        persist("resource-2")
        persist("resource-3", catalog = "other")

        assertEquals(mapOf(catalogId to 2L, "other" to 1L), store().countsPerCatalog(null))
    }

    @Test
    fun `delete removes only the targeted row`() {
        persist("resource-1")
        val survivor = persist("resource-2")

        store().delete(store().findById(catalogId, "resource-1")!!)

        assertNull(store().findById(catalogId, "resource-1"))
        assertEquals(survivor.id, store().findById(catalogId, "resource-2")?.id)
    }

    /**
     * The one unchecked cast in the codebase lives in [JpaResourceStore]. If a store is handed an entity
     * belonging to another type it must say so, not produce a ClassCastException from somewhere deeper.
     */
    @Test
    fun `saving an entity belonging to another type is refused with a clear message`() {
        val foreign = object : CatalogResourceEntity() {}

        val exception = assertFailsWith<IllegalArgumentException> { store().save(foreign) }

        assertTrue(exception.message!!.contains("is backed by FakeResourceEntity"))
    }

    @Test
    fun `published queries only return published rows`() {
        persist("draft", published = false)
        persist("live", published = true)
        persist("other-live", published = true, catalog = "other")

        assertEquals(listOf("live", "other-live"), store().findAllPublished().map { it.id }.sorted())
        assertEquals(listOf("live"), store().findAllPublished(catalogId).map { it.id })
        assertEquals("live", store().findPublishedById("live")?.id)
        assertNull(store().findPublishedById("draft"))
    }
}
