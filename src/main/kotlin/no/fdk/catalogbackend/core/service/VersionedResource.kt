package no.fdk.catalogbackend.core.service

import no.fdk.catalogbackend.core.model.SemVer
import no.fdk.catalogbackend.core.persistence.CatalogResourceEntity
import no.fdk.catalogbackend.core.persistence.ResourceVersionEntity

/** A resource identity together with one of its versions. */
data class VersionedResource(val resource: CatalogResourceEntity, val version: ResourceVersionEntity)

/** A resource identity together with all of its versions, highest version first. */
data class ResourceVersions(val resource: CatalogResourceEntity, val versions: List<ResourceVersionEntity>)

/** The payload a change sets on the current version, and its number when given. */
data class VersionChange(val payload: Map<String, Any?>, val version: SemVer? = null)
