package no.fdk.catalogbackend.core.publication

import jakarta.persistence.EntityManager
import no.fdk.catalogbackend.core.model.SemVer
import no.fdk.catalogbackend.core.rdf.RdfService
import no.fdk.catalogbackend.core.service.CatalogResourceService
import no.fdk.catalogbackend.exception.BadRequestException
import no.fdk.catalogbackend.exception.ConflictException
import no.fdk.catalogbackend.exception.NotFoundException
import no.fdk.catalogbackend.testsupport.ElasticsearchTestcontainer
import no.fdk.catalogbackend.testsupport.PostgresTestcontainer
import no.fdk.catalogbackend.testsupport.fake.ARCHIVING_FAKE_RESOURCE
import no.fdk.catalogbackend.testsupport.fake.ArchivingFakeResourceVersionEntity
import no.fdk.catalogbackend.testsupport.fake.FAKE_RESOURCE
import no.fdk.catalogbackend.testsupport.update
import org.apache.jena.riot.Lang
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.context.annotation.Import
import org.springframework.security.test.context.support.WithMockUser
import org.springframework.test.context.ActiveProfiles
import org.springframework.transaction.annotation.Transactional
import java.util.UUID
import kotlin.test.assertEquals
import kotlin.test.assertFails
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

@Tag("integration")
@ActiveProfiles("test")
@SpringBootTest
@WithMockUser
@Import(PostgresTestcontainer::class, ElasticsearchTestcontainer::class)
@Transactional
class ArchivingTest(
    @param:Autowired val service: CatalogResourceService,
    @param:Autowired val publicationService: PublicationService,
    @param:Autowired val rdfService: RdfService,
    @param:Autowired val entityManager: EntityManager,
) {
    private val catalogId = "910244132"
    private val segment = "archiving-fake-resources"

    private fun register(title: String = "First") =
        service.register(ARCHIVING_FAKE_RESOURCE, catalogId, mapOf("title" to title)).resource.id

    private fun publish(id: String) = publicationService.publish(ARCHIVING_FAKE_RESOURCE, catalogId, id)

    private fun graph(id: String) = rdfService.serializeResource(segment, id, Lang.TURTLE).body

    @Test
    fun `publishing archives the version and promotes 0_x to 1_0_0`() {
        val id = register()

        val (resource, version) = publish(id)

        assertTrue(version.archived)
        assertTrue(version.published)
        assertEquals(SemVer(1, 0, 0), version.version)
        assertEquals(version.id, resource.latestPublishedVersionId)
    }

    @Test
    fun `a version already at 1_x or above keeps its number when archived`() {
        val id = service.register(ARCHIVING_FAKE_RESOURCE, catalogId, mapOf("title" to "T"), SemVer(2, 3, 4)).resource.id

        assertEquals(SemVer(2, 3, 4), publish(id).version.version)
    }

    @Test
    fun `a non-archivable type keeps its version open and numbered as the client set it`() {
        val id = service.register(FAKE_RESOURCE, catalogId, mapOf("title" to "T")).resource.id

        val (_, version) = publicationService.publish(FAKE_RESOURCE, catalogId, id)

        assertFalse(version.archived)
        assertEquals(SemVer(0, 1, 0), version.version)
    }

    @Test
    fun `the next version copies the archived version with the next patch number`() {
        val id = register()
        val archived = publish(id).version

        val (_, next) = service.createVersion(ARCHIVING_FAKE_RESOURCE, catalogId, id)

        assertNotEquals(archived.id, next.id)
        assertEquals(SemVer(1, 0, 1), next.version)
        assertFalse(next.archived)
        assertFalse(next.published)
        assertEquals(archived.data, next.data)
        assertEquals(next.id, service.findCurrent(ARCHIVING_FAKE_RESOURCE, catalogId, id).version.id)
    }

    @Test
    fun `only one version may be open at a time`() {
        val id = register()

        assertFailsWith<ConflictException> { service.createVersion(ARCHIVING_FAKE_RESOURCE, catalogId, id) }

        publish(id)
        service.createVersion(ARCHIVING_FAKE_RESOURCE, catalogId, id)

        assertFailsWith<ConflictException> { service.createVersion(ARCHIVING_FAKE_RESOURCE, catalogId, id) }
    }

    @Test
    fun `a non-archivable type cannot create a next version`() {
        val id = service.register(FAKE_RESOURCE, catalogId, mapOf("title" to "T")).resource.id
        publicationService.publish(FAKE_RESOURCE, catalogId, id)

        assertFailsWith<BadRequestException> { service.createVersion(FAKE_RESOURCE, catalogId, id) }
    }

    @Test
    fun `the public graph stays on the archived version until the next one is published`() {
        val id = register("First")
        publish(id)
        service.createVersion(ARCHIVING_FAKE_RESOURCE, catalogId, id)
        service.update(ARCHIVING_FAKE_RESOURCE, catalogId, id, mapOf("title" to "Second"))

        assertTrue(graph(id).contains("First"))

        val (resource, version) = publish(id)

        assertEquals(version.id, resource.latestPublishedVersionId)
        assertEquals(SemVer(1, 0, 1), version.version)
        assertTrue(version.archived)
        assertTrue(graph(id).contains("Second"))
    }

    @Test
    fun `publishing the version that is already served is refused`() {
        val id = register()
        publish(id)

        assertFailsWith<BadRequestException> { publish(id) }
    }

    @Test
    fun `unpublish keeps versions archived and republishing serves them again`() {
        val id = register()
        val first = publish(id)

        val (_, afterUnpublish) = publicationService.unpublish(ARCHIVING_FAKE_RESOURCE, catalogId, id)

        assertTrue(afterUnpublish.archived)
        assertFailsWith<NotFoundException> { graph(id) }

        val (resource, version) = publish(id)

        assertEquals(first.version.id, version.id)
        assertEquals(first.version.publishedDate, version.publishedDate)
        assertTrue(resource.published)
        assertTrue(graph(id).contains("First"))
    }

    @Test
    fun `a resource with an archived version cannot be deleted`() {
        val id = register()
        publish(id)
        publicationService.unpublish(ARCHIVING_FAKE_RESOURCE, catalogId, id)

        assertFailsWith<BadRequestException> { service.delete(ARCHIVING_FAKE_RESOURCE, catalogId, id) }
    }

    @Test
    fun `a never published resource of an archivable type can be deleted`() {
        val id = register()

        service.delete(ARCHIVING_FAKE_RESOURCE, catalogId, id)

        assertFailsWith<NotFoundException> { service.findById(ARCHIVING_FAKE_RESOURCE, catalogId, id) }
    }

    @Test
    fun `deleting the next version makes the archived version current again`() {
        val id = register()
        val archived = publish(id).version
        val next = service.createVersion(ARCHIVING_FAKE_RESOURCE, catalogId, id).version

        service.deleteVersion(ARCHIVING_FAKE_RESOURCE, catalogId, id, next.id)

        assertEquals(archived.id, service.findCurrent(ARCHIVING_FAKE_RESOURCE, catalogId, id).version.id)
    }

    @Test
    fun `archived, published and only versions cannot be deleted`() {
        val id = register()
        val only = service.findCurrent(ARCHIVING_FAKE_RESOURCE, catalogId, id).version

        assertFailsWith<BadRequestException> { service.deleteVersion(ARCHIVING_FAKE_RESOURCE, catalogId, id, only.id) }

        val archived = publish(id).version

        assertFailsWith<BadRequestException> { service.deleteVersion(ARCHIVING_FAKE_RESOURCE, catalogId, id, archived.id) }

        val plain = service.register(FAKE_RESOURCE, catalogId, mapOf("title" to "T")).resource.id
        val published = publicationService.publish(FAKE_RESOURCE, catalogId, plain).version

        assertFailsWith<BadRequestException> { service.deleteVersion(FAKE_RESOURCE, catalogId, plain, published.id) }
    }

    @Test
    fun `a version is only reachable through its own resource`() {
        val id = register()
        publish(id)
        val next = service.createVersion(ARCHIVING_FAKE_RESOURCE, catalogId, id).version
        val other = register("Other")

        assertFailsWith<NotFoundException> { service.deleteVersion(ARCHIVING_FAKE_RESOURCE, catalogId, other, next.id) }
        assertFailsWith<NotFoundException> { service.deleteVersion(ARCHIVING_FAKE_RESOURCE, catalogId, id, "unknown") }
    }

    @Test
    fun `an archived version keeps its number`() {
        val id = register()
        publish(id)

        assertFailsWith<BadRequestException> {
            service.update(ARCHIVING_FAKE_RESOURCE, catalogId, id, mapOf("title" to "First"), SemVer(3, 0, 0))
        }
    }

    @Test
    fun `a next version cannot be numbered at or below an earlier version`() {
        val id = register()
        publish(id)
        service.createVersion(ARCHIVING_FAKE_RESOURCE, catalogId, id)

        assertFailsWith<BadRequestException> {
            service.update(ARCHIVING_FAKE_RESOURCE, catalogId, id, mapOf("title" to "T"), SemVer(1, 0, 0))
        }
        assertEquals(
            SemVer(2, 0, 0),
            service.update(ARCHIVING_FAKE_RESOURCE, catalogId, id, mapOf("title" to "T"), SemVer(2, 0, 0)).version.version,
        )
    }

    @Test
    fun `a version can be archived without publishing it`() {
        val id = register()

        val (resource, version) = service.archive(ARCHIVING_FAKE_RESOURCE, catalogId, id)

        assertTrue(version.archived)
        assertFalse(version.published)
        assertEquals(SemVer(0, 1, 0), version.version)
        assertFalse(resource.published)
        assertFailsWith<NotFoundException> { graph(id) }
    }

    @Test
    fun `archiving twice is refused`() {
        val id = register()
        service.archive(ARCHIVING_FAKE_RESOURCE, catalogId, id)

        assertFailsWith<BadRequestException> { service.archive(ARCHIVING_FAKE_RESOURCE, catalogId, id) }
    }

    @Test
    fun `a non-archivable type cannot be archived`() {
        val id = service.register(FAKE_RESOURCE, catalogId, mapOf("title" to "T")).resource.id

        assertFailsWith<BadRequestException> { service.archive(FAKE_RESOURCE, catalogId, id) }
    }

    @Test
    fun `an archived unpublished version gets a next version, which publishes archived`() {
        val id = register()
        service.archive(ARCHIVING_FAKE_RESOURCE, catalogId, id)

        val (_, next) = service.createVersion(ARCHIVING_FAKE_RESOURCE, catalogId, id)
        assertEquals(SemVer(0, 1, 1), next.version)

        val (resource, published) = publish(id)

        assertTrue(published.archived)
        assertEquals(SemVer(1, 0, 0), published.version)
        assertEquals(published.id, resource.latestPublishedVersionId)
    }

    @Test
    fun `publishing a version archived earlier keeps its number and serves it`() {
        val id = register()
        val archived = service.archive(ARCHIVING_FAKE_RESOURCE, catalogId, id).version

        val (resource, version) = publish(id)

        assertEquals(archived.id, version.id)
        assertTrue(version.archived)
        assertTrue(version.published)
        assertEquals(SemVer(0, 1, 0), version.version)
        assertTrue(resource.published)
        assertTrue(graph(id).contains("First"))
    }

    @Test
    fun `archive and publish of an open version check its payload`() {
        val id = register()
        val checked = mutableListOf<Any?>()

        service.archive(ARCHIVING_FAKE_RESOURCE, catalogId, id) { checked += it?.get("title") }
        service.createVersion(ARCHIVING_FAKE_RESOURCE, catalogId, id)
        publicationService.publish(ARCHIVING_FAKE_RESOURCE, catalogId, id) { checked += it?.get("title") }

        assertEquals(listOf<Any?>("First", "First"), checked)
    }

    @Test
    fun `a failing check leaves the version open`() {
        val id = register()

        assertFailsWith<BadRequestException> {
            service.archive(ARCHIVING_FAKE_RESOURCE, catalogId, id) { throw BadRequestException("Not publishable") }
        }
        assertFailsWith<BadRequestException> {
            publicationService.publish(ARCHIVING_FAKE_RESOURCE, catalogId, id) { throw BadRequestException("Not publishable") }
        }

        val version = service.findCurrent(ARCHIVING_FAKE_RESOURCE, catalogId, id).version
        assertFalse(version.archived)
        assertFalse(version.published)
        assertEquals(SemVer(0, 1, 0), version.version)
    }

    @Test
    fun `publishing a version archived earlier is not checked again`() {
        val id = register()
        service.archive(ARCHIVING_FAKE_RESOURCE, catalogId, id)

        val (_, version) = publicationService.publish(ARCHIVING_FAKE_RESOURCE, catalogId, id) {
            throw BadRequestException("Rules changed since the version was frozen")
        }

        assertTrue(version.published)
    }

    @Test
    fun `a resource with an archived, never published version cannot be deleted`() {
        val id = register()
        service.archive(ARCHIVING_FAKE_RESOURCE, catalogId, id)

        assertFailsWith<BadRequestException> { service.delete(ARCHIVING_FAKE_RESOURCE, catalogId, id) }
    }

    @Test
    fun `the database refuses a second open version`() {
        val id = register()

        assertFails {
            entityManager.persist(version(id, SemVer(5, 0, 0)))
            entityManager.flush()
        }
    }

    private fun version(resourceId: String, number: SemVer) = ArchivingFakeResourceVersionEntity().apply {
        this.id = UUID.randomUUID().toString()
        this.resourceId = resourceId
        this.catalogId = this@ArchivingTest.catalogId
        this.version = number
        this.created = CatalogResourceService.now()
    }
}
