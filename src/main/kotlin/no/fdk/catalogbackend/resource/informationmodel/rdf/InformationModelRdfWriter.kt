package no.fdk.catalogbackend.resource.informationmodel.rdf

import no.fdk.catalogbackend.config.ApplicationProperties
import no.fdk.catalogbackend.core.model.SemVer
import no.fdk.catalogbackend.core.persistence.CatalogResourceEntity
import no.fdk.catalogbackend.core.persistence.ResourceVersionEntity
import no.fdk.catalogbackend.core.rdf.addContactPoints
import no.fdk.catalogbackend.core.rdf.safeAddFlexibleDateLiteral
import no.fdk.catalogbackend.core.rdf.safeAddLinkedProperties
import no.fdk.catalogbackend.core.rdf.safeAddLinkedProperty
import no.fdk.catalogbackend.core.rdf.safeAddLocalizedString
import no.fdk.catalogbackend.core.rdf.safeAddRelations
import no.fdk.catalogbackend.core.rdf.safeAddStringLiteral
import no.fdk.catalogbackend.core.rdf.safeCreateResource
import no.fdk.catalogbackend.core.rdf.vocabulary.ADMS
import no.fdk.catalogbackend.core.rdf.vocabulary.MODELLDCATNO
import no.fdk.catalogbackend.core.service.ResourceUriService
import no.fdk.catalogbackend.core.spi.ResourceRdfWriter
import no.fdk.catalogbackend.resource.informationmodel.INFORMATION_MODEL
import no.fdk.catalogbackend.resource.informationmodel.InformationModelValues
import org.apache.jena.rdf.model.Model
import org.apache.jena.sparql.vocabulary.FOAF
import org.apache.jena.vocabulary.DCAT
import org.apache.jena.vocabulary.DCTerms
import org.apache.jena.vocabulary.OWL
import org.apache.jena.vocabulary.RDF
import org.springframework.stereotype.Component
import tools.jackson.databind.ObjectMapper

@Component
class InformationModelRdfWriter(
    private val resourceUriService: ResourceUriService,
    private val applicationProperties: ApplicationProperties,
    private val objectMapper: ObjectMapper,
) : ResourceRdfWriter {
    override val resourceType = INFORMATION_MODEL

    override fun writeCatalog(model: Model, catalogId: String, members: List<CatalogResourceEntity>) {
        model.setNsPrefix("modelldcatno", MODELLDCATNO.URI)

        val organizationUri = organizationUri(catalogId)
        val catalog = model.safeCreateResource(resourceUriService.catalogUri(INFORMATION_MODEL, catalogId))
            .addProperty(RDF.type, DCAT.Catalog)
            .addProperty(DCTerms.publisher, model.safeCreateResource(organizationUri))

        members.forEach { entity ->
            val resourceUri = entity.uri ?: resourceUriService.resourceUri(INFORMATION_MODEL, entity.id)
            catalog.addProperty(MODELLDCATNO.model, model.safeCreateResource(resourceUri))
        }
    }

    override fun write(model: Model, resource: CatalogResourceEntity, version: ResourceVersionEntity) {
        model.setNsPrefix("modelldcatno", MODELLDCATNO.URI)
        model.setNsPrefix("adms", ADMS.URI)
        model.setNsPrefix("owl", OWL.getURI())

        val values = objectMapper.convertValue(version.data ?: emptyMap<String, Any?>(), InformationModelValues::class.java)
        val resourceUri = resource.uri ?: resourceUriService.resourceUri(INFORMATION_MODEL, resource.id)
        writeModel(model, resourceUri, resource.catalogId, version.version, values)
    }

    /** Writes [values] as version [version] of the information model [resourceUri] in [catalogId]. */
    fun writeModel(model: Model, resourceUri: String, catalogId: String, version: SemVer, values: InformationModelValues) {
        val organizationUri = organizationUri(catalogId)

        model.safeCreateResource(organizationUri)
            .addProperty(RDF.type, FOAF.Agent)
            .addProperty(DCTerms.identifier, catalogId)

        model.safeCreateResource(resourceUri)
            .addProperty(RDF.type, MODELLDCATNO.InformationModel)
            .addProperty(DCTerms.publisher, model.safeCreateResource(organizationUri))
            .safeAddLocalizedString(DCTerms.title, values.title)
            .safeAddLocalizedString(DCTerms.description, values.description)
            .safeAddLinkedProperty(ADMS.status, values.status)
            .safeAddLinkedProperty(FOAF.homepage, values.homepage)
            .safeAddStringLiteral(OWL.versionInfo, version.toString())
            .safeAddLinkedProperty(DCTerms.creator, values.creator)
            .safeAddLinkedProperties(DCTerms.subject, values.subjects)
            .safeAddRelations(values.relations)
            .addModelDocuments(values.hasFormat)
            .safeAddFlexibleDateLiteral(DCTerms.issued, values.issued)
            .safeAddFlexibleDateLiteral(DCTerms.modified, values.modified)
            .addContactPoints(values.contactPoints)
    }

    private fun organizationUri(catalogId: String): String = "${applicationProperties.organizationCatalogUri}/organizations/$catalogId"
}
