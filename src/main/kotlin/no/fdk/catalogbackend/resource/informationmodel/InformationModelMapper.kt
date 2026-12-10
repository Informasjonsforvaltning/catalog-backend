package no.fdk.catalogbackend.resource.informationmodel

import no.fdk.catalogbackend.core.spi.ResourceMapper
import org.springframework.stereotype.Component
import tools.jackson.databind.ObjectMapper

@Component
class InformationModelMapper(private val objectMapper: ObjectMapper) : ResourceMapper<InformationModelValues> {
    override val resourceType = INFORMATION_MODEL

    override val valuesClass = InformationModelValues::class.java

    override fun toPayload(values: InformationModelValues): Map<String, Any?> = objectMapper.convertValue(values, Map::class.java)
        .mapKeys { it.key.toString() }
        .mapValues { it.value }

    override fun toValues(payload: Map<String, Any?>?): InformationModelValues =
        objectMapper.convertValue(payload ?: emptyMap<String, Any?>(), valuesClass)
}
