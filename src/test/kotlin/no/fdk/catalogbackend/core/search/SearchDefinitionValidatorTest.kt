package no.fdk.catalogbackend.core.search

import no.fdk.catalogbackend.core.model.ResourceType
import no.fdk.catalogbackend.core.search.SearchMappings.keyword
import no.fdk.catalogbackend.core.search.SearchMappings.localizedText
import no.fdk.catalogbackend.core.spi.ResourceRegistry
import no.fdk.catalogbackend.core.spi.ResourceSearchDefinition
import no.fdk.catalogbackend.core.spi.SearchTextField
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.mockito.kotlin.doReturn
import org.mockito.kotlin.mock
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

@Tag("unit")
class SearchDefinitionValidatorTest {
    private val typeA = ResourceType("A")

    private fun registry(textFields: List<SearchTextField>): ResourceRegistry {
        val definition = mock<ResourceSearchDefinition> {
            on { resourceType } doReturn typeA
            on { contentMapping } doReturn mapOf("title" to localizedText(), "status" to keyword())
            on { this.textFields } doReturn textFields
            on { filters } doReturn mapOf("status" to "status")
        }
        return mock {
            on { resourceTypes } doReturn listOf(typeA)
            on { searchDefinition(typeA) } doReturn definition
        }
    }

    @Test
    fun `a valid search definition passes`() {
        SearchDefinitionValidator(registry(listOf(SearchTextField("title"))))
    }

    @Test
    fun `an invalid search definition fails startup and names its problems`() {
        val exception = assertFailsWith<IllegalArgumentException> {
            SearchDefinitionValidator(registry(listOf(SearchTextField("status"))))
        }

        assertEquals("Invalid search definition: A: text field status is not a localizedText() mapping", exception.message)
    }
}
