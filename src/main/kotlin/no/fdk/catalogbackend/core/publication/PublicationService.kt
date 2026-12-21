package no.fdk.catalogbackend.core.publication

import no.fdk.catalogbackend.core.history.ResourceHistoryRecorder
import no.fdk.catalogbackend.core.model.ResourceType
import no.fdk.catalogbackend.core.model.SemVer
import no.fdk.catalogbackend.core.search.SearchIndexQueue
import no.fdk.catalogbackend.core.service.CatalogResourceService
import no.fdk.catalogbackend.core.service.VersionedResource
import no.fdk.catalogbackend.core.spi.ResourceRegistry
import no.fdk.catalogbackend.exception.BadRequestException
import org.springframework.context.ApplicationEventPublisher
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

@Service
class PublicationService(
    private val catalogResourceService: CatalogResourceService,
    private val registry: ResourceRegistry,
    private val eventPublisher: ApplicationEventPublisher,
    private val searchIndexQueue: SearchIndexQueue,
    private val history: ResourceHistoryRecorder,
) {
    /** Publishes the resource's current version and makes it the one served on the public RDF routes. */
    @Transactional
    fun publish(resourceType: ResourceType, catalogId: String, id: String, check: (Map<String, Any?>?) -> Unit = {}): VersionedResource {
        val store = registry.store(resourceType)
        val resource = catalogResourceService.lockForChange(resourceType, catalogId, id)
        val version = catalogResourceService.currentVersion(resourceType, resource)

        if (resource.published && resource.latestPublishedVersionId == version.id) {
            throw BadRequestException("Resource $id in catalog $catalogId is already published")
        }
        if (!version.archived) check(version.data)

        // Evaluate before saving published=true — otherwise every publish looks like a first publish.
        val isFirstPublishInCatalog = !store.hasPublished(catalogId)
        val now = CatalogResourceService.now()
        val archives = registry.metadata(resourceType).archivable && !version.archived
        val renumbers = archives && version.versionMajor == 0
        val beforeRenumber = if (renumbers) history.snapshot(resourceType, version) else null

        if (archives) {
            if (renumbers) version.version = FIRST_PUBLISHED_VERSION
            version.archived = true
        }
        version.published = true
        if (version.publishedDate == null) version.publishedDate = now
        version.lastModified = now
        val savedVersion = registry.versionStore(resourceType).save(version)

        resource.published = true
        // Keep the original first-published timestamp across unpublish/republish cycles.
        if (resource.publishedDate == null) {
            resource.publishedDate = now
        }
        resource.latestPublishedVersionId = savedVersion.id
        resource.lastModified = now
        val saved = store.save(resource)
        if (beforeRenumber != null) history.record(resourceType, saved, beforeRenumber, history.snapshot(resourceType, savedVersion), now)
        searchIndexQueue.enqueue(resourceType, catalogId, id)

        eventPublisher.publishEvent(
            HarvestCatalogEvent(
                resourceType = resourceType,
                catalogId = catalogId,
                createDataSource = isFirstPublishInCatalog,
            ),
        )

        return VersionedResource(saved, savedVersion)
    }

    /** Withdraws the resource from the public routes and harvest. Its versions are left untouched. */
    @Transactional
    fun unpublish(resourceType: ResourceType, catalogId: String, id: String): VersionedResource {
        val store = registry.store(resourceType)
        val resource = catalogResourceService.lockForChange(resourceType, catalogId, id)

        if (!resource.published) {
            throw BadRequestException("Resource $id in catalog $catalogId is not published")
        }

        resource.published = false
        resource.lastModified = CatalogResourceService.now()
        val saved = store.save(resource)
        searchIndexQueue.enqueue(resourceType, catalogId, id)

        eventPublisher.publishEvent(HarvestCatalogEvent(resourceType = resourceType, catalogId = catalogId))

        return VersionedResource(saved, catalogResourceService.currentVersion(resourceType, saved))
    }

    /**
     * Request harvest after a patch on an already-published resource.
     * Transactional so [HarvestCatalogEvent] is registered and delivered AFTER_COMMIT
     * even when the preceding update has already committed.
     */
    @Transactional
    fun triggerHarvestIfPublished(resourceType: ResourceType, catalogId: String, published: Boolean) {
        if (published) {
            eventPublisher.publishEvent(HarvestCatalogEvent(resourceType = resourceType, catalogId = catalogId))
        }
    }

    private companion object {
        val FIRST_PUBLISHED_VERSION = SemVer(1, 0, 0)
    }
}
