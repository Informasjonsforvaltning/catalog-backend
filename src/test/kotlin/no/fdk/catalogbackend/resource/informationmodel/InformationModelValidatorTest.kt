package no.fdk.catalogbackend.resource.informationmodel

import no.fdk.catalogbackend.config.ApplicationProperties
import no.fdk.catalogbackend.core.model.ContactPoint
import no.fdk.catalogbackend.core.model.LocalizedStrings
import no.fdk.catalogbackend.core.model.ResourceRelation
import no.fdk.catalogbackend.exception.BadRequestException
import no.fdk.catalogbackend.resource.informationmodel.rdf.InformationModelRdfWriter
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.mockito.kotlin.mock
import tools.jackson.module.kotlin.jacksonObjectMapper
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

@Tag("unit")
class InformationModelValidatorTest {
    private val properties = ApplicationProperties(
        resourceIdentifierHost = "http://localhost:5050",
        catalogBackendUri = "http://localhost:5050",
        organizationCatalogUri = "http://localhost:5050",
        harvestAdminUri = "http://localhost:5050",
    )
    private val validator = InformationModelValidator(InformationModelRdfWriter(mock(), properties, jacksonObjectMapper()))
    private val titled = InformationModelValues(title = LocalizedStrings(nb = "Modell"))

    private fun failure(values: InformationModelValues): String =
        assertFailsWith<BadRequestException> { validator.validatePublishable("910244132", values) }.message!!

    @Test
    fun `a titled model with valid uris and dates is publishable`() {
        validator.validatePublishable(
            "910244132",
            titled.copy(
                status = "http://publications.europa.eu/resource/authority/product-status/PRODUCTION",
                homepage = "https://example.com/model",
                subjects = listOf("https://example.com/concepts/1"),
                relations = listOf(ResourceRelation(type = "http://purl.org/dc/terms/relation", source = "https://example.com/m/2")),
                hasFormat = listOf(ModelDocument(seeAlso = "https://example.com/model.pdf")),
                contactPoints = listOf(ContactPoint(email = "post@example.com", telephone = "+47 22 00 00 00")),
                issued = "2024",
                modified = "2024-05-01",
            ),
        )
    }

    @Test
    fun `a model needs a title with text in some language`() {
        assertEquals(listOf("/content/title is required"), validator.problems(InformationModelValues()))
        assertEquals(listOf("/content/title is required"), validator.problems(InformationModelValues(title = LocalizedStrings(nb = " "))))
    }

    @Test
    fun `every value the writer would drop is named by its patch path`() {
        val problems = validator.problems(
            titled.copy(
                status = "PRODUCTION",
                homepage = "example.com",
                creator = "not a uri",
                subjects = listOf("https://example.com/ok", "subject"),
                relations = listOf(ResourceRelation(type = "http://purl.org/dc/terms/relation")),
                hasFormat = listOf(ModelDocument(language = "nb", format = "pdf", seeAlso = "https://example.com/ok")),
                contactPoints = listOf(ContactPoint(url = "www.example.com", telephone = "none")),
                issued = "01.05.2024",
                modified = "2024-13",
            ),
        )

        assertEquals(
            listOf(
                "/content/status is not a valid absolute URI: PRODUCTION",
                "/content/homepage is not a valid absolute URI: example.com",
                "/content/creator is not a valid absolute URI: not a uri",
                "/content/subjects/1 is not a valid absolute URI: subject",
                "/content/relations/0/source is required",
                "/content/hasFormat/0/language is not a valid absolute URI: nb",
                "/content/hasFormat/0/format is not a valid absolute URI: pdf",
                "/content/contactPoints/0/url is not a valid absolute URI: www.example.com",
                "/content/contactPoints/0/telephone has no digits",
                "/content/issued is not a year, year-month or date: 01.05.2024",
                "/content/modified is not a year, year-month or date: 2024-13",
            ),
            problems,
        )
    }

    @Test
    fun `an email that does not make a mailto iri is named by its patch path`() {
        val problems = validator.problems(
            titled.copy(
                contactPoints = listOf(
                    ContactPoint(email = "post @example.com"),
                    ContactPoint(email = "post"),
                    ContactPoint(email = "mailto:post@example.com"),
                ),
            ),
        )

        assertEquals(
            listOf(
                "/content/contactPoints/0/email is not an email address: post @example.com",
                "/content/contactPoints/1/email is not an email address: post",
            ),
            problems,
        )
    }

    @Test
    fun `a telephone needs an ascii digit, as only those are written`() {
        val problems = validator.problems(titled.copy(contactPoints = listOf(ContactPoint(telephone = "\u0662\u0662\u0663\u0663"))))

        assertEquals(listOf("/content/contactPoints/0/telephone has no digits"), problems)
    }

    @Test
    fun `a uri that rdf xml rejects is named by its patch path`() {
        val problems = validator.problems(titled.copy(homepage = "HTTP://example.com/model", creator = "http://user@example.com/"))

        assertEquals(
            listOf(
                "/content/homepage is not a valid absolute URI: HTTP://example.com/model",
                "/content/creator is not a valid absolute URI: http://user@example.com/",
            ),
            problems,
        )
    }

    @Test
    fun `a uri the parsers only warn about is publishable`() {
        validator.validatePublishable("910244132", titled.copy(homepage = "http://example.com:80/model/%7e"))
    }

    @Test
    fun `content that is valid turtle but cannot be written as rdf xml is rejected`() {
        val message = failure(
            titled.copy(relations = listOf(ResourceRelation(type = "http://example.org/123", source = "https://example.com/m/2"))),
        )

        assertContains(message, "the content does not give valid RDF/XML")
    }

    @Test
    fun `all problems are reported together`() {
        val message = failure(InformationModelValues(homepage = "example.com"))

        assertContains(message, "/content/title is required; /content/homepage is not a valid absolute URI: example.com")
    }
}
