package no.fdk.catalogbackend.testsupport.fake

import jakarta.persistence.Entity
import jakarta.persistence.Table
import no.fdk.catalogbackend.core.model.LocalizedStrings
import no.fdk.catalogbackend.core.model.ResourceType
import no.fdk.catalogbackend.core.persistence.CatalogResourceEntity
import no.fdk.catalogbackend.core.persistence.CatalogResourceRepository
import no.fdk.catalogbackend.core.persistence.JpaResourceStore
import no.fdk.catalogbackend.core.persistence.JpaResourceVersionStore
import no.fdk.catalogbackend.core.persistence.ResourceVersionEntity
import no.fdk.catalogbackend.core.persistence.ResourceVersionRepository
import no.fdk.catalogbackend.core.search.SearchMappings.keyword
import no.fdk.catalogbackend.core.search.SearchMappings.localizedText
import no.fdk.catalogbackend.core.service.ResourceUriService
import no.fdk.catalogbackend.core.spi.ResourceMapper
import no.fdk.catalogbackend.core.spi.ResourceRdfWriter
import no.fdk.catalogbackend.core.spi.ResourceSearchDefinition
import no.fdk.catalogbackend.core.spi.ResourceTypeMetadata
import no.fdk.catalogbackend.core.spi.SearchTextField
import no.fdk.catalogbackend.exception.BadRequestException
import org.apache.jena.rdf.model.Model
import org.apache.jena.rdf.model.ResourceFactory
import org.apache.jena.vocabulary.DCAT
import org.apache.jena.vocabulary.DCTerms
import org.apache.jena.vocabulary.RDF
import org.springframework.stereotype.Component

/**
 * A resource type that exists only in tests.
 */
val FAKE_RESOURCE = ResourceType("FAKE")

@Entity
@Table(name = "fake_resources")
class FakeResourceEntity : CatalogResourceEntity()

interface FakeResourceRepository : CatalogResourceRepository<FakeResourceEntity>

@Component
class FakeResourceStore(repository: FakeResourceRepository) :
    JpaResourceStore<FakeResourceEntity>(FAKE_RESOURCE, repository, FakeResourceEntity::class, ::FakeResourceEntity)

@Entity
@Table(name = "fake_resource_versions")
class FakeResourceVersionEntity : ResourceVersionEntity()

interface FakeResourceVersionRepository : ResourceVersionRepository<FakeResourceVersionEntity>

@Component
class FakeResourceVersionStore(repository: FakeResourceVersionRepository) :
    JpaResourceVersionStore<FakeResourceVersionEntity>(
        FAKE_RESOURCE,
        repository,
        FakeResourceVersionEntity::class,
        ::FakeResourceVersionEntity,
    )

@Component
class FakeResourceMetadata : ResourceTypeMetadata {
    override val resourceType = FAKE_RESOURCE
    override val pathSegment = "fake-resources"
    override val dataSourceType = "FAKE-AP-NO"
    override val harvestDataType = "fake"
}

data class FakeValues(val title: String? = null, val description: String? = null, val internalNote: String? = null)

/** Both fake types need a title to be published or archived. */
fun requireTitle(values: FakeValues) {
    if (values.title.isNullOrBlank()) throw BadRequestException("A title is required to publish or archive")
}

/** Shared by both fake types; [mutableAfterArchivePaths] only matters for the archiving one. */
abstract class FakeMapper(override val resourceType: ResourceType, override val mutableAfterArchivePaths: Set<String> = emptySet()) :
    ResourceMapper<FakeValues> {
    override val valuesClass = FakeValues::class.java

    override fun toPayload(values: FakeValues): Map<String, Any?> =
        mapOf("title" to values.title, "description" to values.description, "internalNote" to values.internalNote)

    override fun toValues(payload: Map<String, Any?>?): FakeValues = FakeValues(
        title = payload?.get("title") as String?,
        description = payload?.get("description") as String?,
        internalNote = payload?.get("internalNote") as String?,
    )
}

@Component
class FakeResourceMapper : FakeMapper(FAKE_RESOURCE)

/** Writes the title, but never `internalNote`, which stays editable after archiving. */
abstract class FakeRdfWriter(override val resourceType: ResourceType, private val resourceUriService: ResourceUriService) :
    ResourceRdfWriter {
    override fun writeCatalog(model: Model, catalogId: String, members: List<CatalogResourceEntity>) {
        val catalog = model.createResource(resourceUriService.catalogUri(resourceType, catalogId))
            .addProperty(RDF.type, DCAT.Catalog)
        members.forEach { entity ->
            val resourceUri = entity.uri ?: resourceUriService.resourceUri(resourceType, entity.id)
            catalog.addProperty(
                ResourceFactory.createProperty("https://example.com/ns#fake"),
                model.createResource(resourceUri),
            )
        }
    }

    override fun write(model: Model, resource: CatalogResourceEntity, version: ResourceVersionEntity) {
        val resourceUri = resource.uri ?: resourceUriService.resourceUri(resourceType, resource.id)
        val node = model.createResource(resourceUri)
            .addProperty(RDF.type, ResourceFactory.createResource("https://example.com/ns#FakeResource"))
        (version.data?.get("title") as String?)?.let { node.addProperty(DCTerms.title, it) }
    }
}

@Component
class FakeResourceRdfWriter(resourceUriService: ResourceUriService) : FakeRdfWriter(FAKE_RESOURCE, resourceUriService)

abstract class FakeSearchDefinition(override val resourceType: ResourceType) : ResourceSearchDefinition {
    override val contentMapping: Map<String, Any> = mapOf(
        "title" to localizedText(),
        "description" to localizedText(),
        "exactTitle" to keyword(),
    )

    override fun content(payload: Map<String, Any?>?): Map<String, Any?> = mapOf(
        "title" to (payload?.get("title") as String?)?.let { mapOf("nb" to it) },
        "description" to (payload?.get("description") as String?)?.let { mapOf("nb" to it) },
        "exactTitle" to payload?.get("title"),
    ).filterValues { it != null }

    override fun label(payload: Map<String, Any?>?): LocalizedStrings? = (payload?.get("title") as String?)?.let {
        LocalizedStrings(nb = it)
    }

    override val textFields = listOf(SearchTextField("title", phraseBoost = 30f, prefixBoost = 15f), SearchTextField("description"))

    override val filters = mapOf("title" to "exactTitle")
}

@Component
class FakeResourceSearchDefinition : FakeSearchDefinition(FAKE_RESOURCE)

/**
 * A second test-only type that is archivable.
 */
val ARCHIVING_FAKE_RESOURCE = ResourceType("ARCHIVING_FAKE")

@Entity
@Table(name = "archiving_fake_resources")
class ArchivingFakeResourceEntity : CatalogResourceEntity()

interface ArchivingFakeResourceRepository : CatalogResourceRepository<ArchivingFakeResourceEntity>

@Component
class ArchivingFakeResourceStore(repository: ArchivingFakeResourceRepository) :
    JpaResourceStore<ArchivingFakeResourceEntity>(
        ARCHIVING_FAKE_RESOURCE,
        repository,
        ArchivingFakeResourceEntity::class,
        ::ArchivingFakeResourceEntity,
    )

@Entity
@Table(name = "archiving_fake_resource_versions")
class ArchivingFakeResourceVersionEntity : ResourceVersionEntity()

interface ArchivingFakeResourceVersionRepository : ResourceVersionRepository<ArchivingFakeResourceVersionEntity>

@Component
class ArchivingFakeResourceVersionStore(repository: ArchivingFakeResourceVersionRepository) :
    JpaResourceVersionStore<ArchivingFakeResourceVersionEntity>(
        ARCHIVING_FAKE_RESOURCE,
        repository,
        ArchivingFakeResourceVersionEntity::class,
        ::ArchivingFakeResourceVersionEntity,
    )

@Component
class ArchivingFakeResourceMetadata : ResourceTypeMetadata {
    override val resourceType = ARCHIVING_FAKE_RESOURCE
    override val pathSegment = "archiving-fake-resources"
    override val dataSourceType = "ARCHIVING-FAKE-AP-NO"
    override val harvestDataType = "archivingfake"
    override val archivable = true
}

@Component
class ArchivingFakeResourceMapper : FakeMapper(ARCHIVING_FAKE_RESOURCE, setOf("/content/internalNote"))

@Component
class ArchivingFakeResourceRdfWriter(resourceUriService: ResourceUriService) : FakeRdfWriter(ARCHIVING_FAKE_RESOURCE, resourceUriService)

@Component
class ArchivingFakeResourceSearchDefinition : FakeSearchDefinition(ARCHIVING_FAKE_RESOURCE)
