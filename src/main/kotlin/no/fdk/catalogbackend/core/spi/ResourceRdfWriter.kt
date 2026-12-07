package no.fdk.catalogbackend.core.spi

import no.fdk.catalogbackend.core.model.ResourceType
import no.fdk.catalogbackend.core.persistence.CatalogResourceEntity
import no.fdk.catalogbackend.core.persistence.ResourceVersionEntity
import org.apache.jena.rdf.model.Model

interface ResourceRdfWriter {
    val resourceType: ResourceType

    /** Writes the catalog shell and its membership links for [members]. */
    fun writeCatalog(model: Model, catalogId: String, members: List<CatalogResourceEntity>)

    /** Writes one version of a resource under the resource's stable URI, does not emit catalog triples. */
    fun write(model: Model, resource: CatalogResourceEntity, version: ResourceVersionEntity)
}
