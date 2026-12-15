package no.fdk.catalogbackend.core.search

import no.fdk.catalogbackend.core.model.SemVer
import no.fdk.catalogbackend.core.spi.ResourceRegistry
import no.fdk.catalogbackend.testsupport.fake.FAKE_RESOURCE
import no.fdk.catalogbackend.testsupport.fake.FakeResourceEntity
import no.fdk.catalogbackend.testsupport.fake.FakeResourceSearchDefinition
import no.fdk.catalogbackend.testsupport.fake.FakeResourceVersionEntity
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.mockito.kotlin.doReturn
import org.mockito.kotlin.mock
import java.time.Instant
import kotlin.test.assertEquals

@Tag("unit")
class SearchDocumentFactoryTest {
    private val registry = mock<ResourceRegistry> { on { searchDefinition(FAKE_RESOURCE) } doReturn FakeResourceSearchDefinition() }
    private val factory = SearchDocumentFactory(registry)

    private val createdAt = Instant.parse("2026-01-02T03:04:05.123456Z")
    private val modifiedAt = Instant.parse("2026-02-03T04:05:06.654321Z")

    private val resource = FakeResourceEntity().apply {
        id = "resource-1"
        catalogId = "910244132"
        published = true
        publishedDate = createdAt
        this.created = createdAt
        lastModified = modifiedAt
        latestPublishedVersionId = "version-1"
    }

    private val version = FakeResourceVersionEntity().apply {
        id = "version-1"
        resourceId = "resource-1"
        version = SemVer(1, 0, 2)
        published = true
        archived = true
        data = mapOf("title" to "Modell", "internalNote" to "never indexed")
    }

    @Test
    fun `the document holds core's fields around the type's content`() {
        assertEquals(
            mapOf(
                "id" to "resource-1",
                "catalogId" to "910244132",
                "published" to true,
                "publishedDate" to "2026-01-02T03:04:05.123456Z",
                "created" to "2026-01-02T03:04:05.123456Z",
                "lastModified" to "2026-02-03T04:05:06.654321Z",
                "latestPublishedVersionId" to "version-1",
                "version" to mapOf("id" to "version-1", "number" to "1.0.2", "published" to true, "archived" to true),
                "label" to mapOf("nb" to "Modell"),
                "sortLabel" to "Modell",
                "content" to mapOf("title" to mapOf("nb" to "Modell"), "exactTitle" to "Modell"),
            ),
            factory.document(FAKE_RESOURCE, resource, version),
        )
    }

    @Test
    fun `fields without a value are left out`() {
        val unpublished = FakeResourceEntity().apply {
            id = "resource-2"
            catalogId = "910244132"
            this.created = createdAt
        }
        val empty = FakeResourceVersionEntity().apply { id = "version-2" }

        val document = factory.document(FAKE_RESOURCE, unpublished, empty)

        assertEquals(setOf("id", "catalogId", "published", "created", "version", "content"), document.keys)
        assertEquals(emptyMap<String, Any?>(), document["content"])
    }

    @Test
    fun `the document version is the last change in microseconds, or the creation before any change`() {
        assertEquals(modifiedAt.epochSecond * 1_000_000 + 654_321, factory.documentVersion(resource))
        val neverModified = FakeResourceEntity().apply { created = createdAt }
        assertEquals(createdAt.epochSecond * 1_000_000 + 123_456, factory.documentVersion(neverModified))
    }
}
