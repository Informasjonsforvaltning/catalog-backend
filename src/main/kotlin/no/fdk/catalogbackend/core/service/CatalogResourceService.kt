package no.fdk.catalogbackend.core.service

import no.fdk.catalogbackend.core.history.ResourceHistoryRecorder
import no.fdk.catalogbackend.core.model.ResourceType
import no.fdk.catalogbackend.core.model.SemVer
import no.fdk.catalogbackend.core.persistence.CatalogResourceEntity
import no.fdk.catalogbackend.core.persistence.ResourceVersionEntity
import no.fdk.catalogbackend.core.search.SearchIndexQueue
import no.fdk.catalogbackend.core.spi.ResourceRegistry
import no.fdk.catalogbackend.exception.BadRequestException
import no.fdk.catalogbackend.exception.ConflictException
import no.fdk.catalogbackend.exception.NotFoundException
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Propagation
import org.springframework.transaction.annotation.Transactional
import java.time.Instant
import java.time.temporal.ChronoUnit
import java.util.UUID

/** CRUD for any resource type, working in resource identities, their versions and opaque `jsonb` payloads. */
@Service
class CatalogResourceService(
    private val registry: ResourceRegistry,
    private val resourceUriService: ResourceUriService,
    private val searchIndexQueue: SearchIndexQueue,
    private val history: ResourceHistoryRecorder,
) {
    /** Every resource in a catalog, each with its current version. */
    @Transactional(readOnly = true)
    fun findAll(resourceType: ResourceType, catalogId: String): List<VersionedResource> {
        val resources = registry.store(resourceType).findAll(catalogId)
        val versions = registry.versionStore(resourceType).findCurrentVersions(resources.map { it.id })
        return resources.map { VersionedResource(it, versions[it.id] ?: missingVersion(it)) }
    }

    /** The resource identity, without loading a version. */
    fun findById(resourceType: ResourceType, catalogId: String, id: String): CatalogResourceEntity =
        registry.store(resourceType).findById(catalogId, id)
            ?: throw NotFoundException("No $resourceType with id $id in catalog $catalogId")

    /** The resource with its current version. */
    @Transactional(readOnly = true)
    fun findCurrent(resourceType: ResourceType, catalogId: String, id: String): VersionedResource {
        val resource = findById(resourceType, catalogId, id)
        return VersionedResource(resource, currentVersion(resourceType, resource))
    }

    /** The resource with all of its versions, highest version first. */
    @Transactional(readOnly = true)
    fun findVersions(resourceType: ResourceType, catalogId: String, id: String): ResourceVersions {
        val resource = findById(resourceType, catalogId, id)
        return ResourceVersions(resource, registry.versionStore(resourceType).findVersions(resource.id))
    }

    /** The resource with one of its versions. */
    @Transactional(readOnly = true)
    fun findVersion(resourceType: ResourceType, catalogId: String, id: String, versionId: String): VersionedResource =
        requireVersion(resourceType, findById(resourceType, catalogId, id), versionId)

    /** Lookup shared by read and write paths, so a write never runs through the read-only [findVersion]. */
    private fun requireVersion(resourceType: ResourceType, resource: CatalogResourceEntity, versionId: String): VersionedResource {
        val version = registry.versionStore(resourceType).findVersion(resource.catalogId, versionId)
            ?.takeIf { it.resourceId == resource.id }
            ?: throw NotFoundException("No version $versionId of resource ${resource.id} in catalog ${resource.catalogId}")
        return VersionedResource(resource, version)
    }

    /** Every change takes this first, so changes to one resource run in turn and each history entry starts where the last ended. */
    @Transactional(propagation = Propagation.MANDATORY)
    fun lockForChange(resourceType: ResourceType, catalogId: String, id: String): CatalogResourceEntity =
        registry.store(resourceType).findByIdForUpdate(catalogId, id)
            ?: throw NotFoundException("No $resourceType with id $id in catalog $catalogId")

    fun currentVersion(resourceType: ResourceType, resource: CatalogResourceEntity): ResourceVersionEntity =
        registry.versionStore(resourceType).findCurrentVersion(resource.id) ?: missingVersion(resource)

    @Transactional
    fun register(resourceType: ResourceType, catalogId: String, payload: Map<String, Any?>, version: SemVer? = null): VersionedResource {
        val store = registry.store(resourceType)
        val versionStore = registry.versionStore(resourceType)
        val now = now()

        val resource = store.newEntity().apply {
            this.id = UUID.randomUUID().toString()
            this.catalogId = catalogId
            this.created = now
            this.lastModified = now
            this.uri = resourceUriService.resourceUri(resourceType, this.id)
        }
        val savedResource = store.save(resource)

        val firstVersion = versionStore.newVersion().apply {
            this.id = UUID.randomUUID().toString()
            this.resourceId = savedResource.id
            this.catalogId = catalogId
            this.version = version ?: INITIAL_VERSION
            this.created = now
            this.lastModified = now
            this.data = payload
        }

        val savedVersion = versionStore.save(firstVersion)
        history.record(resourceType, savedResource, null, history.snapshot(resourceType, savedVersion), now)
        searchIndexQueue.enqueue(resourceType, catalogId, savedResource.id)
        return VersionedResource(savedResource, savedVersion)
    }

    /** Replaces the content of the current version, and its version number when the change gives one. */
    @Transactional
    fun update(resourceType: ResourceType, catalogId: String, id: String, change: (VersionedResource) -> VersionChange): VersionedResource {
        val resource = lockForChange(resourceType, catalogId, id)
        val now = now()
        val current = currentVersion(resourceType, resource)
        val before = history.snapshot(resourceType, current)
        val (payload, version) = change(VersionedResource(resource, current))
        if (version != null && version != current.version) {
            requireRenumberable(resourceType, current, version)
            current.version = version
        }
        current.data = payload
        current.lastModified = now
        resource.lastModified = now

        history.record(resourceType, resource, before, history.snapshot(resourceType, current), now)
        searchIndexQueue.enqueue(resourceType, catalogId, id)
        return VersionedResource(
            registry.store(resourceType).save(resource),
            registry.versionStore(resourceType).save(current),
        )
    }

    /** Deletes the resource; its versions go with it (`ON DELETE CASCADE`). */
    @Transactional
    fun delete(resourceType: ResourceType, catalogId: String, id: String) {
        val resource = lockForChange(resourceType, catalogId, id)
        if (registry.versionStore(resourceType).hasArchived(resource.id)) {
            throw BadRequestException("Resource $id in catalog $catalogId has archived versions and cannot be deleted")
        }
        registry.store(resourceType).delete(resource)
        history.deleteAll(resourceType, resource)
        searchIndexQueue.enqueue(resourceType, catalogId, id)
    }

    /** Archives the current version without publishing it, once [check] accepts its payload. */
    @Transactional
    fun archive(resourceType: ResourceType, catalogId: String, id: String, check: (Map<String, Any?>?) -> Unit = {}): VersionedResource {
        requireArchiving(resourceType)
        val resource = lockForChange(resourceType, catalogId, id)
        val now = now()
        resource.lastModified = now
        val current = currentVersion(resourceType, resource)
        if (current.archived) {
            throw BadRequestException("Version ${current.version} of resource $id in catalog $catalogId is already archived")
        }
        check(current.data)
        current.archived = true
        current.lastModified = now

        searchIndexQueue.enqueue(resourceType, catalogId, id)
        return VersionedResource(
            registry.store(resourceType).save(resource),
            registry.versionStore(resourceType).save(current),
        )
    }

    /**
     * Creates the next version from the current, archived one, with its content and the next patch number.
     * Only for archivable types, and only while there is no open version.
     */
    @Transactional
    fun createVersion(resourceType: ResourceType, catalogId: String, id: String): VersionedResource {
        requireArchiving(resourceType)
        val resource = lockForChange(resourceType, catalogId, id)
        val now = now()
        resource.lastModified = now
        val current = currentVersion(resourceType, resource)
        if (!current.archived) {
            throw ConflictException("Resource $id in catalog $catalogId already has an open version ${current.version}")
        }

        val next = registry.versionStore(resourceType).newVersion().apply {
            this.id = UUID.randomUUID().toString()
            this.resourceId = resource.id
            this.catalogId = catalogId
            this.version = current.version.copy(patch = current.version.patch + 1)
            this.created = now
            this.lastModified = now
            this.data = current.data?.toMap()
        }

        history.record(resourceType, resource, history.snapshot(resourceType, current), history.snapshot(resourceType, next), now)
        searchIndexQueue.enqueue(resourceType, catalogId, id)
        return VersionedResource(
            registry.store(resourceType).save(resource),
            registry.versionStore(resourceType).save(next),
        )
    }

    /**
     * Deletes one version of a resource, so the next highest becomes current again. Only an open version
     * that was never published can go, and never a resource's only version (delete the resource instead).
     */
    @Transactional
    fun deleteVersion(resourceType: ResourceType, catalogId: String, id: String, versionId: String) {
        val versionStore = registry.versionStore(resourceType)
        val (resource, version) = requireVersion(resourceType, lockForChange(resourceType, catalogId, id), versionId)
        when {
            version.archived -> throw BadRequestException("Version ${version.version} is archived and cannot be deleted")
            version.published -> throw BadRequestException("Version ${version.version} has been published and cannot be deleted")
        }
        val remaining = versionStore.findVersions(resource.id).filter { it.id != version.id }
        if (remaining.isEmpty()) {
            throw BadRequestException("Version ${version.version} is the only version of resource $id, delete the resource instead")
        }

        val before = history.snapshot(resourceType, version)
        val now = now()
        versionStore.delete(version)
        resource.lastModified = now
        registry.store(resourceType).save(resource)
        history.record(resourceType, resource, before, history.snapshot(resourceType, remaining.maxBy { it.version }), now)
        searchIndexQueue.enqueue(resourceType, catalogId, id)
    }

    /**
     * Counts per catalog across every registered type, restricted to [catalogIds] when given.
     */
    fun countsPerCatalog(catalogIds: Collection<String>?): Map<ResourceType, Map<String, Long>> =
        registry.stores().associate { it.resourceType to it.countsPerCatalog(catalogIds) }

    private fun requireArchiving(resourceType: ResourceType) {
        if (!registry.metadata(resourceType).archivable) {
            throw BadRequestException("$resourceType is not archivable, so it has only one version and cannot archive it")
        }
    }

    private fun requireRenumberable(resourceType: ResourceType, current: ResourceVersionEntity, version: SemVer) {
        if (current.archived) {
            throw BadRequestException("Version ${current.version} is archived, its number cannot change")
        }
        val highestOther = registry.versionStore(resourceType).findVersions(current.resourceId)
            .filter { it.id != current.id }
            .maxOfOrNull { it.version }
        if (highestOther != null && version <= highestOther) {
            throw BadRequestException("Version $version must be higher than the previous version $highestOther")
        }
    }

    private fun missingVersion(resource: CatalogResourceEntity): Nothing =
        throw IllegalStateException("Resource ${resource.id} in catalog ${resource.catalogId} has no version")

    companion object {
        val INITIAL_VERSION = SemVer(0, 1, 0)

        /** Postgres `timestamptz` is microsecond-precision. */
        fun now(): Instant = Instant.now().truncatedTo(ChronoUnit.MICROS)
    }
}
