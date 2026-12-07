package no.fdk.catalogbackend.core.rdf

import no.fdk.catalogbackend.core.spi.ResourceRegistry
import no.fdk.catalogbackend.exception.NotFoundException
import org.apache.jena.rdf.model.Model
import org.apache.jena.rdf.model.ModelFactory
import org.apache.jena.riot.Lang
import org.apache.jena.sparql.vocabulary.FOAF
import org.apache.jena.vocabulary.DCAT
import org.apache.jena.vocabulary.DCTerms
import org.apache.jena.vocabulary.RDF
import org.apache.jena.vocabulary.VCARD4
import org.springframework.stereotype.Service

@Service
class RdfService(private val registry: ResourceRegistry) {
    fun serializeCatalog(catalogId: String, pathSegment: String, lang: Lang): String {
        val resourceType = resourceType(pathSegment)
        val writer = registry.rdfWriter(resourceType)

        val published = registry.store(resourceType).findAllPublished(catalogId)
        val versionsById = registry.versionStore(resourceType)
            .findByIds(published.mapNotNull { it.latestPublishedVersionId })
            .associateBy { it.id }
        val members = published.mapNotNull { resource ->
            resource.latestPublishedVersionId?.let(versionsById::get)?.let { resource to it }
        }

        val model = createModel()
        writer.writeCatalog(model, catalogId, members.map { it.first })
        members.forEach { (resource, version) -> writer.write(model, resource, version) }
        return model.createRDFResponse(lang)
    }

    /** The latest published version of a resource, under its stable URI. */
    fun serializeResource(pathSegment: String, id: String, lang: Lang): String {
        val resourceType = resourceType(pathSegment)

        val resource = registry.store(resourceType).findPublishedById(id)
            ?: throw NotFoundException("No published $resourceType with id $id")
        val version = resource.latestPublishedVersionId
            ?.let { registry.versionStore(resourceType).findByIds(listOf(it)).firstOrNull() }
            ?: throw NotFoundException("No published version of $resourceType with id $id")

        val model = createModel()
        registry.rdfWriter(resourceType).write(model, resource, version)
        return model.createRDFResponse(lang)
    }

    private fun resourceType(pathSegment: String) = registry.resourceTypeForPathSegment(pathSegment)
        ?: throw NotFoundException("Unknown resource path segment: $pathSegment")

    private fun createModel(): Model = ModelFactory.createDefaultModel().apply {
        setNsPrefixes(
            mapOf(
                "dcat" to DCAT.NS,
                "dct" to DCTerms.NS,
                "rdf" to RDF.uri,
                "foaf" to FOAF.NS,
                "vcard" to VCARD4.NS,
            ),
        )
    }
}
