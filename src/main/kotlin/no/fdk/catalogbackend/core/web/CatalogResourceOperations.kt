package no.fdk.catalogbackend.core.web

import no.fdk.catalogbackend.core.model.JsonPatchOperation
import no.fdk.catalogbackend.core.model.PageMeta
import no.fdk.catalogbackend.core.model.ResourceRegistration
import no.fdk.catalogbackend.core.model.ResourceResponse
import no.fdk.catalogbackend.core.model.ResourceType
import no.fdk.catalogbackend.core.model.ResourceVersionInfo
import no.fdk.catalogbackend.core.model.SearchPage
import no.fdk.catalogbackend.core.model.SearchRequest
import no.fdk.catalogbackend.core.model.SemVer
import no.fdk.catalogbackend.core.model.Suggestion
import no.fdk.catalogbackend.core.persistence.CatalogResourceEntity
import no.fdk.catalogbackend.core.persistence.ResourceVersionEntity
import no.fdk.catalogbackend.core.publication.PublicationService
import no.fdk.catalogbackend.core.search.SearchService
import no.fdk.catalogbackend.core.service.CatalogResourceService
import no.fdk.catalogbackend.core.service.JsonPatchService
import no.fdk.catalogbackend.core.service.VersionChange
import no.fdk.catalogbackend.core.service.VersionedResource
import no.fdk.catalogbackend.core.spi.ResourceMapper
import org.springframework.http.ResponseEntity
import org.springframework.stereotype.Component
import java.net.URI

/**
 * Shared CRUD and publish orchestration for resource controllers. Every response is a [ResourceResponse].
 * The types [ResourceMapper] handles its content, core handles top level and version.
 */
@Component
class CatalogResourceOperations(
    private val service: CatalogResourceService,
    private val patchService: JsonPatchService,
    private val publicationService: PublicationService,
    private val searchService: SearchService,
) {
    fun <V : Any> findAll(resourceType: ResourceType, catalogId: String, mapper: ResourceMapper<V>): List<ResourceResponse<V>> =
        service.findAll(resourceType, catalogId).map { it.toResponse(mapper) }

    fun <V : Any> findById(resourceType: ResourceType, catalogId: String, id: String, mapper: ResourceMapper<V>): ResourceResponse<V> =
        service.findCurrent(resourceType, catalogId, id).toResponse(mapper)

    fun <V : Any> search(
        resourceType: ResourceType,
        catalogId: String,
        search: SearchRequest,
        mapper: ResourceMapper<V>,
    ): SearchPage<ResourceResponse<V>> {
        val (resources, total) = searchService.search(resourceType, catalogId, search)
        return SearchPage(
            hits = resources.map { it.toResponse(mapper) },
            page = PageMeta(
                number = search.page,
                size = search.size,
                totalElements = total,
                totalPages = (total + search.size - 1) / search.size,
            ),
        )
    }

    fun suggest(resourceType: ResourceType, catalogId: String, query: String, published: Boolean?): List<Suggestion> =
        searchService.suggest(resourceType, catalogId, query, published)

    /** Every version of a resource, highest version first, without content. */
    fun listVersions(resourceType: ResourceType, catalogId: String, id: String): List<ResourceVersionInfo> {
        val (resource, versions) = service.findVersions(resourceType, catalogId, id)
        return versions.map { it.info(resource) }
    }

    /** One version of a resource. */
    fun <V : Any> getVersion(
        resourceType: ResourceType,
        catalogId: String,
        id: String,
        versionId: String,
        mapper: ResourceMapper<V>,
    ): ResourceResponse<V> = service.findVersion(resourceType, catalogId, id, versionId).toResponse(mapper)

    fun <V : Any> register(
        resourceType: ResourceType,
        catalogId: String,
        pathSegment: String,
        registration: ResourceRegistration<V>,
        mapper: ResourceMapper<V>,
        validate: (V) -> Unit = {},
    ): ResponseEntity<Void> {
        validate(registration.content)
        val created = service.register(resourceType, catalogId, mapper.toPayload(registration.content), registration.version?.number)
        return ResponseEntity.created(URI.create("/catalogs/$catalogId/$pathSegment/${created.resource.id}")).build()
    }

    /**
     * Applies a JSON Patch to the current version, addressed as in [ResourceResponse]. An open version accepts changes
     * to `/content` and `/version/number`, and an archived one only to the mapper's `mutableAfterArchivePaths`.
     * [validatePublishable] also runs when the version is the one served publicly, as on publish.
     */
    fun <V : Any> patch(
        resourceType: ResourceType,
        catalogId: String,
        id: String,
        operations: List<JsonPatchOperation>,
        mapper: ResourceMapper<V>,
        validate: (V) -> Unit = {},
        validatePublishable: (V) -> Unit = {},
    ): ResourceResponse<V> {
        val updated = service.update(resourceType, catalogId, id) { current ->
            val patched = if (current.version.archived) {
                patchService.patch(current.toResponse(mapper), operations, mapper.mutableAfterArchivePaths) {
                    "Path(s) $it cannot be changed on an archived version."
                }
            } else {
                patchService.patch(current.toResponse(mapper), operations, OPEN_VERSION_PATHS) {
                    "Path(s) $it cannot be changed, only ${OPEN_VERSION_PATHS.sorted().joinToString(" and ")}."
                }
            }
            val values = patchService.read(patched, CONTENT, mapper.valuesClass)
            validate(values)
            if (current.changesPublicRdf()) validatePublishable(values)
            VersionChange(mapper.toPayload(values), patchService.read(patched, VERSION_NUMBER, SemVer::class.java))
        }
        publicationService.triggerHarvestIfPublished(resourceType, catalogId, updated.changesPublicRdf())
        return updated.toResponse(mapper)
    }

    /** Archives the current version once [validatePublishable] accepts its content. */
    fun <V : Any> archive(
        resourceType: ResourceType,
        catalogId: String,
        id: String,
        mapper: ResourceMapper<V>,
        validatePublishable: (V) -> Unit = {},
    ): ResourceResponse<V> = service.archive(resourceType, catalogId, id) { validatePublishable(mapper.toValues(it)) }.toResponse(mapper)

    /** Creates the next version of an archivable type's resource, see [CatalogResourceService.createVersion]. */
    fun createVersion(resourceType: ResourceType, catalogId: String, pathSegment: String, id: String): ResponseEntity<Void> {
        val created = service.createVersion(resourceType, catalogId, id)
        return ResponseEntity.created(URI.create("/catalogs/$catalogId/$pathSegment/$id/versions/${created.version.id}")).build()
    }

    fun deleteVersion(resourceType: ResourceType, catalogId: String, id: String, versionId: String) {
        service.deleteVersion(resourceType, catalogId, id, versionId)
    }

    /** Publishes the current version once [validatePublishable] accepts its content, unless it is already archived. */
    fun <V : Any> publish(
        resourceType: ResourceType,
        catalogId: String,
        id: String,
        mapper: ResourceMapper<V>,
        validatePublishable: (V) -> Unit = {},
    ): ResourceResponse<V> =
        publicationService.publish(resourceType, catalogId, id) { validatePublishable(mapper.toValues(it)) }.toResponse(mapper)

    fun <V : Any> unpublish(resourceType: ResourceType, catalogId: String, id: String, mapper: ResourceMapper<V>): ResourceResponse<V> =
        publicationService.unpublish(resourceType, catalogId, id).toResponse(mapper)

    fun delete(resourceType: ResourceType, catalogId: String, id: String) {
        service.delete(resourceType, catalogId, id)
    }

    /** Whether an edit to this version shows up on the public RDF routes, so harvest should run. */
    private fun VersionedResource.changesPublicRdf(): Boolean =
        resource.published && resource.latestPublishedVersionId == version.id && !version.archived

    private fun <V : Any> VersionedResource.toResponse(mapper: ResourceMapper<V>): ResourceResponse<V> = ResourceResponse(
        id = resource.id,
        catalogId = resource.catalogId,
        uri = resource.uri,
        created = resource.created,
        lastModified = resource.lastModified,
        published = resource.published,
        publishedDate = resource.publishedDate,
        latestPublishedVersionId = resource.latestPublishedVersionId,
        version = version.info(resource),
        content = mapper.toValues(version.data),
    )

    private fun ResourceVersionEntity.info(resource: CatalogResourceEntity) = ResourceVersionInfo(
        id = id,
        resourceId = resourceId,
        number = version,
        published = published,
        publishedDate = publishedDate,
        archived = archived,
        latestPublished = id == resource.latestPublishedVersionId,
        created = created,
        lastModified = lastModified,
    )

    private companion object {
        const val CONTENT = "/content"
        const val VERSION_NUMBER = "/version/number"
        val OPEN_VERSION_PATHS = setOf(CONTENT, VERSION_NUMBER)
    }
}
