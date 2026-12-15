package no.fdk.catalogbackend.resource.informationmodel

import no.fdk.catalogbackend.core.model.LocalizedStrings
import no.fdk.catalogbackend.core.search.SearchMappings.keyword
import no.fdk.catalogbackend.core.search.SearchMappings.localized
import no.fdk.catalogbackend.core.search.SearchMappings.localizedText
import no.fdk.catalogbackend.core.spi.ResourceSearchDefinition
import no.fdk.catalogbackend.core.spi.SearchTextField
import org.springframework.stereotype.Component

@Component
class InformationModelSearchDefinition(private val mapper: InformationModelMapper) : ResourceSearchDefinition {
    override val resourceType = INFORMATION_MODEL

    override val contentMapping: Map<String, Any> = mapOf(
        "title" to localizedText(),
        "description" to localizedText(),
        "status" to keyword(),
    )

    override fun content(payload: Map<String, Any?>?): Map<String, Any?> {
        val values = mapper.toValues(payload)
        return mapOf(
            "title" to localized(values.title),
            "description" to localized(values.description),
            "status" to values.status,
        ).filterValues { it != null }
    }

    override fun label(payload: Map<String, Any?>?): LocalizedStrings? = mapper.toValues(payload).title

    override val textFields = listOf(
        SearchTextField("title", phraseBoost = 30f, prefixBoost = 15f),
        SearchTextField("description"),
    )

    override val filters = mapOf("status" to "status")
}
