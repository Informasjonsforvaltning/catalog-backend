package no.fdk.catalogbackend.core.search

import co.elastic.clients.json.JsonpUtils
import co.elastic.clients.json.jackson.Jackson3JsonpMapper
import no.fdk.catalogbackend.core.model.SearchRequest
import no.fdk.catalogbackend.core.model.SearchSort
import no.fdk.catalogbackend.core.model.SearchSortField
import no.fdk.catalogbackend.core.model.SortDirection
import no.fdk.catalogbackend.core.spi.ResourceSearchDefinition
import no.fdk.catalogbackend.exception.BadRequestException
import no.fdk.catalogbackend.testsupport.fake.FakeResourceSearchDefinition
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import tools.jackson.module.kotlin.jacksonObjectMapper
import tools.jackson.module.kotlin.readValue
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull

@Tag("unit")
@Suppress("UNCHECKED_CAST")
class SearchQueryFactoryTest {
    private val factory = SearchQueryFactory()
    private val definition = FakeResourceSearchDefinition()

    private fun json(search: SearchRequest): Map<String, Any?> {
        val request = factory.searchRequest("alias", "910244132", search, definition)
        return jacksonObjectMapper().readValue(JsonpUtils.toJsonString(request, Jackson3JsonpMapper()))
    }

    private fun bool(json: Map<String, Any?>) = (json["query"] as Map<String, Any?>)["bool"] as Map<String, Any?>

    private fun sort(json: Map<String, Any?>) = json["sort"] as List<Map<String, Any?>>

    private val catalogFilter = mapOf("term" to mapOf("catalogId" to mapOf("value" to "910244132")))

    @Test
    fun `without a query, the catalog's resources are listed by last change, newest first`() {
        val json = json(SearchRequest())

        assertEquals(listOf(catalogFilter), bool(json)["filter"])
        assertNull(bool(json)["must"])
        assertEquals(
            listOf(
                mapOf("lastModified" to mapOf("missing" to "_last", "order" to "desc")),
                mapOf("id" to mapOf("missing" to "_last", "order" to "asc")),
            ),
            sort(json),
        )
        assertEquals(false, json["_source"])
        assertEquals(true, json["track_total_hits"])
        assertEquals(0, json["from"])
        assertEquals(20, json["size"])
    }

    @Test
    fun `a query matches the phrase or the start of every word, in every language, ranked by relevance`() {
        val json = json(SearchRequest(query = "  Person  "))

        val text = ((bool(json)["must"] as List<Map<String, Any?>>).single()["bool"]) as Map<String, Any?>
        val (phrase, prefix) = (text["should"] as List<Map<String, Map<String, Any?>>>).map { it.getValue("multi_match") }
        assertEquals("1", text["minimum_should_match"])
        assertEquals("phrase", phrase["type"])
        assertEquals("Person", phrase["query"])
        assertEquals(
            listOf(
                "content.title.nb^30.0",
                "content.title.nn^30.0",
                "content.title.no^30.0",
                "content.title.en^30.0",
                "content.description.nb^1.0",
                "content.description.nn^1.0",
                "content.description.no^1.0",
                "content.description.en^1.0",
            ),
            phrase["fields"],
        )
        assertEquals("bool_prefix", prefix["type"])
        assertEquals("and", prefix["operator"])
        assertEquals("content.title.nb^15.0", (prefix["fields"] as List<String>).first())
        assertEquals(mapOf("_score" to mapOf("order" to "desc")), sort(json).first())
    }

    @Test
    fun `published and the type's own filters narrow the hits`() {
        val json = json(SearchRequest(filters = mapOf("published" to false, "title" to listOf("A", "B"))))

        assertEquals(
            listOf(
                catalogFilter,
                mapOf("term" to mapOf("published" to mapOf("value" to false))),
                mapOf("terms" to mapOf("content.exactTitle" to listOf("A", "B"))),
            ),
            bool(json)["filter"],
        )
        assertEquals(
            mapOf("term" to mapOf("content.exactTitle" to mapOf("value" to "A"))),
            (bool(json(SearchRequest(filters = mapOf("title" to "A"))))["filter"] as List<*>)[1],
        )
    }

    @Test
    fun `each sort field orders as asked, title ascending and dates descending by default`() {
        fun primary(field: SearchSortField, direction: SortDirection? = null) =
            sort(json(SearchRequest(sort = SearchSort(field, direction)))).first()

        assertEquals(mapOf("sortLabel" to mapOf("missing" to "_last", "order" to "asc")), primary(SearchSortField.TITLE))
        assertEquals(
            mapOf("sortLabel" to mapOf("missing" to "_last", "order" to "desc")),
            primary(SearchSortField.TITLE, SortDirection.DESC),
        )
        assertEquals(mapOf("created" to mapOf("missing" to "_last", "order" to "desc")), primary(SearchSortField.CREATED))
        assertEquals(
            mapOf("lastModified" to mapOf("missing" to "_last", "order" to "asc")),
            primary(SearchSortField.LAST_MODIFIED, SortDirection.ASC),
        )
        assertEquals(mapOf("_score" to mapOf("order" to "desc")), primary(SearchSortField.RELEVANCE, SortDirection.ASC))
    }

    @Test
    fun `a page starts after the pages before it`() {
        val json = json(SearchRequest(page = 3, size = 25))

        assertEquals(75, json["from"])
        assertEquals(25, json["size"])
    }

    @Test
    fun `unknown filters and badly typed filter values are rejected`() {
        val unknown = assertFailsWith<BadRequestException> { json(SearchRequest(filters = mapOf("status" to "x"))) }
        assertEquals("Unknown filter status, known: published, title", unknown.message)
        assertFailsWith<BadRequestException> { json(SearchRequest(filters = mapOf("published" to "yes"))) }
        assertFailsWith<BadRequestException> { json(SearchRequest(filters = mapOf("title" to emptyList<String>()))) }
        assertFailsWith<BadRequestException> { json(SearchRequest(filters = mapOf("title" to listOf(1)))) }
        assertFailsWith<BadRequestException> { json(SearchRequest(filters = mapOf("title" to mapOf("nb" to "A")))) }
        val booleanOnKeyword = assertFailsWith<BadRequestException> { json(SearchRequest(filters = mapOf("title" to true))) }
        assertEquals("Filter title takes a string or a list of strings", booleanOnKeyword.message)
    }

    @Test
    fun `a boolean field of the type filters on true or false only`() {
        val definition = object : ResourceSearchDefinition by definition {
            override val contentMapping = definition.contentMapping + ("open" to SearchMappings.bool())
            override val filters = mapOf("open" to "open")
        }
        fun json(filters: Map<String, Any?>) = jacksonObjectMapper().readValue<Map<String, Any?>>(
            JsonpUtils.toJsonString(
                factory.searchRequest("alias", "910244132", SearchRequest(filters = filters), definition),
                Jackson3JsonpMapper(),
            ),
        )

        assertEquals(
            listOf(catalogFilter, mapOf("term" to mapOf("content.open" to mapOf("value" to true)))),
            bool(json(mapOf("open" to true)))["filter"],
        )
        val stringOnBoolean = assertFailsWith<BadRequestException> { json(mapOf("open" to "true")) }
        assertEquals("Filter open takes true or false", stringOnBoolean.message)
    }

    @Test
    fun `paging is bounded`() {
        assertFailsWith<BadRequestException> { json(SearchRequest(page = -1)) }
        assertFailsWith<BadRequestException> { json(SearchRequest(size = 0)) }
        assertFailsWith<BadRequestException> { json(SearchRequest(size = 101)) }
        assertFailsWith<BadRequestException> { json(SearchRequest(page = 100, size = 100)) }
        json(SearchRequest(page = 99, size = 100))
    }

    @Test
    fun `suggestions match the start of the label in every language, within the catalog`() {
        val request = factory.suggestRequest("alias", "910244132", "Pers", published = true)
        val json: Map<String, Any?> = jacksonObjectMapper().readValue(JsonpUtils.toJsonString(request, Jackson3JsonpMapper()))

        assertEquals(
            listOf(catalogFilter, mapOf("term" to mapOf("published" to mapOf("value" to true)))),
            bool(json)["filter"],
        )
        val match = (bool(json)["must"] as List<Map<String, Map<String, Any?>>>).single().getValue("multi_match")
        assertEquals("bool_prefix", match["type"])
        assertEquals("Pers", match["query"])
        assertEquals(listOf("label.nb", "label.nb._2gram", "label.nb._3gram"), (match["fields"] as List<String>).take(3))
        assertEquals(12, (match["fields"] as List<String>).size)
        assertEquals(mapOf("includes" to listOf("id", "published", "label")), json["_source"])
        assertEquals(10, json["size"])
    }
}
