package no.fdk.catalogbackend.core.search

import tools.jackson.module.kotlin.jacksonObjectMapper
import java.security.MessageDigest
import java.util.SortedMap

/** Names and shape of a search index. Clients of the index only ever use the alias, never the physical index. */
object SearchIndexLayout {
    const val SORT_LABEL_NORMALIZER = "lowercase_normalizer"

    const val LAYOUT_VERSION = 2

    private const val HASH_LENGTH = 12

    fun alias(indexPrefix: String, pathSegment: String): String = "$indexPrefix-$pathSegment"

    fun physicalName(alias: String, hash: String, suffix: Long): String = "$alias-$hash-$suffix"

    fun physicalPattern(alias: String): String = "$alias-*"

    fun isOfHash(physicalName: String, alias: String, hash: String): Boolean = physicalName.startsWith("$alias-$hash-")

    fun isPhysicalOf(name: String, alias: String): Boolean = Regex("${Regex.escape(alias)}-[0-9a-f]{$HASH_LENGTH}-\\d+").matches(name)

    /**
     * Writes go through an alias with `require_alias`,
     * so a write racing an index deletion fails instead of auto-creating a stray index.
     */
    fun writeAlias(physicalName: String): String = "$physicalName-write"

    const val GC_DELETES = "10m"

    val settings: Map<String, Any> = mapOf(
        "number_of_shards" to 1,
        "gc_deletes" to GC_DELETES,
        "analysis" to mapOf(
            "normalizer" to mapOf(SORT_LABEL_NORMALIZER to mapOf("type" to "custom", "filter" to listOf("lowercase"))),
        ),
    )

    fun mappings(contentMapping: Map<String, Any>): Map<String, Any> = mapOf(
        "dynamic" to "strict",
        "properties" to mapOf(
            "id" to SearchMappings.keyword(),
            "catalogId" to SearchMappings.keyword(),
            "published" to SearchMappings.bool(),
            "publishedDate" to SearchMappings.date(),
            "created" to SearchMappings.date(),
            "lastModified" to SearchMappings.date(),
            "latestPublishedVersionId" to SearchMappings.keyword(),
            "version" to mapOf(
                "properties" to mapOf(
                    "id" to SearchMappings.keyword(),
                    "number" to SearchMappings.keyword(),
                    "published" to SearchMappings.bool(),
                    "archived" to SearchMappings.bool(),
                ),
            ),
            "label" to mapOf("properties" to SearchMappings.LANGUAGE_ANALYZERS.mapValues { mapOf("type" to "search_as_you_type") }),
            "sortLabel" to mapOf("type" to "keyword", "normalizer" to SORT_LABEL_NORMALIZER),
            "content" to mapOf("properties" to contentMapping),
        ),
    )

    fun hash(settings: Map<String, Any>, mappings: Map<String, Any>): String {
        val canonical = jacksonObjectMapper().writeValueAsString(
            sorted(
                mapOf(
                    "layout" to LAYOUT_VERSION,
                    "settings" to settings,
                    "mappings" to mappings,
                ),
            ),
        )
        return MessageDigest.getInstance("SHA-256").digest(canonical.toByteArray())
            .joinToString("") { "%02x".format(it) }
            .take(HASH_LENGTH)
    }

    private fun sorted(value: Any?): Any? = when (value) {
        is Map<*, *> -> value.entries.associate { it.key.toString() to sorted(it.value) }.toSortedMap() as SortedMap<String, Any?>
        is Collection<*> -> value.map(::sorted)
        else -> value
    }
}
