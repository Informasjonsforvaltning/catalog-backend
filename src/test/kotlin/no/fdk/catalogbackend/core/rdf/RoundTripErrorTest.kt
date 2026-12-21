package no.fdk.catalogbackend.core.rdf

import org.apache.jena.rdf.model.ModelFactory
import org.apache.jena.riot.Lang
import org.apache.jena.vocabulary.DCTerms
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

@Tag("unit")
class RoundTripErrorTest {
    private fun modelLinking(iri: String) = ModelFactory.createDefaultModel().apply {
        createResource("https://example.com/a").addProperty(DCTerms.source, createResource(iri))
    }

    @Test
    fun `a model of valid iris and literals reads back`() {
        val model = ModelFactory.createDefaultModel()
        model.createResource("https://example.com/a").addProperty(DCTerms.title, "Tittel", "nb")

        assertNull(model.roundTripError(Lang.TURTLE))
        assertNull(model.roundTripError(Lang.RDFXML))
    }

    @Test
    fun `an iri with a space reads back from turtle, which only warns, but not from rdf xml`() {
        assertNull(modelLinking("mailto:post @example.com").roundTripError(Lang.TURTLE))
        assertNotNull(modelLinking("mailto:post @example.com").roundTripError(Lang.RDFXML))
    }

    @ParameterizedTest
    @ValueSource(strings = ["http://example.com:80/x", "http://example.com/%7e", "http://example.com:/x"])
    fun `an iri the parsers only warn about reads back`(iri: String) {
        assertNull(modelLinking(iri).roundTripError(Lang.TURTLE))
        assertNull(modelLinking(iri).roundTripError(Lang.RDFXML))
        assertTrue(iri.isRdfIri())
    }

    @ParameterizedTest
    @ValueSource(strings = ["HTTP://example.com/x", "http://user@example.com/"])
    fun `an iri rdf xml rejects is not an rdf iri`(iri: String) {
        assertNull(modelLinking(iri).roundTripError(Lang.TURTLE))
        assertNotNull(modelLinking(iri).roundTripError(Lang.RDFXML))
        assertFalse(iri.isRdfIri())
    }

    @Test
    fun `a predicate without a local name is valid turtle but cannot be written as rdf xml`() {
        val model = ModelFactory.createDefaultModel()
        model.createResource("https://example.com/a").addProperty(model.createProperty("http://example.org/123"), "x")

        assertNull(model.roundTripError(Lang.TURTLE))
        assertNotNull(model.roundTripError(Lang.RDFXML))
    }

    @Test
    fun `opaque iris are rdf iris and iris with a space are not`() {
        assertTrue("mailto:post@example.com".isRdfIri())
        assertFalse("mailto:post @example.com".isRdfIri())
    }
}
