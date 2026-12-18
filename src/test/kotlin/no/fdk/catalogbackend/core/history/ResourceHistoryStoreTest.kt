package no.fdk.catalogbackend.core.history

import no.fdk.catalogbackend.core.model.HistoryEntry
import no.fdk.catalogbackend.core.model.HistoryPerson
import no.fdk.catalogbackend.core.model.JsonPatchOperation
import no.fdk.catalogbackend.core.model.OpEnum
import no.fdk.catalogbackend.core.model.PageMeta
import no.fdk.catalogbackend.core.model.ResourceType
import no.fdk.catalogbackend.core.model.SortDirection
import no.fdk.catalogbackend.testsupport.ElasticsearchTestcontainer
import no.fdk.catalogbackend.testsupport.PostgresTestcontainer
import no.fdk.catalogbackend.testsupport.fake.ARCHIVING_FAKE_RESOURCE
import no.fdk.catalogbackend.testsupport.fake.FAKE_RESOURCE
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.context.annotation.Import
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.test.context.ActiveProfiles
import org.springframework.transaction.IllegalTransactionStateException
import org.springframework.transaction.support.TransactionTemplate
import java.time.Instant
import java.time.temporal.ChronoUnit
import java.util.UUID
import kotlin.test.assertEquals
import kotlin.test.assertNull

@Tag("integration")
@ActiveProfiles("test")
@SpringBootTest
@Import(PostgresTestcontainer::class, ElasticsearchTestcontainer::class)
class ResourceHistoryStoreTest(
    @param:Autowired val store: ResourceHistoryStore,
    @param:Autowired val jdbcClient: JdbcClient,
    @param:Autowired val transactionTemplate: TransactionTemplate,
) {
    private val catalogId = "h-${UUID.randomUUID().toString().take(8)}"
    private val otherCatalogId = "h-${UUID.randomUUID().toString().take(8)}"
    private val start = Instant.now().truncatedTo(ChronoUnit.MICROS)
    private val person = HistoryPerson(id = "1924782563", email = "test@example.com", name = "TEST USER")

    @AfterEach
    fun deleteCatalogs() {
        jdbcClient.sql("DELETE FROM resource_history WHERE catalog_id IN (:catalogIds)")
            .param("catalogIds", listOf(catalogId, otherCatalogId))
            .update()
    }

    private fun entry(
        resourceId: String,
        secondsAfterStart: Long,
        catalogId: String = this.catalogId,
        operations: List<JsonPatchOperation> = listOf(JsonPatchOperation(OpEnum.REPLACE, "/content/title", "t$secondsAfterStart")),
    ) = HistoryEntry(
        id = UUID.randomUUID().toString(),
        catalogId = catalogId,
        resourceId = resourceId,
        person = person,
        datetime = start.plusSeconds(secondsAfterStart),
        operations = operations,
    )

    private fun append(resourceType: ResourceType, vararg entries: HistoryEntry) =
        transactionTemplate.executeWithoutResult { entries.forEach { store.append(resourceType, it) } }

    @Test
    fun `an entry reads back as it was written`() {
        val resourceId = UUID.randomUUID().toString()
        val written = entry(
            resourceId,
            0,
            operations = listOf(
                JsonPatchOperation(OpEnum.ADD, "/content/title", mapOf("nb" to "Tittel", "en" to "Title")),
                JsonPatchOperation(OpEnum.REPLACE, "/content/keywords", listOf("a", "b")),
                JsonPatchOperation(OpEnum.REMOVE, "/content/description"),
                JsonPatchOperation(OpEnum.REPLACE, "/version/number", "0.2.0"),
            ),
        )
        append(FAKE_RESOURCE, written)

        assertEquals(written, store.find(FAKE_RESOURCE, catalogId, resourceId, written.id))
        assertEquals(
            """{"op": "remove", "path": "/content/description"}""",
            jdbcClient.sql("SELECT operations -> 2 FROM resource_history WHERE id = :id")
                .param("id", written.id)
                .query(String::class.java)
                .single(),
        )
    }

    @Test
    fun `a person may lack email and name`() {
        val resourceId = UUID.randomUUID().toString()
        val written = entry(resourceId, 0).copy(person = HistoryPerson(id = "service-account", email = null, name = null))
        append(FAKE_RESOURCE, written)

        assertEquals(written, store.find(FAKE_RESOURCE, catalogId, resourceId, written.id))
    }

    @Test
    fun `append and delete need the transaction of the change`() {
        assertThrows<IllegalTransactionStateException> { store.append(FAKE_RESOURCE, entry(UUID.randomUUID().toString(), 0)) }
        assertThrows<IllegalTransactionStateException> { store.deleteForResource(FAKE_RESOURCE, catalogId, "any") }
    }

    @Test
    fun `find needs the right type, catalog and resource`() {
        val resourceId = UUID.randomUUID().toString()
        val written = entry(resourceId, 0)
        append(FAKE_RESOURCE, written)

        assertNull(store.find(ARCHIVING_FAKE_RESOURCE, catalogId, resourceId, written.id))
        assertNull(store.find(FAKE_RESOURCE, otherCatalogId, resourceId, written.id))
        assertNull(store.find(FAKE_RESOURCE, catalogId, "other", written.id))
        assertNull(store.find(FAKE_RESOURCE, catalogId, resourceId, "unknown"))
    }

    @Test
    fun `a resource's history pages newest first, or oldest first when asked`() {
        val resourceId = UUID.randomUUID().toString()
        val entries = (0L..4L).map { entry(resourceId, it) }
        append(FAKE_RESOURCE, *entries.toTypedArray())
        append(FAKE_RESOURCE, entry(UUID.randomUUID().toString(), 10))

        val first = store.page(FAKE_RESOURCE, catalogId, resourceId, page = 0, size = 2, direction = SortDirection.DESC)
        val last = store.page(FAKE_RESOURCE, catalogId, resourceId, page = 2, size = 2, direction = SortDirection.DESC)
        val oldestFirst = store.page(FAKE_RESOURCE, catalogId, resourceId, page = 0, size = 10, direction = SortDirection.ASC)

        assertEquals(entries.reversed().take(2), first.hits)
        assertEquals(PageMeta(number = 0, size = 2, totalElements = 5, totalPages = 3), first.page)
        assertEquals(listOf(entries.first()), last.hits)
        assertEquals(entries, oldestFirst.hits)
    }

    @Test
    fun `entries keep the order they were written in, whatever their clocks say`() {
        val resourceId = UUID.randomUUID().toString()
        val entries = listOf(entry(resourceId, 5), entry(resourceId, 0), entry(resourceId, 5), entry(resourceId, 3))
        entries.forEach { append(FAKE_RESOURCE, it) }

        assertEquals(entries, store.page(FAKE_RESOURCE, catalogId, resourceId, page = 0, size = 10, direction = SortDirection.ASC).hits)
        assertEquals(
            entries.reversed(),
            store.page(FAKE_RESOURCE, catalogId, null, page = 0, size = 10, direction = SortDirection.DESC).hits,
        )
    }

    @Test
    fun `the catalog feed holds every resource of the type in the catalog, and no other`() {
        val a = entry(UUID.randomUUID().toString(), 0)
        val b = entry(UUID.randomUUID().toString(), 1)
        append(FAKE_RESOURCE, a, b, entry(UUID.randomUUID().toString(), 2, catalogId = otherCatalogId))
        append(ARCHIVING_FAKE_RESOURCE, entry(UUID.randomUUID().toString(), 3))

        val feed = store.page(FAKE_RESOURCE, catalogId, resourceId = null, page = 0, size = 10, direction = SortDirection.DESC)

        assertEquals(listOf(b, a), feed.hits)
        assertEquals(PageMeta(number = 0, size = 10, totalElements = 2, totalPages = 1), feed.page)
    }

    @Test
    fun `a page past the end is empty`() {
        val resourceId = UUID.randomUUID().toString()
        append(FAKE_RESOURCE, entry(resourceId, 0))

        val page = store.page(FAKE_RESOURCE, catalogId, resourceId, page = 5, size = 10, direction = SortDirection.DESC)

        assertEquals(emptyList(), page.hits)
        assertEquals(PageMeta(number = 5, size = 10, totalElements = 1, totalPages = 1), page.page)
    }

    @Test
    fun `deleting a resource's history leaves every other resource's`() {
        val deleted = UUID.randomUUID().toString()
        val kept = entry(UUID.randomUUID().toString(), 2)
        val otherType = entry(deleted, 3)
        append(FAKE_RESOURCE, entry(deleted, 0), entry(deleted, 1), kept)
        append(ARCHIVING_FAKE_RESOURCE, otherType)

        transactionTemplate.executeWithoutResult { store.deleteForResource(FAKE_RESOURCE, catalogId, deleted) }

        assertEquals(
            0,
            store.page(FAKE_RESOURCE, catalogId, deleted, page = 0, size = 10, direction = SortDirection.DESC).page.totalElements,
        )
        assertEquals(listOf(kept), store.page(FAKE_RESOURCE, catalogId, null, page = 0, size = 10, direction = SortDirection.DESC).hits)
        assertEquals(
            listOf(otherType),
            store.page(ARCHIVING_FAKE_RESOURCE, catalogId, deleted, page = 0, size = 10, direction = SortDirection.DESC).hits,
        )
    }
}
