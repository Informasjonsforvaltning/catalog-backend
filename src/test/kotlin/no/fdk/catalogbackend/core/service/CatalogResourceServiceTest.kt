package no.fdk.catalogbackend.core.service

import jakarta.persistence.EntityManager
import no.fdk.catalogbackend.core.model.ResourceType
import no.fdk.catalogbackend.core.model.SemVer
import no.fdk.catalogbackend.exception.NotFoundException
import no.fdk.catalogbackend.testsupport.ElasticsearchTestcontainer
import no.fdk.catalogbackend.testsupport.PostgresTestcontainer
import no.fdk.catalogbackend.testsupport.fake.FAKE_RESOURCE
import no.fdk.catalogbackend.testsupport.fake.FakeResourceEntity
import no.fdk.catalogbackend.testsupport.fake.FakeResourceVersionRepository
import no.fdk.catalogbackend.testsupport.update
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.context.annotation.Import
import org.springframework.security.test.context.support.WithMockUser
import org.springframework.test.context.ActiveProfiles
import org.springframework.transaction.annotation.Transactional
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

@Tag("integration")
@ActiveProfiles("test")
@SpringBootTest
@WithMockUser
@Import(PostgresTestcontainer::class, ElasticsearchTestcontainer::class)
@Transactional
class CatalogResourceServiceTest(
    @param:Autowired val service: CatalogResourceService,
    @param:Autowired val versionRepository: FakeResourceVersionRepository,
    @param:Autowired val entityManager: EntityManager,
) {
    private val catalogId = "910244132"
    private val otherCatalogId = "123456789"

    private fun register(catalog: String = catalogId, title: String = "Title") =
        service.register(FAKE_RESOURCE, catalog, mapOf("title" to title)).resource

    @Test
    fun `register assigns an id, timestamps and a dereferenceable uri`() {
        val (resource, version) = service.register(FAKE_RESOURCE, catalogId, mapOf("title" to "Title"))

        assertTrue(resource.id.isNotBlank())
        assertEquals(catalogId, resource.catalogId)
        assertEquals(false, resource.published)
        assertNull(resource.latestPublishedVersionId)
        assertNotNull(resource.lastModified)
        assertEquals("http://localhost:5050/fake-resources/${resource.id}", resource.uri)

        assertTrue(version.id.isNotBlank())
        assertEquals(resource.id, version.resourceId)
        assertEquals(catalogId, version.catalogId)
        assertEquals(SemVer(0, 1, 0), version.version)
        assertEquals(false, version.published)
        assertEquals(mapOf("title" to "Title"), version.data)
    }

    @Test
    fun `register keeps a version number the client asked for`() {
        val version = service.register(FAKE_RESOURCE, catalogId, emptyMap(), SemVer(2, 3, 4)).version

        assertEquals(SemVer(2, 3, 4), version.version)
    }

    @Test
    fun `timestamps are truncated to microseconds, matching timestamptz`() {
        val (resource, version) = service.register(FAKE_RESOURCE, catalogId, emptyMap())

        assertEquals(0, resource.created.nano % 1_000)
        assertEquals(0, version.created.nano % 1_000)
    }

    @Test
    fun `the stored payload survives a round trip through jsonb`() {
        val nested = mapOf("title" to "Title", "keywords" to listOf("a", "b"), "nested" to mapOf("depth" to 2))
        val id = service.register(FAKE_RESOURCE, catalogId, nested).resource.id

        assertEquals(nested, service.findCurrent(FAKE_RESOURCE, catalogId, id).version.data)
    }

    @Test
    fun `findAll pairs every resource with its current version`() {
        val id = register(title = "One").id

        val all = service.findAll(FAKE_RESOURCE, catalogId)

        assertEquals(listOf(id), all.map { it.resource.id })
        assertEquals(mapOf("title" to "One"), all.single().version.data)
    }

    @Test
    fun `findById returns the registered resource`() {
        val id = register().id

        assertEquals(id, service.findById(FAKE_RESOURCE, catalogId, id).id)
    }

    @Test
    fun `findById in the wrong catalog reports not found rather than leaking the resource`() {
        val id = register().id

        assertFailsWith<NotFoundException> { service.findById(FAKE_RESOURCE, otherCatalogId, id) }
    }

    @Test
    fun `findAll is scoped to one catalog`() {
        register()
        register()
        register(catalog = otherCatalogId)

        assertEquals(2, service.findAll(FAKE_RESOURCE, catalogId).size)
        assertEquals(1, service.findAll(FAKE_RESOURCE, otherCatalogId).size)
    }

    @Test
    fun `update replaces the payload of the current version and advances lastModified`() {
        val original = register()
        val originalModified = original.lastModified

        val (resource, version) = service.update(FAKE_RESOURCE, catalogId, original.id, mapOf("title" to "Changed"))

        assertEquals(mapOf("title" to "Changed"), version.data)
        assertEquals(SemVer(0, 1, 0), version.version)
        assertEquals(original.created, resource.created)
        assertTrue(resource.lastModified!! >= originalModified!!)
        assertEquals(1, versionRepository.findAllByResourceIdOrderByVersionMajorDescVersionMinorDescVersionPatchDesc(resource.id).size)
    }

    @Test
    fun `update changes the version number only when one is given`() {
        val id = register().id

        assertEquals(SemVer(1, 2, 0), service.update(FAKE_RESOURCE, catalogId, id, emptyMap(), SemVer(1, 2, 0)).version.version)
        assertEquals(SemVer(1, 2, 0), service.update(FAKE_RESOURCE, catalogId, id, emptyMap()).version.version)
    }

    @Test
    fun `update cannot reach another catalog's resource`() {
        val id = register().id

        assertFailsWith<NotFoundException> { service.update(FAKE_RESOURCE, otherCatalogId, id, mapOf("title" to "Hijacked")) }
    }

    @Test
    fun `delete removes the resource and its versions`() {
        val id = register().id

        service.delete(FAKE_RESOURCE, catalogId, id)
        entityManager.flush()
        entityManager.clear()

        assertFailsWith<NotFoundException> { service.findById(FAKE_RESOURCE, catalogId, id) }
        assertTrue(versionRepository.findAllByResourceIdIn(listOf(id)).isEmpty())
    }

    @Test
    fun `delete cannot reach another catalog's resource`() {
        val id = register().id

        assertFailsWith<NotFoundException> { service.delete(FAKE_RESOURCE, otherCatalogId, id) }
    }

    @Test
    fun `counts are grouped per catalog and per type`() {
        register()
        register()
        register(catalog = otherCatalogId)

        val counts = service.countsPerCatalog(null)

        assertEquals(mapOf(catalogId to 2L, otherCatalogId to 1L), counts[FAKE_RESOURCE])
    }

    @Test
    fun `counts can be restricted to the catalogs a caller may see`() {
        register()
        register(catalog = otherCatalogId)

        assertEquals(mapOf(catalogId to 1L), service.countsPerCatalog(listOf(catalogId))[FAKE_RESOURCE])
    }

    @Test
    fun `an empty catalog filter counts nothing rather than everything`() {
        register()

        assertEquals(emptyMap(), service.countsPerCatalog(emptyList())[FAKE_RESOURCE])
    }

    @Test
    fun `an unregistered resource type is rejected`() {
        assertFailsWith<IllegalArgumentException> { service.findAll(ResourceType("UNREGISTERED"), catalogId) }
    }

    @Test
    fun `the store hands back the concrete entity type`() {
        assertTrue(register() is FakeResourceEntity)
    }
}
