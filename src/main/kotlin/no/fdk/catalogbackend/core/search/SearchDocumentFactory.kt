package no.fdk.catalogbackend.core.search

import no.fdk.catalogbackend.core.model.LocalizedStrings
import no.fdk.catalogbackend.core.model.ResourceType
import no.fdk.catalogbackend.core.persistence.CatalogResourceEntity
import no.fdk.catalogbackend.core.persistence.ResourceVersionEntity
import no.fdk.catalogbackend.core.spi.ResourceRegistry
import org.springframework.stereotype.Component
import java.time.Instant
import java.time.temporal.ChronoUnit

/** Builds the search document of a resource and its current version, shaped as [SearchIndexLayout.mappings]. */
@Component
class SearchDocumentFactory(private val registry: ResourceRegistry) {
    fun document(resourceType: ResourceType, resource: CatalogResourceEntity, version: ResourceVersionEntity): Map<String, Any?> {
        val definition = registry.searchDefinition(resourceType)
        val label = definition.label(version.data)
        return mapOf(
            "id" to resource.id,
            "catalogId" to resource.catalogId,
            "published" to resource.published,
            "publishedDate" to resource.publishedDate?.toString(),
            "created" to resource.created.toString(),
            "lastModified" to resource.lastModified?.toString(),
            "latestPublishedVersionId" to resource.latestPublishedVersionId,
            "version" to mapOf(
                "id" to version.id,
                "number" to version.version.toString(),
                "published" to version.published,
                "archived" to version.archived,
            ),
            "label" to SearchMappings.localized(label),
            "sortLabel" to sortLabel(label),
            "content" to definition.content(version.data),
        ).filterValues { it != null }
    }

    fun documentVersion(resource: CatalogResourceEntity): Long =
        ChronoUnit.MICROS.between(Instant.EPOCH, resource.lastModified ?: resource.created)

    private fun sortLabel(label: LocalizedStrings?): String? =
        label?.let { listOf(it.nb, it.nn, it.no, it.en) }?.firstOrNull { !it.isNullOrBlank() }
}
