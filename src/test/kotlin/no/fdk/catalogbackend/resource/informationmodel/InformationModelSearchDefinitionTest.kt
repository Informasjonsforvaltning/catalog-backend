package no.fdk.catalogbackend.resource.informationmodel

import no.fdk.catalogbackend.core.model.ContactPoint
import no.fdk.catalogbackend.core.model.LocalizedStrings
import no.fdk.catalogbackend.core.search.SearchMappings
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import tools.jackson.module.kotlin.jacksonObjectMapper
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

@Tag("unit")
class InformationModelSearchDefinitionTest {
    private val mapper = InformationModelMapper(jacksonObjectMapper())
    private val definition = InformationModelSearchDefinition(mapper)

    private val status = "http://publications.europa.eu/resource/authority/product-status/DEVELOPMENT"
    private val subject = "https://www.wikidata.org/entity/Q183560"

    @Test
    fun `the definition is valid`() {
        assertTrue(SearchMappings.problems(definition).isEmpty())
    }

    @Test
    fun `content holds only the searchable and filterable fields`() {
        val payload = mapper.toPayload(
            InformationModelValues(
                title = LocalizedStrings(nb = "Modell", en = "Model"),
                description = LocalizedStrings(nb = "Om modellen", nn = ""),
                contactPoints = listOf(ContactPoint(email = "contact@example.com")),
                status = status,
                homepage = "https://example.com",
                subjects = listOf(subject),
            ),
        )

        assertEquals(
            mapOf(
                "title" to mapOf("nb" to "Modell", "en" to "Model"),
                "description" to mapOf("nb" to "Om modellen"),
                "status" to status,
            ),
            definition.content(payload),
        )
    }

    @Test
    fun `empty content indexes nothing`() {
        assertEquals(emptyMap(), definition.content(null))
        assertEquals(emptyMap(), definition.content(mapper.toPayload(InformationModelValues(title = LocalizedStrings(nb = " ")))))
    }

    @Test
    fun `the label is the title`() {
        val title = LocalizedStrings(nb = "Modell", en = "Model")

        assertEquals(title, definition.label(mapper.toPayload(InformationModelValues(title = title))))
        assertNull(definition.label(null))
    }
}
