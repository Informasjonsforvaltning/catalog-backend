package no.fdk.catalogbackend.core.web

import no.fdk.catalogbackend.core.model.SemVer
import no.fdk.catalogbackend.core.rdf.createRDFResponse
import no.fdk.catalogbackend.resource.informationmodel.InformationModelEntity
import no.fdk.catalogbackend.resource.informationmodel.InformationModelRepository
import no.fdk.catalogbackend.resource.informationmodel.InformationModelVersionEntity
import no.fdk.catalogbackend.resource.informationmodel.InformationModelVersionRepository
import no.fdk.catalogbackend.testsupport.ElasticsearchTestcontainer
import no.fdk.catalogbackend.testsupport.PostgresTestcontainer
import no.fdk.catalogbackend.testsupport.checkIfIsomorphicAndPrintDiff
import no.fdk.catalogbackend.testsupport.jwt.Access
import no.fdk.catalogbackend.testsupport.jwt.CATALOG_ID
import no.fdk.catalogbackend.testsupport.jwt.JwtToken
import no.fdk.catalogbackend.testsupport.loadTurtle
import no.fdk.catalogbackend.testsupport.startMockServer
import no.fdk.catalogbackend.testsupport.stopMockServer
import org.apache.jena.rdf.model.ModelFactory
import org.apache.jena.riot.Lang
import org.junit.jupiter.api.AfterAll
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource
import org.slf4j.LoggerFactory
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc
import org.springframework.context.annotation.Import
import org.springframework.http.HttpHeaders
import org.springframework.http.MediaType
import org.springframework.test.context.ActiveProfiles
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.get
import org.springframework.test.web.servlet.post
import org.springframework.transaction.annotation.Transactional
import java.io.StringReader
import java.time.Instant
import kotlin.test.assertTrue

@Tag("integration")
@ActiveProfiles("test")
@SpringBootTest
@AutoConfigureMockMvc
@Import(PostgresTestcontainer::class, ElasticsearchTestcontainer::class)
@Transactional
class RDFControllerTest(
    @param:Autowired val mockMvc: MockMvc,
    @param:Autowired val informationModelRepository: InformationModelRepository,
    @param:Autowired val informationModelVersionRepository: InformationModelVersionRepository,
) {
    private val logger = LoggerFactory.getLogger(javaClass)

    companion object {
        @JvmStatic
        @BeforeAll
        fun setup() = startMockServer()

        @JvmStatic
        @AfterAll
        fun teardown() = stopMockServer()
    }

    private fun bearer() = "Bearer ${JwtToken(Access.ORG_WRITE)}"

    private fun persistPublished(id: String = "model-1", published: Boolean = true): InformationModelEntity {
        val resource = informationModelRepository.save(
            InformationModelEntity().apply {
                this.id = id
                catalogId = CATALOG_ID
                this.published = published
                created = Instant.now()
                lastModified = Instant.now()
                uri = "http://localhost:5050/information-models/$id"
            },
        )
        val version = informationModelVersionRepository.save(
            InformationModelVersionEntity().apply {
                this.id = "$id-v1"
                resourceId = id
                catalogId = CATALOG_ID
                this.version = SemVer(1, 0, 0)
                this.published = published
                created = Instant.now()
                data = mapOf(
                    "title" to mapOf("nb" to "Testmodell"),
                    "description" to mapOf("nb" to "En beskrivelse"),
                    "status" to "http://publications.europa.eu/resource/authority/product-status/PRODUCTION",
                    "homepage" to "https://example.com/models/testmodell",
                    "creator" to "https://example.com/organizations/910244132",
                    "subjects" to listOf(
                        "https://www.wikidata.org/entity/Q183560",
                        "https://data.norge.no/concepts/68aea19b-eb20-41e4-8a7c-85b7e6451bc0",
                    ),
                    "relations" to listOf(
                        mapOf(
                            "type" to "http://purl.org/dc/terms/replaces",
                            "source" to "http://localhost:5050/information-models/model-0",
                        ),
                        mapOf(
                            "type" to "http://purl.org/dc/terms/isPartOf",
                            "source" to "http://localhost:5050/information-models/model-parent",
                        ),
                    ),
                    "hasFormat" to listOf(
                        mapOf(
                            "title" to mapOf("nb" to "PNG-visning"),
                            "language" to "http://publications.europa.eu/resource/authority/language/NOB",
                            "format" to "http://publications.europa.eu/resource/authority/file-type/PNG",
                            "seeAlso" to "https://example.com/models/testmodell.png",
                        ),
                    ),
                    "issued" to "2026-01-10",
                    "modified" to "2026-03-15",
                    "contactPoints" to listOf(
                        mapOf(
                            "name" to mapOf("nb" to "Kontakt"),
                            "email" to "kontakt@example.com",
                            "telephone" to "+47 12 34 56 78",
                        ),
                    ),
                )
            },
        )
        resource.latestPublishedVersionId = version.id
        return informationModelRepository.save(resource)
    }

    @Test
    fun `published information model is served as turtle isomorphic with the golden fixture`() {
        persistPublished()

        val body = mockMvc
            .get("/graphs/information-models/model-1") {
                header(HttpHeaders.ACCEPT, "text/turtle")
            }.andExpect {
                status { isOk() }
                content { contentTypeCompatibleWith("text/turtle") }
            }.andReturn()
            .response
            .contentAsString

        val actual = ModelFactory.createDefaultModel().read(StringReader(body), null, "TURTLE")
        assertTrue(checkIfIsomorphicAndPrintDiff(actual, loadTurtle("rdf/information_model.ttl"), "rdf-endpoint", logger))
    }

    @ParameterizedTest
    @ValueSource(strings = ["1.0.0", "2.0.0", "latest"])
    fun `an information model has no version graphs`(version: String) {
        persistPublished()

        mockMvc
            .get("/graphs/information-models/model-1?version=$version") {
                header(HttpHeaders.ACCEPT, "text/turtle")
            }.andExpect { status { isBadRequest() } }
    }

    @Test
    fun `an information model graph names no version location`() {
        persistPublished()

        mockMvc
            .get("/graphs/information-models/model-1") {
                header(HttpHeaders.ACCEPT, "text/turtle")
            }.andExpect {
                status { isOk() }
                header { doesNotExist(HttpHeaders.CONTENT_LOCATION) }
            }
    }

    @Test
    fun `unpublished resources are not exposed on the public rdf endpoints`() {
        val location = mockMvc
            .post("/catalogs/$CATALOG_ID/information-models") {
                header(HttpHeaders.AUTHORIZATION, bearer())
                contentType = MediaType.APPLICATION_JSON
                content = """{"content":{"title": {"nb": "Utkast"}}}"""
            }.andExpect { status { isCreated() } }
            .andReturn()
            .response
            .getHeader(HttpHeaders.LOCATION)!!
        val id = location.substringAfterLast("/")

        mockMvc
            .get("/graphs/information-models/$id") {
                header(HttpHeaders.ACCEPT, "text/turtle")
            }.andExpect { status { isNotFound() } }

        val catalogBody = mockMvc
            .get("/graphs/catalogs/$CATALOG_ID/information-models") {
                header(HttpHeaders.ACCEPT, "text/turtle")
            }.andExpect { status { isOk() } }
            .andReturn()
            .response
            .contentAsString

        val catalogModel = ModelFactory.createDefaultModel().read(StringReader(catalogBody), null, "TURTLE")
        assertTrue(
            checkIfIsomorphicAndPrintDiff(
                catalogModel,
                loadTurtle("rdf/empty_information_model_catalog.ttl"),
                "empty-catalog-endpoint",
                logger,
            ),
        )
    }

    @Test
    fun `catalog graph includes catalog shell when no published resources exist`() {
        val catalogBody = mockMvc
            .get("/graphs/catalogs/$CATALOG_ID/information-models") {
                header(HttpHeaders.ACCEPT, "text/turtle")
            }.andExpect { status { isOk() } }
            .andReturn()
            .response
            .contentAsString

        val catalogModel = ModelFactory.createDefaultModel().read(StringReader(catalogBody), null, "TURTLE")
        assertTrue(
            checkIfIsomorphicAndPrintDiff(
                catalogModel,
                loadTurtle("rdf/empty_information_model_catalog.ttl"),
                "empty-catalog-no-resources",
                logger,
            ),
        )
    }

    @Test
    fun `unsupported accept header yields 406`() {
        persistPublished()

        mockMvc
            .get("/graphs/catalogs/$CATALOG_ID/information-models") {
                header(HttpHeaders.ACCEPT, "application/json")
            }.andExpect { status { isNotAcceptable() } }
    }

    @Test
    fun `json-ld is negotiated`() {
        persistPublished(id = "model-jsonld")

        val body = mockMvc
            .get("/graphs/information-models/model-jsonld") {
                header(HttpHeaders.ACCEPT, "application/ld+json")
            }.andExpect {
                status { isOk() }
                content { contentTypeCompatibleWith("application/ld+json") }
            }.andReturn()
            .response
            .contentAsString

        val actual = ModelFactory.createDefaultModel().read(StringReader(body), null, Lang.JSONLD.name)
        assertTrue(actual.size() > 0)
        assertTrue(actual.createRDFResponse(Lang.TURTLE).isNotBlank())
    }

    @Test
    fun `content type names the serialized language and is not sniffable`() {
        persistPublished(id = "model-mixed-accept")

        // Jena picks the language from the first match in its own order (turtle), Spring would otherwise pick ld+json
        val body = mockMvc
            .get("/graphs/information-models/model-mixed-accept") {
                header(HttpHeaders.ACCEPT, "application/ld+json, text/turtle")
            }.andExpect {
                status { isOk() }
                content { contentType("text/turtle;charset=UTF-8") }
                header { string("X-Content-Type-Options", "nosniff") }
            }.andReturn()
            .response
            .contentAsString

        val actual = ModelFactory.createDefaultModel().read(StringReader(body), null, "TURTLE")
        assertTrue(actual.size() > 0)
    }
}
