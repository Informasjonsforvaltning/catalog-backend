package no.fdk.catalogbackend.core.search

import no.fdk.catalogbackend.core.model.LocalizedStrings
import no.fdk.catalogbackend.core.spi.ResourceSearchDefinition

object SearchMappings {

    val LANGUAGE_ANALYZERS: Map<String, String> = mapOf(
        "nb" to "norwegian",
        "nn" to "norwegian",
        "no" to "norwegian",
        "en" to "english",
    )

    val CORE_FILTERS: Map<String, String> = mapOf("published" to "published")

    fun localizedText(): Map<String, Any> =
        mapOf("properties" to LANGUAGE_ANALYZERS.mapValues { (_, analyzer) -> mapOf("type" to "text", "analyzer" to analyzer) })

    fun keyword(): Map<String, Any> = mapOf("type" to "keyword")

    fun bool(): Map<String, Any> = mapOf("type" to "boolean")

    fun date(): Map<String, Any> = mapOf("type" to "date")

    fun localized(strings: LocalizedStrings?): Map<String, String>? = strings
        ?.let { mapOf("nb" to it.nb, "nn" to it.nn, "no" to it.no, "en" to it.en) }
        ?.filterValues { !it.isNullOrBlank() }
        ?.mapValues { it.value!! }
        ?.takeIf { it.isNotEmpty() }

    fun problems(definition: ResourceSearchDefinition): List<String> {
        val mapping = definition.contentMapping
        val textProblems = definition.textFields.mapNotNull { field ->
            val node = resolve(mapping, field.path)
            when {
                node == null -> "text field ${field.path} is not mapped"
                !isLocalizedText(node) -> "text field ${field.path} is not a localizedText() mapping"
                else -> null
            }
        }
        val filterProblems = definition.filters.mapNotNull { (name, path) ->
            val type = resolve(mapping, path)?.get("type")
            when {
                name.isBlank() -> "filter name must not be blank"
                name in CORE_FILTERS -> "filter $name is core's own and available on every type"
                type == null -> "filter $name names $path, which is not mapped"
                type !in FILTERABLE_TYPES -> "filter $name names $path, which is $type and not keyword or boolean"
                else -> null
            }
        }
        return textProblems + filterProblems
    }

    fun fieldType(definition: ResourceSearchDefinition, path: String): String? =
        resolve(definition.contentMapping, path)?.get("type") as String?

    private val FILTERABLE_TYPES = setOf("keyword", "boolean")

    @Suppress("UNCHECKED_CAST")
    private fun resolve(mapping: Map<String, Any>, path: String): Map<String, Any>? =
        path.split('.').fold<String, Map<String, Any>?>(mapOf("properties" to mapping)) { node, segment ->
            (node?.get("properties") as? Map<String, Any>)?.get(segment) as? Map<String, Any>
        }

    @Suppress("UNCHECKED_CAST")
    private fun isLocalizedText(node: Map<String, Any>): Boolean {
        val languages = node["properties"] as? Map<String, Map<String, Any>> ?: return false
        return LANGUAGE_ANALYZERS.keys.all { languages[it]?.get("type") == "text" }
    }
}
