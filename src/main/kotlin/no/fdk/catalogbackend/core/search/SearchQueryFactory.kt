package no.fdk.catalogbackend.core.search

import co.elastic.clients.elasticsearch._types.FieldValue
import co.elastic.clients.elasticsearch._types.SortOptions
import co.elastic.clients.elasticsearch._types.SortOrder
import co.elastic.clients.elasticsearch._types.query_dsl.Operator
import co.elastic.clients.elasticsearch._types.query_dsl.Query
import co.elastic.clients.elasticsearch._types.query_dsl.TextQueryType
import co.elastic.clients.elasticsearch.core.SearchRequest
import no.fdk.catalogbackend.core.model.SearchSortField
import no.fdk.catalogbackend.core.model.SortDirection
import no.fdk.catalogbackend.core.spi.ResourceSearchDefinition
import no.fdk.catalogbackend.core.spi.SearchTextField
import no.fdk.catalogbackend.exception.BadRequestException
import org.springframework.stereotype.Component
import no.fdk.catalogbackend.core.model.SearchRequest as ResourceSearch

@Component
class SearchQueryFactory {
    fun searchRequest(index: String, catalogId: String, search: ResourceSearch, definition: ResourceSearchDefinition): SearchRequest {
        validatePaging(search.page, search.size)
        val filters = listOf(term("catalogId", FieldValue.of(catalogId))) + filters(search.filters, definition)
        val query = search.query?.trim()?.takeIf { it.isNotEmpty() }

        return SearchRequest.of { request ->
            request.index(index)
                .source { it.fetch(false) }
                .trackTotalHits { it.enabled(true) }
                .from(search.page * search.size)
                .size(search.size)
                .query { root ->
                    root.bool { bool ->
                        bool.filter(filters)
                        if (query != null) bool.must(textQuery(query, definition.textFields))
                        bool
                    }
                }
                .sort(
                    sort(
                        search.sort?.field ?: if (query !=
                            null
                        ) {
                            SearchSortField.RELEVANCE
                        } else {
                            SearchSortField.LAST_MODIFIED
                        },
                        search.sort?.direction,
                    ),
                )
        }
    }

    fun suggestRequest(index: String, catalogId: String, query: String, published: Boolean?): SearchRequest = SearchRequest.of { request ->
        request.index(index)
            .size(SUGGESTIONS)
            .source { source -> source.filter { it.includes("id", "published", "label") } }
            .query { root ->
                root.bool { bool ->
                    bool.filter(
                        listOfNotNull(
                            term("catalogId", FieldValue.of(catalogId)),
                            published?.let {
                                term("published", FieldValue.of(it))
                            },
                        ),
                    )
                    bool.must { must ->
                        must.multiMatch { it.query(query).type(TextQueryType.BoolPrefix).operator(Operator.And).fields(SUGGEST_FIELDS) }
                    }
                }
            }
            .sort(listOf(SortOptions.of { sort -> sort.score { it.order(SortOrder.Desc) } }, fieldSort("id", SortDirection.ASC)))
    }

    private fun validatePaging(page: Int, size: Int) {
        when {
            page < 0 -> throw BadRequestException("page must be 0 or more")
            size !in 1..MAX_SIZE -> throw BadRequestException("size must be between 1 and $MAX_SIZE")
            page.toLong() * size + size > MAX_WINDOW -> throw BadRequestException("Only the first $MAX_WINDOW hits can be paged through")
        }
    }

    private fun filters(requested: Map<String, Any?>, definition: ResourceSearchDefinition): List<Query> = requested.map { (name, value) ->
        val path = SearchMappings.CORE_FILTERS[name]
            ?: definition.filters[name]?.let { "content.$it" }
            ?: throw BadRequestException(
                "Unknown filter $name, known: ${(SearchMappings.CORE_FILTERS.keys + definition.filters.keys).sorted().joinToString()}",
            )
        if (filterType(name, definition) == "boolean") {
            term(path, FieldValue.of(value as? Boolean ?: throw BadRequestException("Filter $name takes true or false")))
        } else {
            keywordFilter(name, path, value)
        }
    }

    private fun filterType(name: String, definition: ResourceSearchDefinition): String? = when (name) {
        in SearchMappings.CORE_FILTERS -> "boolean"
        else -> SearchMappings.fieldType(definition, definition.filters.getValue(name))
    }

    private fun keywordFilter(name: String, path: String, value: Any?): Query = when (value) {
        is String -> term(path, FieldValue.of(value))

        is List<*> -> {
            val values = value.map { it as? String ?: throw BadRequestException("Filter $name takes strings") }
            if (values.isEmpty()) throw BadRequestException("Filter $name needs at least one value")
            Query.of { query -> query.terms { terms -> terms.field(path).terms { it.value(values.map(FieldValue::of)) } } }
        }

        else -> throw BadRequestException("Filter $name takes a string or a list of strings")
    }

    private fun textQuery(query: String, fields: List<SearchTextField>): Query = Query.of { root ->
        root.bool { bool ->
            bool.should { should ->
                should.multiMatch {
                    it.query(query).type(TextQueryType.Phrase).fields(paths(fields) { field -> field.phraseBoost })
                }
            }
            bool.should { should ->
                should.multiMatch {
                    it.query(query).type(TextQueryType.BoolPrefix).operator(Operator.And).fields(
                        paths(fields) { field ->
                            field.prefixBoost
                        },
                    )
                }
            }
            bool.minimumShouldMatch("1")
        }
    }

    private fun paths(fields: List<SearchTextField>, boost: (SearchTextField) -> Float): List<String> = fields.flatMap { field ->
        SearchMappings.LANGUAGE_ANALYZERS.keys.map { language -> "content.${field.path}.$language^${boost(field)}" }
    }

    private fun sort(field: SearchSortField, direction: SortDirection?): List<SortOptions> {
        val primary = when (field) {
            SearchSortField.RELEVANCE -> SortOptions.of { sort -> sort.score { it.order(SortOrder.Desc) } }
            SearchSortField.TITLE -> fieldSort("sortLabel", direction ?: SortDirection.ASC)
            SearchSortField.LAST_MODIFIED -> fieldSort("lastModified", direction ?: SortDirection.DESC)
            SearchSortField.CREATED -> fieldSort("created", direction ?: SortDirection.DESC)
        }
        return listOf(primary, fieldSort("id", SortDirection.ASC))
    }

    private fun fieldSort(field: String, direction: SortDirection): SortOptions = SortOptions.of { sort ->
        sort.field { it.field(field).order(if (direction == SortDirection.ASC) SortOrder.Asc else SortOrder.Desc).missing("_last") }
    }

    private fun term(field: String, value: FieldValue): Query = Query.of { query -> query.term { it.field(field).value(value) } }

    companion object {
        const val MAX_SIZE = 100
        const val MAX_WINDOW = 10_000
        const val SUGGESTIONS = 10

        private val SUGGEST_FIELDS = SearchMappings.LANGUAGE_ANALYZERS.keys.flatMap { language ->
            listOf("label.$language", "label.$language._2gram", "label.$language._3gram")
        }
    }
}
