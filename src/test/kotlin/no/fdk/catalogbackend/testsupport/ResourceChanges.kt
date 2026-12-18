package no.fdk.catalogbackend.testsupport

import no.fdk.catalogbackend.core.model.ResourceType
import no.fdk.catalogbackend.core.model.SemVer
import no.fdk.catalogbackend.core.service.CatalogResourceService
import no.fdk.catalogbackend.core.service.VersionChange
import no.fdk.catalogbackend.core.service.VersionedResource

/** Sets the payload, and the number when given, without the patch pipeline. */
fun CatalogResourceService.update(
    resourceType: ResourceType,
    catalogId: String,
    id: String,
    payload: Map<String, Any?>,
    version: SemVer? = null,
): VersionedResource = update(resourceType, catalogId, id) { VersionChange(payload, version) }
