package no.fdk.catalogbackend.resource.informationmodel

import no.fdk.catalogbackend.core.model.SemVer
import no.fdk.catalogbackend.core.persistence.CatalogResourceEntity
import no.fdk.catalogbackend.core.persistence.ResourceVersionEntity
import no.fdk.catalogbackend.core.spi.ResourceMapper
import org.springframework.stereotype.Component
import tools.jackson.databind.ObjectMapper

@Component
class InformationModelMapper(private val objectMapper: ObjectMapper) : ResourceMapper<InformationModelValues, InformationModelDto> {
    override val resourceType = INFORMATION_MODEL

    /** The version number is stored in core's version columns, so it is left out of the payload. */
    override fun toPayload(values: InformationModelValues): Map<String, Any?> = objectMapper.convertValue(values, Map::class.java)
        .mapKeys { it.key.toString() }
        .mapValues { it.value }
        .minus(VERSION_KEY)

    override fun versionOf(values: InformationModelValues): SemVer? = values.version

    override fun toDto(resource: CatalogResourceEntity, version: ResourceVersionEntity): InformationModelDto {
        val values = objectMapper.convertValue(version.data ?: emptyMap<String, Any?>(), InformationModelValues::class.java)

        return InformationModelDto(
            id = resource.id,
            catalogId = resource.catalogId,
            published = resource.published,
            publishedDate = resource.publishedDate,
            created = resource.created,
            lastModified = resource.lastModified,
            uri = resource.uri,
            title = values.title,
            description = values.description,
            contactPoints = values.contactPoints,
            status = values.status,
            homepage = values.homepage,
            version = version.version,
            creator = values.creator,
            subjects = values.subjects,
            relations = values.relations,
            hasFormat = values.hasFormat,
            issued = values.issued,
            modified = values.modified,
        )
    }

    override fun toValues(dto: InformationModelDto): InformationModelValues = InformationModelValues(
        title = dto.title,
        description = dto.description,
        contactPoints = dto.contactPoints,
        status = dto.status,
        homepage = dto.homepage,
        version = dto.version,
        creator = dto.creator,
        subjects = dto.subjects,
        relations = dto.relations,
        hasFormat = dto.hasFormat,
        issued = dto.issued,
        modified = dto.modified,
    )

    private companion object {
        const val VERSION_KEY = "version"
    }
}
