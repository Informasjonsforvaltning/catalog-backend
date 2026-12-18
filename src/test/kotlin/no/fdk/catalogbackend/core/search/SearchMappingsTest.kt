package no.fdk.catalogbackend.core.search

import no.fdk.catalogbackend.core.model.LocalizedStrings
import no.fdk.catalogbackend.core.model.ResourceType
import no.fdk.catalogbackend.core.search.SearchMappings.bool
import no.fdk.catalogbackend.core.search.SearchMappings.date
import no.fdk.catalogbackend.core.search.SearchMappings.keyword
import no.fdk.catalogbackend.core.search.SearchMappings.localized
import no.fdk.catalogbackend.core.search.SearchMappings.localizedText
import no.fdk.catalogbackend.core.spi.ResourceSearchDefinition
import no.fdk.catalogbackend.core.spi.SearchTextField
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

@Tag("unit")
class SearchMappingsTest {
    private fun definition(
        textFields: List<SearchTextField> = emptyList(),
        filters: Map<String, String> = emptyMap(),
        contentMapping: Map<String, Any> = mapOf(
            "title" to localizedText(),
            "status" to keyword(),
            "open" to bool(),
            "issued" to date(),
            "contactPoint" to mapOf("properties" to mapOf("name" to localizedText(), "email" to keyword())),
        ),
    ) = object : ResourceSearchDefinition {
        override val resourceType = ResourceType("TEST")
        override val contentMapping = contentMapping
        override val textFields = textFields
        override val filters = filters

        override fun content(payload: Map<String, Any?>?) = emptyMap<String, Any?>()

        override fun label(payload: Map<String, Any?>?): LocalizedStrings? = null
    }

    @Test
    fun `localized text analyzes every language with its own analyzer`() {
        assertEquals(
            mapOf(
                "properties" to mapOf(
                    "nb" to mapOf("type" to "text", "analyzer" to "norwegian"),
                    "nn" to mapOf("type" to "text", "analyzer" to "norwegian"),
                    "no" to mapOf("type" to "text", "analyzer" to "norwegian"),
                    "en" to mapOf("type" to "text", "analyzer" to "english"),
                ),
            ),
            localizedText(),
        )
    }

    @Test
    fun `localized drops blank languages and is null when nothing is left`() {
        assertEquals(mapOf("nb" to "Modell", "en" to "Model"), localized(LocalizedStrings(nb = "Modell", nn = " ", en = "Model")))
        assertNull(localized(LocalizedStrings(nb = "", nn = null)))
        assertNull(localized(null))
    }

    @Test
    fun `a definition naming mapped paths of the right kind has no problems`() {
        val definition = definition(
            textFields = listOf(SearchTextField("title"), SearchTextField("contactPoint.name")),
            filters = mapOf("status" to "status", "open" to "open", "email" to "contactPoint.email"),
        )

        assertTrue(SearchMappings.problems(definition).isEmpty())
    }

    @Test
    fun `text fields must be mapped localized text`() {
        val definition =
            definition(textFields = listOf(SearchTextField("missing"), SearchTextField("status"), SearchTextField("contactPoint")))

        assertEquals(
            listOf(
                "text field missing is not mapped",
                "text field status is not a localizedText() mapping",
                "text field contactPoint is not a localizedText() mapping",
            ),
            SearchMappings.problems(definition),
        )
    }

    @Test
    fun `filters must name mapped keyword or boolean paths and not a core filter`() {
        val definition = definition(
            filters = mapOf("published" to "open", "gone" to "contactPoint.phone", "issued" to "issued", "title" to "title"),
        )

        assertEquals(
            listOf(
                "filter published is core's own and available on every type",
                "filter gone names contactPoint.phone, which is not mapped",
                "filter issued names issued, which is date and not keyword or boolean",
                "filter title names title, which is not mapped",
            ),
            SearchMappings.problems(definition),
        )
    }
}
