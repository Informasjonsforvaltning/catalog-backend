package no.fdk.catalogbackend.core.persistence

import no.fdk.catalogbackend.core.model.ResourceType
import no.fdk.catalogbackend.core.model.SemVer
import no.fdk.catalogbackend.core.spi.ResourceVersionStore
import kotlin.reflect.KClass

/**
 * Generic [ResourceVersionStore] implementation. A resource type binds it to its own version entity and
 * repository:
 *
 * ```
 * @Component
 * class InformationModelVersionStore(repository: InformationModelVersionRepository) :
 *     JpaResourceVersionStore<InformationModelVersionEntity>(
 *         INFORMATION_MODEL, repository, InformationModelVersionEntity::class, ::InformationModelVersionEntity,
 *     )
 * ```
 */
abstract class JpaResourceVersionStore<T : ResourceVersionEntity>(
    override val resourceType: ResourceType,
    private val repository: ResourceVersionRepository<T>,
    private val entityType: KClass<T>,
    private val factory: () -> T,
) : ResourceVersionStore {
    override fun findVersions(resourceId: String): List<ResourceVersionEntity> =
        repository.findAllByResourceIdOrderByVersionMajorDescVersionMinorDescVersionPatchDesc(resourceId)

    override fun findCurrentVersion(resourceId: String): ResourceVersionEntity? =
        repository.findFirstByResourceIdOrderByVersionMajorDescVersionMinorDescVersionPatchDesc(resourceId)

    override fun findCurrentVersions(resourceIds: Collection<String>): Map<String, ResourceVersionEntity> = if (resourceIds.isEmpty()) {
        emptyMap()
    } else {
        repository.findAllByResourceIdIn(resourceIds)
            .groupBy { it.resourceId }
            .mapValues { (_, versions) -> versions.maxBy { it.version } }
    }

    override fun findVersion(catalogId: String, versionId: String): ResourceVersionEntity? =
        repository.findByIdAndCatalogId(versionId, catalogId)

    override fun findPublishedVersion(resourceId: String, version: SemVer): ResourceVersionEntity? =
        repository.findByResourceIdAndVersionMajorAndVersionMinorAndVersionPatchAndPublishedIsTrue(
            resourceId,
            version.major,
            version.minor,
            version.patch,
        )

    override fun findByIds(versionIds: Collection<String>): List<ResourceVersionEntity> =
        if (versionIds.isEmpty()) emptyList() else repository.findAllById(versionIds)

    override fun hasArchived(resourceId: String): Boolean = repository.existsByResourceIdAndArchivedIsTrue(resourceId)

    override fun save(entity: ResourceVersionEntity): ResourceVersionEntity = repository.save(entity.narrow())

    override fun delete(entity: ResourceVersionEntity) = repository.delete(entity.narrow())

    override fun newVersion(): ResourceVersionEntity = factory()

    @Suppress("UNCHECKED_CAST")
    private fun ResourceVersionEntity.narrow(): T = if (entityType.isInstance(this)) {
        this as T
    } else {
        throw IllegalArgumentException(
            "Resource type $resourceType versions are backed by ${entityType.simpleName} but was handed a ${this::class.simpleName}",
        )
    }
}
