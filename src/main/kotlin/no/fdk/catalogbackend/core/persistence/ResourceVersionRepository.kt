package no.fdk.catalogbackend.core.persistence

import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.repository.NoRepositoryBean

/**
 * Derived queries every version table inherits, a type declares its version repository by extending this
 * with its concrete version entity.
 */
@NoRepositoryBean
interface ResourceVersionRepository<T : ResourceVersionEntity> : JpaRepository<T, String> {
    fun findAllByResourceIdOrderByVersionMajorDescVersionMinorDescVersionPatchDesc(resourceId: String): List<T>

    fun findFirstByResourceIdOrderByVersionMajorDescVersionMinorDescVersionPatchDesc(resourceId: String): T?

    fun findAllByResourceIdIn(resourceIds: Collection<String>): List<T>

    fun findByIdAndCatalogId(id: String, catalogId: String): T?

    fun findByResourceIdAndVersionMajorAndVersionMinorAndVersionPatchAndPublishedIsTrue(
        resourceId: String,
        versionMajor: Int,
        versionMinor: Int,
        versionPatch: Int,
    ): T?

    fun existsByResourceIdAndArchivedIsTrue(resourceId: String): Boolean
}
