package no.fdk.catalogbackend.testsupport.fake

import jakarta.persistence.Entity
import jakarta.persistence.Table
import no.fdk.catalogbackend.core.model.ResourceType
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

data class FakeValues(val title: String? = null, val description: String? = null)

data class FakeDto(
    val id: String,
    val catalogId: String,
    val published: Boolean,
    val publishedDate: java.time.Instant? = null,
    val title: String?,
    val description: String?,
)

@Component
class FakeResourceMapper : ResourceMapper<FakeValues, FakeDto> {
    override val resourceType = FAKE_RESOURCE

    override fun toPayload(values: FakeValues): Map<String, Any?> = mapOf("title" to values.title, "description" to values.description)

    override fun toDto(resource: CatalogResourceEntity, version: ResourceVersionEntity): FakeDto = FakeDto(
        id = resource.id,
        catalogId = resource.catalogId,
        published = resource.published,
        publishedDate = resource.publishedDate,
        title = version.data?.get("title") as String?,
        description = version.data?.get("description") as String?,
    )

    override fun toValues(dto: FakeDto): FakeValues = FakeValues(title = dto.title, description = dto.description)
}

@Component
class FakeResourceRdfWriter(private val resourceUriService: ResourceUriService) : ResourceRdfWriter {
    override val resourceType = FAKE_RESOURCE

    override fun writeCatalog(model: Model, catalogId: String, members: List<CatalogResourceEntity>) {
        val catalog = model.createResource(resourceUriService.catalogUri(FAKE_RESOURCE, catalogId))
            .addProperty(RDF.type, DCAT.Catalog)
        members.forEach { entity ->
            val resourceUri = entity.uri ?: resourceUriService.resourceUri(FAKE_RESOURCE, entity.id)
            catalog.addProperty(
                ResourceFactory.createProperty("https://example.com/ns#fake"),
                model.createResource(resourceUri),
            )
        }
    }

    override fun write(model: Model, resource: CatalogResourceEntity, version: ResourceVersionEntity) {
        val resourceUri = resource.uri ?: resourceUriService.resourceUri(FAKE_RESOURCE, resource.id)
        model.createResource(resourceUri)
            .addProperty(RDF.type, ResourceFactory.createResource("https://example.com/ns#FakeResource"))
    }
}
