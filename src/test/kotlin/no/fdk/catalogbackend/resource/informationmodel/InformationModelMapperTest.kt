package no.fdk.catalogbackend.resource.informationmodel

import no.fdk.catalogbackend.core.model.ContactPoint
import no.fdk.catalogbackend.core.model.LocalizedStrings
import no.fdk.catalogbackend.core.model.ResourceRelation
import no.fdk.catalogbackend.core.model.SemVer
import no.fdk.catalogbackend.core.persistence.CatalogResourceEntity
import no.fdk.catalogbackend.core.persistence.ResourceVersionEntity
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import tools.jackson.module.kotlin.jacksonObjectMapper
import java.time.Instant
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull

@Tag("unit")
class InformationModelMapperTest {
    private val mapper = InformationModelMapper(jacksonObjectMapper())

    private fun resource() = object : CatalogResourceEntity() {}.apply {
        id = "model-1"
        catalogId = "910244132"
        created = Instant.parse("2026-01-01T00:00:00Z")
    }

    private fun version() = object : ResourceVersionEntity() {}.apply {
        id = "model-1-v1"
        resourceId = "model-1"
        catalogId = "910244132"
        created = Instant.parse("2026-01-01T00:00:00Z")
    }

    @Test
    fun `the version number is kept out of the payload and stored in the version columns`() {
        val values = InformationModelValues(title = LocalizedStrings(nb = "Model"), version = SemVer(2, 0, 1))

        assertFalse(mapper.toPayload(values).containsKey("version"))
        assertEquals(SemVer(2, 0, 1), mapper.versionOf(values))
    }

    @Test
    fun `payload round trips through jsonb shaped map and back to dto`() {
        val values = InformationModelValues(
            title = LocalizedStrings(nb = "Model"),
            description = LocalizedStrings(nb = "Description of Model"),
            contactPoints = listOf(
                ContactPoint(
                    name = LocalizedStrings(nb = "Contact"),
                    email = "contact@modeltest.com",
                    telephone = "12345678",
                    url = "https://modeltest.com/contact",
                ),
            ),
            status = "http://publications.europa.eu/resource/authority/product-status/DEVELOPMENT",
            homepage = "https://modeltest.com",
            version = SemVer(1, 2, 3),
            creator = "https://example.com/organizations/910244132",
            subjects = listOf(
                "https://www.wikidata.org/entity/Q183560",
                "https://data.norge.no/concepts/68aea19b-eb20-41e4-8a7c-85b7e6451bc0",
            ),
            relations = listOf(
                ResourceRelation(
                    type = "http://purl.org/dc/terms/replaces",
                    source = "https://example.com/information-models/old",
                ),
                ResourceRelation(
                    type = "http://purl.org/dc/terms/hasPart",
                    source = "https://example.com/information-models/part",
                ),
            ),
            hasFormat = listOf(
                ModelDocument(
                    title = LocalizedStrings(nb = "PNG-visning"),
                    language = "http://publications.europa.eu/resource/authority/language/NOB",
                    format = "http://publications.europa.eu/resource/authority/file-type/PNG",
                    seeAlso = "https://example.com/models/testmodell.png",
                ),
            ),
            issued = "2026-01-10",
            modified = "2026-03-15",
        )

        val resource = resource().apply {
            published = false
            lastModified = Instant.parse("2026-01-02T00:00:00Z")
            uri = "http://example.com/model-1"
        }
        val version = version().apply {
            data = mapper.toPayload(values)
            mapper.versionOf(values)?.let { this.version = it }
        }

        val dto = mapper.toDto(resource, version)

        assertEquals("model-1", dto.id)
        assertEquals("910244132", dto.catalogId)
        assertEquals(LocalizedStrings(nb = "Model"), dto.title)
        assertEquals(LocalizedStrings(nb = "Description of Model"), dto.description)
        assertEquals(
            listOf(
                ContactPoint(
                    name = LocalizedStrings(nb = "Contact"),
                    email = "contact@modeltest.com",
                    telephone = "12345678",
                    url = "https://modeltest.com/contact",
                ),
            ),
            dto.contactPoints,
        )
        assertEquals("http://publications.europa.eu/resource/authority/product-status/DEVELOPMENT", dto.status)
        assertEquals("https://modeltest.com", dto.homepage)
        assertEquals(SemVer(1, 2, 3), dto.version)
        assertEquals("https://example.com/organizations/910244132", dto.creator)
        assertEquals(
            listOf(
                "https://www.wikidata.org/entity/Q183560",
                "https://data.norge.no/concepts/68aea19b-eb20-41e4-8a7c-85b7e6451bc0",
            ),
            dto.subjects,
        )
        assertEquals(
            listOf(
                ResourceRelation(
                    type = "http://purl.org/dc/terms/replaces",
                    source = "https://example.com/information-models/old",
                ),
                ResourceRelation(
                    type = "http://purl.org/dc/terms/hasPart",
                    source = "https://example.com/information-models/part",
                ),
            ),
            dto.relations,
        )
        assertEquals(
            listOf(
                ModelDocument(
                    title = LocalizedStrings(nb = "PNG-visning"),
                    language = "http://publications.europa.eu/resource/authority/language/NOB",
                    format = "http://publications.europa.eu/resource/authority/file-type/PNG",
                    seeAlso = "https://example.com/models/testmodell.png",
                ),
            ),
            dto.hasFormat,
        )
        assertEquals("2026-01-10", dto.issued)
        assertEquals("2026-03-15", dto.modified)
        assertEquals(values, mapper.toValues(dto))
    }

    @Test
    fun `null payload becomes an empty values object`() {
        val dto = mapper.toDto(resource(), version().apply { data = null })

        assertNull(dto.title)
        assertNull(dto.description)
        assertNull(dto.contactPoints)
        assertNull(dto.status)
        assertEquals(SemVer(0, 1, 0), dto.version)
        assertNull(dto.creator)
        assertNull(dto.subjects)
        assertNull(dto.relations)
        assertNull(dto.hasFormat)
        assertNull(dto.issued)
        assertNull(dto.modified)
    }
}
