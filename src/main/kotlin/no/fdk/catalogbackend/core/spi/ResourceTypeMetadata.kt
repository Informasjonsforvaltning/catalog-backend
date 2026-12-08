package no.fdk.catalogbackend.core.spi

import no.fdk.catalogbackend.core.model.ResourceType

interface ResourceTypeMetadata {
    val resourceType: ResourceType

    /** URL segment for this type, e.g. `information-models`. */
    val pathSegment: String

    /** harvest-admin data source type, e.g. `ModellDCAT-AP-NO`. */
    val dataSourceType: String

    /** harvest-admin data type, e.g. `informationmodel`. */
    val harvestDataType: String

    /**
     * Whether versions of this type can be archived. An archivable type archives a version when it is published
     * and needs to create a new version befor edit, a non-archivable type keeps editing its one version.
     */
    val archivable: Boolean get() = false
}
