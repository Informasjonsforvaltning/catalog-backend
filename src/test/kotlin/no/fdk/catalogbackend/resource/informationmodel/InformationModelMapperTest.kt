package no.fdk.catalogbackend.resource.informationmodel

import no.fdk.catalogbackend.core.model.ContactPoint
import no.fdk.catalogbackend.core.model.LocalizedStrings
import no.fdk.catalogbackend.core.model.ResourceRelation
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import tools.jackson.module.kotlin.jacksonObjectMapper
import kotlin.test.assertEquals

@Tag("unit")
class InformationModelMapperTest {
    private val mapper = InformationModelMapper(jacksonObjectMapper())

    @Test
    fun `content round trips through the jsonb payload`() {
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

        val payload = mapper.toPayload(values)

        assertEquals(values, mapper.toValues(payload))
        assertEquals(LocalizedStrings(nb = "Model"), mapper.toValues(payload).title)
    }

    @Test
    fun `null payload becomes empty content`() {
        assertEquals(InformationModelValues(), mapper.toValues(null))
    }
}
