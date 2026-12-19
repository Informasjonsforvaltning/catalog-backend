package no.fdk.catalogbackend.core.publication

import no.fdk.catalogbackend.core.rdf.RdfService
import no.fdk.catalogbackend.core.service.CatalogResourceService
import no.fdk.catalogbackend.exception.BadRequestException
import no.fdk.catalogbackend.exception.NotFoundException
import no.fdk.catalogbackend.testsupport.ElasticsearchTestcontainer
import no.fdk.catalogbackend.testsupport.PostgresTestcontainer
import no.fdk.catalogbackend.testsupport.fake.FAKE_RESOURCE
import org.apache.jena.riot.Lang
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
import kotlin.test.assertTrue

@Tag("integration")
@ActiveProfiles("test")
@SpringBootTest
@WithMockUser
@Import(PostgresTestcontainer::class, ElasticsearchTestcontainer::class)
@Transactional
class PublicationServiceTest(
    @param:Autowired val service: CatalogResourceService,
    @param:Autowired val publicationService: PublicationService,
    @param:Autowired val rdfService: RdfService,
) {
    private val catalogId = "910244132"

    private fun register() = service.register(FAKE_RESOURCE, catalogId, mapOf("title" to "Title")).resource.id

    @Test
    fun `publish marks the current version published and points the resource at it`() {
        val id = register()

        val (resource, version) = publicationService.publish(FAKE_RESOURCE, catalogId, id)

        assertTrue(resource.published)
        assertNotNull(resource.publishedDate)
        assertEquals(version.id, resource.latestPublishedVersionId)
        assertTrue(version.published)
        assertEquals(resource.publishedDate, version.publishedDate)
    }

    @Test
    fun `unpublish withdraws the resource but leaves the version and pointer alone`() {
        val id = register()
        val published = publicationService.publish(FAKE_RESOURCE, catalogId, id)

        val (resource, version) = publicationService.unpublish(FAKE_RESOURCE, catalogId, id)

        assertEquals(false, resource.published)
        assertEquals(published.version.id, resource.latestPublishedVersionId)
        assertTrue(version.published)
        assertEquals(published.resource.publishedDate, resource.publishedDate)
    }

    @Test
    fun `republishing keeps the first publish date`() {
        val id = register()
        val first = publicationService.publish(FAKE_RESOURCE, catalogId, id).resource.publishedDate
        publicationService.unpublish(FAKE_RESOURCE, catalogId, id)

        val again = publicationService.publish(FAKE_RESOURCE, catalogId, id)

        assertEquals(first, again.resource.publishedDate)
        assertEquals(first, again.version.publishedDate)
    }

    @Test
    fun `publishing twice is refused`() {
        val id = register()
        publicationService.publish(FAKE_RESOURCE, catalogId, id)

        assertFailsWith<BadRequestException> { publicationService.publish(FAKE_RESOURCE, catalogId, id) }
    }

    @Test
    fun `the resource graph follows the published version and disappears on unpublish`() {
        val id = register()
        publicationService.publish(FAKE_RESOURCE, catalogId, id)

        assertTrue(rdfService.serializeResource("fake-resources", id, Lang.TURTLE).body.contains("FakeResource"))

        publicationService.unpublish(FAKE_RESOURCE, catalogId, id)

        assertFailsWith<NotFoundException> { rdfService.serializeResource("fake-resources", id, Lang.TURTLE) }
    }
}
