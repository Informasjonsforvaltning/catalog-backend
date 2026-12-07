package no.fdk.catalogbackend.core.service

import no.fdk.catalogbackend.core.persistence.CatalogResourceEntity
import no.fdk.catalogbackend.core.persistence.ResourceVersionEntity

/** A resource identity together with one of its versions. */
data class VersionedResource(val resource: CatalogResourceEntity, val version: ResourceVersionEntity)
