package no.fdk.catalogbackend.core.service

import no.fdk.catalogbackend.core.persistence.CatalogResourceEntity
import no.fdk.catalogbackend.core.persistence.ResourceVersionEntity

/** A resource identity together with one of its versions. */
data class VersionedResource(val resource: CatalogResourceEntity, val version: ResourceVersionEntity)

/** A resource identity together with all of its versions, highest version first. */
data class ResourceVersions(val resource: CatalogResourceEntity, val versions: List<ResourceVersionEntity>)
