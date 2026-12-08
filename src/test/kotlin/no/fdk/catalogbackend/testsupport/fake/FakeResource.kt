package no.fdk.catalogbackend.testsupport.fake

import jakarta.persistence.Entity
import jakarta.persistence.Table
import no.fdk.catalogbackend.core.model.ResourceType
import no.fdk.catalogbackend.core.model.SemVer
import no.fdk.catalogbackend.core.persistence.CatalogResourceEntity
import no.fdk.catalogbackend.core.persistence.CatalogResourceRepository
import no.fdk.catalogbackend.core.persistence.JpaResourceStore
import no.fdk.catalogbackend.core.persistence.JpaResourceVersionStore
import no.fdk.catalogbackend.core.persistence.ResourceVersionEntity
import no.fdk.catalogbackend.core.persistence.ResourceVersionRepository
import no.fdk.catalogbackend.core.service.ResourceUriService
import no.fdk.catalogbackend.core.spi.ResourceMapper
import no.fdk.catalogbackend.core.spi.ResourceRdfWriter
import no.fdk.catalogbackend.core.spi.ResourceTypeMetadata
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

data class FakeDto(
    val id: String,
    val catalogId: String,
    val published: Boolean,
    val publishedDate: java.time.Instant? = null,
    val version: SemVer? = null,
    val archived: Boolean = false,
    val title: String?,
    val description: String?,
    val internalNote: String? = null,
)

/** Shared by both fake types; [mutableAfterArchivePaths] only matters for the archiving one. */
abstract class FakeMapper(override val resourceType: ResourceType, override val mutableAfterArchivePaths: Set<String> = emptySet()) :
    ResourceMapper<FakeValues, FakeDto> {
    override fun toPayload(values: FakeValues): Map<String, Any?> =
        mapOf("title" to values.title, "description" to values.description, "internalNote" to values.internalNote)

    override fun toDto(resource: CatalogResourceEntity, version: ResourceVersionEntity): FakeDto = FakeDto(
        id = resource.id,
        catalogId = resource.catalogId,
        published = resource.published,
        publishedDate = resource.publishedDate,
        version = version.version,
        archived = version.archived,
        title = version.data?.get("title") as String?,
        description = version.data?.get("description") as String?,
        internalNote = version.data?.get("internalNote") as String?,
    )

    override fun toValues(dto: FakeDto): FakeValues =
        FakeValues(title = dto.title, description = dto.description, internalNote = dto.internalNote)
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
class ArchivingFakeResourceMapper : FakeMapper(ARCHIVING_FAKE_RESOURCE, setOf("/internalNote"))

@Component
class ArchivingFakeResourceRdfWriter(resourceUriService: ResourceUriService) : FakeRdfWriter(ARCHIVING_FAKE_RESOURCE, resourceUriService)
