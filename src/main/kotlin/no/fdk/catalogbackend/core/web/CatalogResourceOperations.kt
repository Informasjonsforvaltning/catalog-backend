package no.fdk.catalogbackend.core.web

import no.fdk.catalogbackend.core.model.JsonPatchOperation
import no.fdk.catalogbackend.core.model.ResourceType
import no.fdk.catalogbackend.core.publication.PublicationService
import no.fdk.catalogbackend.core.service.CatalogResourceService
import no.fdk.catalogbackend.core.service.JsonPatchService
import no.fdk.catalogbackend.core.service.VersionedResource
import no.fdk.catalogbackend.core.spi.ResourceMapper
import org.springframework.http.ResponseEntity
import org.springframework.stereotype.Component
import java.net.URI

/**
 * Shared CRUD and publish orchestration for resource controllers.
 */
@Component
class CatalogResourceOperations(
    private val service: CatalogResourceService,
    private val patchService: JsonPatchService,
    private val publicationService: PublicationService,
) {
    fun <V : Any, D : Any> findAll(resourceType: ResourceType, catalogId: String, mapper: ResourceMapper<V, D>): List<D> =
        service.findAll(resourceType, catalogId).map { mapper.toDto(it) }

    fun <V : Any, D : Any> findById(resourceType: ResourceType, catalogId: String, id: String, mapper: ResourceMapper<V, D>): D =
        mapper.toDto(service.findCurrent(resourceType, catalogId, id))

    fun <V : Any, D : Any> register(
        resourceType: ResourceType,
        catalogId: String,
        pathSegment: String,
        values: V,
        mapper: ResourceMapper<V, D>,
        validate: (V) -> Unit = {},
    ): ResponseEntity<Void> {
        validate(values)
        val created = service.register(resourceType, catalogId, mapper.toPayload(values), mapper.versionOf(values))
        return ResponseEntity.created(URI.create("/catalogs/$catalogId/$pathSegment/${created.resource.id}")).build()
    }

    fun <V : Any, D : Any> patch(
        resourceType: ResourceType,
        catalogId: String,
        id: String,
        operations: List<JsonPatchOperation>,
        mapper: ResourceMapper<V, D>,
        dtoClass: Class<D>,
        validate: (V) -> Unit = {},
    ): D {
        val current = service.findCurrent(resourceType, catalogId, id)
        val allowedPaths = if (current.version.archived) mapper.mutableAfterArchivePaths else null
        val patched = patchService.patch(mapper.toDto(current), operations, dtoClass, allowedPaths)
        val values = mapper.toValues(patched)
        validate(values)
        val updated = service.update(resourceType, catalogId, id, mapper.toPayload(values), mapper.versionOf(values))
        publicationService.triggerHarvestIfPublished(resourceType, catalogId, updated.changesPublicRdf())
        return mapper.toDto(updated)
    }

    fun <V : Any, D : Any> archive(resourceType: ResourceType, catalogId: String, id: String, mapper: ResourceMapper<V, D>): D =
        mapper.toDto(service.archive(resourceType, catalogId, id))

    /** Creates the next version of an archivable type's resource, see [CatalogResourceService.createVersion]. */
    fun createVersion(resourceType: ResourceType, catalogId: String, pathSegment: String, id: String): ResponseEntity<Void> {
        val created = service.createVersion(resourceType, catalogId, id)
        return ResponseEntity.created(URI.create("/catalogs/$catalogId/$pathSegment/$id/versions/${created.version.id}")).build()
    }

    fun deleteVersion(resourceType: ResourceType, catalogId: String, id: String, versionId: String) {
        service.deleteVersion(resourceType, catalogId, id, versionId)
    }

    fun <V : Any, D : Any> publish(resourceType: ResourceType, catalogId: String, id: String, mapper: ResourceMapper<V, D>): D =
        mapper.toDto(publicationService.publish(resourceType, catalogId, id))

    fun <V : Any, D : Any> unpublish(resourceType: ResourceType, catalogId: String, id: String, mapper: ResourceMapper<V, D>): D =
        mapper.toDto(publicationService.unpublish(resourceType, catalogId, id))

    fun delete(resourceType: ResourceType, catalogId: String, id: String) {
        service.delete(resourceType, catalogId, id)
    }

    /** Whether an edit to this version shows up on the public RDF routes, so harvest should run. */
    private fun VersionedResource.changesPublicRdf(): Boolean =
        resource.published && resource.latestPublishedVersionId == version.id && !version.archived

    private fun <V : Any, D : Any> ResourceMapper<V, D>.toDto(versioned: VersionedResource): D =
        toDto(versioned.resource, versioned.version)
}
