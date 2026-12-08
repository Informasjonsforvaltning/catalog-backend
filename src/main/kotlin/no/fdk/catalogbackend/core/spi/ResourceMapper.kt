package no.fdk.catalogbackend.core.spi

import no.fdk.catalogbackend.core.model.ResourceType
import no.fdk.catalogbackend.core.model.SemVer
import no.fdk.catalogbackend.core.persistence.CatalogResourceEntity
import no.fdk.catalogbackend.core.persistence.ResourceVersionEntity

/**
 * Translates between a type's public shape and what core stores: a resource identity plus one version,
 * whose content is an opaque `jsonb` payload.
 *
 * @param V the write payload accepted from clients
 * @param D the response shape, adding server-owned fields
 */
interface ResourceMapper<V : Any, D : Any> {
    val resourceType: ResourceType

    /** The version content, without the version number (which core stores in its own columns). */
    fun toPayload(values: V): Map<String, Any?>

    /** The version number a client asked for, or null to let core keep or assign one. */
    fun versionOf(values: V): SemVer? = null

    fun toDto(resource: CatalogResourceEntity, version: ResourceVersionEntity): D

    /**
     * JSON Patch paths that may still change on an archived version, e.g. internal working fields.
     */
    val mutableAfterArchivePaths: Set<String> get() = emptySet()

    /** Strips server-owned fields from a DTO. */
    fun toValues(dto: D): V
}
