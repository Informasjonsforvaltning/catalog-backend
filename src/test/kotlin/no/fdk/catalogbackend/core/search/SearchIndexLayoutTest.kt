package no.fdk.catalogbackend.core.search

import no.fdk.catalogbackend.core.search.SearchMappings.keyword
import no.fdk.catalogbackend.core.search.SearchMappings.localizedText
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

@Tag("unit")
class SearchIndexLayoutTest {
    private val content = mapOf("title" to localizedText(), "status" to keyword())

    private fun hash(contentMapping: Map<String, Any>) =
        SearchIndexLayout.hash(SearchIndexLayout.settings, SearchIndexLayout.mappings(contentMapping))

    @Test
    fun `the hash is stable and independent of map key order`() {
        val reordered = linkedMapOf<String, Any>("status" to keyword(), "title" to localizedText())

        assertEquals(hash(content), hash(content))
        assertEquals(hash(content), hash(reordered))
        assertEquals(12, hash(content).length)
    }

    @Test
    fun `the hash changes with the content mapping`() {
        assertNotEquals(hash(content), hash(content + ("issued" to SearchMappings.date())))
        assertNotEquals(hash(content), hash(mapOf("title" to localizedText(), "status" to SearchMappings.bool())))
    }

    @Test
    fun `the hash changes with the settings`() {
        val mappings = SearchIndexLayout.mappings(content)

        assertNotEquals(
            SearchIndexLayout.hash(SearchIndexLayout.settings, mappings),
            SearchIndexLayout.hash(SearchIndexLayout.settings + ("number_of_shards" to 2), mappings),
        )
    }

    @Test
    fun `physical names carry the alias and the hash`() {
        val alias = SearchIndexLayout.alias("catalog-backend", "information-models")
        val name = SearchIndexLayout.physicalName(alias, "0123456789ab", 1700000000000)

        assertEquals("catalog-backend-information-models", alias)
        assertEquals("catalog-backend-information-models-0123456789ab-1700000000000", name)
        assertEquals("catalog-backend-information-models-*", SearchIndexLayout.physicalPattern(alias))
        assertTrue(SearchIndexLayout.isOfHash(name, alias, "0123456789ab"))
        assertFalse(SearchIndexLayout.isOfHash(name, alias, "ba9876543210"))
        assertEquals("$name-write", SearchIndexLayout.writeAlias(name))
    }

    @Test
    fun `an index of an alias that only starts with another is not the other's`() {
        val physical = SearchIndexLayout.physicalName("catalog-backend-concepts", "0123456789ab", 1700000000000)
        val longer = SearchIndexLayout.physicalName("catalog-backend-concepts-collections", "0123456789ab", 1700000000000)

        assertTrue(SearchIndexLayout.isPhysicalOf(physical, "catalog-backend-concepts"))
        assertFalse(SearchIndexLayout.isPhysicalOf(longer, "catalog-backend-concepts"))
        assertFalse(SearchIndexLayout.isPhysicalOf(SearchIndexLayout.writeAlias(physical), "catalog-backend-concepts"))
        assertFalse(SearchIndexLayout.isPhysicalOf("catalog-backend-concepts", "catalog-backend-concepts"))
    }

    @Test
    fun `the type's mapping sits under content, next to core's fields`() {
        @Suppress("UNCHECKED_CAST")
        val properties = SearchIndexLayout.mappings(content)["properties"] as Map<String, Any>

        assertEquals(mapOf("properties" to content), properties["content"])
        assertEquals(mapOf("type" to "boolean"), properties["published"])
        assertEquals("strict", SearchIndexLayout.mappings(content)["dynamic"])
    }
}
