package no.fdk.catalogbackend.core.model

import io.swagger.v3.oas.annotations.media.Schema

@Schema(description = "A search within one catalog and resource type")
data class SearchRequest(
    @field:Schema(description = "Free text; matches whole phrases and the start of words in the type's text fields")
    val query: String? = null,
    @field:Schema(
        description = "Filters by name. `published` (true or false) exists for every type; other names are the type's own, " +
            "each taking a value or a list of values (any of them matches). Filters apply to the search index, which can lag a " +
            "change by a moment, so a hit may briefly no longer match them.",
        example = """{"published": true}""",
    )
    val filters: Map<String, Any?> = emptyMap(),
    @field:Schema(description = "Order of the hits; by relevance with a query, otherwise by last change, newest first")
    val sort: SearchSort? = null,
    @field:Schema(description = "Zero-based page number", defaultValue = "0")
    val page: Int = 0,
    @field:Schema(description = "Hits per page, at most 100", defaultValue = "20")
    val size: Int = 20,
)

data class SearchSort(
    val field: SearchSortField,
    @field:Schema(description = "Defaults to ASC for TITLE and DESC otherwise; ignored for RELEVANCE")
    val direction: SortDirection? = null,
)

enum class SearchSortField { RELEVANCE, TITLE, LAST_MODIFIED, CREATED }

enum class SortDirection { ASC, DESC }

open class SearchPage<T : Any>(
    @field:Schema(
        description = "The hits of this page, best first, each as `GET /{id}` returns it now; a resource deleted since it " +
            "was indexed is left out, so a page can hold fewer than `size` hits",
    )
    val hits: List<T>,
    @field:Schema(description = "Totals as counted by the search index, which can lag a change by a moment")
    val page: PageMeta,
) {
    constructor(other: SearchPage<T>) : this(other.hits, other.page)

    fun <R : Any> map(transform: (T) -> R): SearchPage<R> = SearchPage(hits.map(transform), page)
}

data class PageMeta(
    @field:Schema(description = "Zero-based page number")
    val number: Int,
    val size: Int,
    @field:Schema(description = "Hits across all pages")
    val totalElements: Long,
    val totalPages: Long,
)

@Schema(description = "A resource whose label starts with what was typed, as held by the search index, which can lag a change by a moment")
data class Suggestion(val id: String, val published: Boolean, val label: LocalizedStrings?)
