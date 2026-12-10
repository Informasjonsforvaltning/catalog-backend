package no.fdk.catalogbackend.core.rdf

import no.fdk.catalogbackend.core.model.ResourceType
import no.fdk.catalogbackend.core.model.SemVer
import no.fdk.catalogbackend.core.persistence.CatalogResourceEntity
import no.fdk.catalogbackend.core.persistence.ResourceVersionEntity
import no.fdk.catalogbackend.core.spi.ResourceRegistry
import no.fdk.catalogbackend.exception.BadRequestException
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
import org.springframework.transaction.annotation.Transactional
import org.springframework.web.util.UriComponentsBuilder

/** A serialized graph. [contentLocation] names the version it holds. */
data class RdfGraph(val body: String, val contentLocation: String?)

@Service
class RdfService(private val registry: ResourceRegistry) {
    @Transactional(readOnly = true)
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
    @Transactional(readOnly = true)
    fun serializeResource(pathSegment: String, id: String, lang: Lang): RdfGraph {
        val resourceType = resourceType(pathSegment)
        val resource = findPublished(resourceType, id)
        val version = resource.latestPublishedVersionId
            ?.let { registry.versionStore(resourceType).findByIds(listOf(it)).firstOrNull() }
            ?: throw NotFoundException("No published version of $resourceType with id $id")

        return graph(resourceType, resource, version, lang)
    }

    /**
     * One published version of an archivable types resource,
     * bad request when the type is not archivable or the version is not published.
     */
    @Transactional(readOnly = true)
    fun serializeVersion(pathSegment: String, id: String, version: String, lang: Lang): RdfGraph {
        val resourceType = resourceType(pathSegment)
        if (!registry.metadata(resourceType).archivable) {
            throw BadRequestException("$resourceType has a single, editable version; omit ?version")
        }
        val semVer = SemVer.parseOrNull(version) ?: throw BadRequestException("Version must be major.minor.patch, e.g. 1.2.0")
        val resource = findPublished(resourceType, id)
        val published = registry.versionStore(resourceType).findPublishedVersion(resource.id, semVer)
            ?: throw NotFoundException("No published version $version of $resourceType with id $id")

        return graph(resourceType, resource, published, lang)
    }

    private fun graph(resourceType: ResourceType, resource: CatalogResourceEntity, version: ResourceVersionEntity, lang: Lang): RdfGraph {
        val model = createModel()
        registry.rdfWriter(resourceType).write(model, resource, version)
        val metadata = registry.metadata(resourceType)
        return RdfGraph(
            body = model.createRDFResponse(lang),
            contentLocation = if (metadata.archivable) versionLocation(metadata.pathSegment, resource.id, version.version) else null,
        )
    }

    private fun versionLocation(pathSegment: String, id: String, version: SemVer): String = UriComponentsBuilder
        .fromPath("/graphs/{pathSegment}/{id}")
        .queryParam("version", version.toString())
        .buildAndExpand(pathSegment, id)
        .encode()
        .toUriString()

    private fun findPublished(resourceType: ResourceType, id: String): CatalogResourceEntity =
        registry.store(resourceType).findPublishedById(id) ?: throw NotFoundException("No published $resourceType with id $id")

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
