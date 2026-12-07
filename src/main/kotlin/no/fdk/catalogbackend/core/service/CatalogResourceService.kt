package no.fdk.catalogbackend.core.service

import no.fdk.catalogbackend.core.model.ResourceType
import no.fdk.catalogbackend.core.model.SemVer
import no.fdk.catalogbackend.core.persistence.CatalogResourceEntity
import no.fdk.catalogbackend.core.persistence.ResourceVersionEntity
import no.fdk.catalogbackend.core.spi.ResourceRegistry
import no.fdk.catalogbackend.exception.NotFoundException
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Instant
import java.time.temporal.ChronoUnit
import java.util.UUID

/**
 * CRUD for any resource type, working in resource identities, their versions and opaque `jsonb` payloads.
 */
@Service
class CatalogResourceService(private val registry: ResourceRegistry, private val resourceUriService: ResourceUriService) {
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

        return VersionedResource(savedResource, versionStore.save(firstVersion))
    }

    /** Replaces the content of the current version, and its version number when [version] is given. */
    @Transactional
    fun update(
        resourceType: ResourceType,
        catalogId: String,
        id: String,
        payload: Map<String, Any?>,
        version: SemVer? = null,
    ): VersionedResource {
        val now = now()
        val resource = findById(resourceType, catalogId, id).apply { lastModified = now }
        val current = currentVersion(resourceType, resource).apply {
            this.data = payload
            if (version != null) this.version = version
            this.lastModified = now
        }

        return VersionedResource(
            registry.store(resourceType).save(resource),
            registry.versionStore(resourceType).save(current),
        )
    }

    /** Deletes the resource; its versions go with it (`ON DELETE CASCADE`). */
    @Transactional
    fun delete(resourceType: ResourceType, catalogId: String, id: String) {
        registry.store(resourceType).delete(findById(resourceType, catalogId, id))
    }

    /**
     * Counts per catalog across every registered type, restricted to [catalogIds] when given.
     */
    fun countsPerCatalog(catalogIds: Collection<String>?): Map<ResourceType, Map<String, Long>> =
        registry.stores().associate { it.resourceType to it.countsPerCatalog(catalogIds) }

    private fun missingVersion(resource: CatalogResourceEntity): Nothing =
        throw IllegalStateException("Resource ${resource.id} in catalog ${resource.catalogId} has no version")

    companion object {
        val INITIAL_VERSION = SemVer(0, 1, 0)

        /** Postgres `timestamptz` is microsecond-precision. */
        fun now(): Instant = Instant.now().truncatedTo(ChronoUnit.MICROS)
    }
}
