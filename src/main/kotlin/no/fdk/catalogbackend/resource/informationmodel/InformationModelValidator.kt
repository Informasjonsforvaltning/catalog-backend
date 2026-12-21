package no.fdk.catalogbackend.resource.informationmodel

import no.fdk.catalogbackend.core.model.SemVer
import no.fdk.catalogbackend.core.rdf.addContactStringPrefix
import no.fdk.catalogbackend.core.rdf.isRdfIri
import no.fdk.catalogbackend.core.rdf.isValidFlexibleDate
import no.fdk.catalogbackend.core.rdf.isValidURI
import no.fdk.catalogbackend.core.rdf.roundTripError
import no.fdk.catalogbackend.exception.BadRequestException
import no.fdk.catalogbackend.resource.informationmodel.rdf.InformationModelRdfWriter
import org.apache.jena.rdf.model.ModelFactory
import org.apache.jena.riot.Lang
import org.springframework.stereotype.Component

/** What an information model needs before it is published: a title, and content the RDF writer keeps whole. */
@Component
class InformationModelValidator(private val rdfWriter: InformationModelRdfWriter) {
    /** Throws [BadRequestException] naming every reason [values] cannot be published in [catalogId]. */
    fun validatePublishable(catalogId: String, values: InformationModelValues) {
        val problems = problems(values).ifEmpty { listOfNotNull(rdfProblem(catalogId, values)) }
        if (problems.isNotEmpty()) {
            throw BadRequestException("The information model cannot be published: ${problems.joinToString("; ")}")
        }
    }

    /** Values the writer would drop or mangle, each named by its patch path. */
    internal fun problems(values: InformationModelValues): List<String> = buildList {
        if (values.title?.hasData() != true) add("/content/title is required")
        uri("/content/status", values.status)
        uri("/content/homepage", values.homepage)
        uri("/content/creator", values.creator)
        values.subjects?.forEachIndexed { i, subject -> requiredUri("/content/subjects/$i", subject) }
        values.relations?.forEachIndexed { i, relation ->
            requiredUri("/content/relations/$i/type", relation.type)
            requiredUri("/content/relations/$i/source", relation.source)
        }
        values.hasFormat?.forEachIndexed { i, document ->
            uri("/content/hasFormat/$i/language", document.language)
            uri("/content/hasFormat/$i/format", document.format)
            uri("/content/hasFormat/$i/seeAlso", document.seeAlso)
        }
        values.contactPoints?.forEachIndexed { i, contactPoint ->
            uri("/content/contactPoints/$i/url", contactPoint.url)
            email("/content/contactPoints/$i/email", contactPoint.email)
            val telephone = contactPoint.telephone
            if (!telephone.isNullOrBlank() && telephone.none { it in '0'..'9' }) add("/content/contactPoints/$i/telephone has no digits")
        }
        date("/content/issued", values.issued)
        date("/content/modified", values.modified)
    }

    /** Writes [values] with the real writer and reads it back as Turtle and as RDF/XML. */
    private fun rdfProblem(catalogId: String, values: InformationModelValues): String? {
        val model = ModelFactory.createDefaultModel()
        // The URI and number are core's own and always valid, so placeholders do.
        rdfWriter.writeModel(model, PLACEHOLDER_URI, catalogId, SemVer(1, 0, 0), values)
        return listOf(Lang.TURTLE, Lang.RDFXML).firstNotNullOfOrNull { lang ->
            model.roundTripError(lang)?.let { "the content does not give valid ${lang.label} ($it)" }
        }
    }

    /** Reports [value] at [path] when it is given but not an absolute URI that every served RDF format accepts. */
    private fun MutableList<String>.uri(path: String, value: String?) {
        if (!value.isNullOrEmpty() && !(value.isValidURI() && value.isRdfIri())) add("$path is not a valid absolute URI: $value")
    }

    /** Reports [value] at [path] when it is missing or not an absolute URI. */
    private fun MutableList<String>.requiredUri(path: String, value: String?) {
        if (value.isNullOrEmpty()) add("$path is required") else uri(path, value)
    }

    /** Reports [value] at [path] when it is given but not a year, year-month or date. */
    private fun MutableList<String>.date(path: String, value: String?) {
        if (!value.isNullOrEmpty() && !value.isValidFlexibleDate()) add("$path is not a year, year-month or date: $value")
    }

    /** Reports [value] at [path] when it is given but does not make the `mailto` IRI the writer emits. */
    private fun MutableList<String>.email(path: String, value: String?) {
        if (value.isNullOrEmpty()) return
        val mailto = value.addContactStringPrefix(MAILTO)
        val address = mailto?.removePrefix(MAILTO)
        val valid = address != null && address.substringBefore('@', "").isNotEmpty() &&
            address.substringAfter('@', "").isNotEmpty() && mailto.isRdfIri()
        if (!valid) add("$path is not an email address: $value")
    }

    private companion object {
        const val PLACEHOLDER_URI = "https://example.org/information-models/validation"
        const val MAILTO = "mailto:"
    }
}
