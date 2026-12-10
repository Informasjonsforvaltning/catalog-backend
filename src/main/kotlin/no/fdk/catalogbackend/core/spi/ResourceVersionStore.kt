package no.fdk.catalogbackend.core.spi

import no.fdk.catalogbackend.core.model.ResourceType
import no.fdk.catalogbackend.core.model.SemVer
import no.fdk.catalogbackend.core.persistence.ResourceVersionEntity

/**
 * Storage port for the versions of one resource type. Non-generic for the same reason as [ResourceStore].
 */
interface ResourceVersionStore {
    val resourceType: ResourceType

    /** Every version of a resource, highest version first. */
    fun findVersions(resourceId: String): List<ResourceVersionEntity>

    /** The highest version of a resource, which is the one clients read and edit. */
    fun findCurrentVersion(resourceId: String): ResourceVersionEntity?

    /** [findCurrentVersion] for many resources at once, keyed by resource id. */
    fun findCurrentVersions(resourceIds: Collection<String>): Map<String, ResourceVersionEntity>

    fun findVersion(catalogId: String, versionId: String): ResourceVersionEntity?

    /** The version of a resource with this number, if it has been published. */
    fun findPublishedVersion(resourceId: String, version: SemVer): ResourceVersionEntity?

    fun findByIds(versionIds: Collection<String>): List<ResourceVersionEntity>

    /** Whether any version of the resource is archived. */
    fun hasArchived(resourceId: String): Boolean

    fun save(entity: ResourceVersionEntity): ResourceVersionEntity

    fun delete(entity: ResourceVersionEntity)

    /** Core cannot instantiate a concrete entity, so the type supplies the factory. */
    fun newVersion(): ResourceVersionEntity
}
