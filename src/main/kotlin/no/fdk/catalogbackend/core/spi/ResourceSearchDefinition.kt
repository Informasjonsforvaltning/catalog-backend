package no.fdk.catalogbackend.core.spi

import no.fdk.catalogbackend.core.model.LocalizedStrings
import no.fdk.catalogbackend.core.model.ResourceType

/** What a resource type puts in its search index, and how clients may query it. */
interface ResourceSearchDefinition {
    val resourceType: ResourceType

    /** Elasticsearch `properties` of `content`, built with the `SearchMappings` helpers. */
    val contentMapping: Map<String, Any>

    /** The searchable and filterable part of the content, shaped as [contentMapping]. */
    fun content(payload: Map<String, Any?>?): Map<String, Any?>

    /** The display label, used for suggestions and title sort. */
    fun label(payload: Map<String, Any?>?): LocalizedStrings?

    /** Searchable free-text fields, each must be a `localizedText()` mapping. */
    val textFields: List<SearchTextField>

    /** Filters the client may use, the named path must be of type `keyword()` or `bool()`. */
    val filters: Map<String, String> get() = emptyMap()
}

data class SearchTextField(val path: String, val phraseBoost: Float = 1f, val prefixBoost: Float = 1f)
