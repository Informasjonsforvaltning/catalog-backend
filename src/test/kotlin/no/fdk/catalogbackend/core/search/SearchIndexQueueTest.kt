package no.fdk.catalogbackend.core.search

import io.micrometer.core.instrument.MeterRegistry
import no.fdk.catalogbackend.core.publication.PublicationService
import no.fdk.catalogbackend.core.service.CatalogResourceService
import no.fdk.catalogbackend.testsupport.ElasticsearchTestcontainer
import no.fdk.catalogbackend.testsupport.PostgresTestcontainer
import no.fdk.catalogbackend.testsupport.fake.ARCHIVING_FAKE_RESOURCE
import no.fdk.catalogbackend.testsupport.fake.FAKE_RESOURCE
import no.fdk.catalogbackend.testsupport.update
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.context.annotation.Import
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.security.test.context.support.WithMockUser
import org.springframework.test.context.ActiveProfiles
import org.springframework.transaction.support.TransactionTemplate
import java.time.Duration
import java.time.OffsetDateTime
import java.util.UUID
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

@Tag("integration")
@ActiveProfiles("test")
@SpringBootTest
@WithMockUser
@Import(PostgresTestcontainer::class, ElasticsearchTestcontainer::class)
class SearchIndexQueueTest(
    @param:Autowired val service: CatalogResourceService,
    @param:Autowired val publicationService: PublicationService,
    @param:Autowired val queue: SearchIndexQueue,
    @param:Autowired val jdbcClient: JdbcClient,
    @param:Autowired val transactionTemplate: TransactionTemplate,
    @param:Autowired val meterRegistry: MeterRegistry,
) {
    private val catalogId = "q-${UUID.randomUUID().toString().take(8)}"

    @AfterEach
    fun deleteCatalog() {
        listOf("fake_resources", "archiving_fake_resources", "search_index_outbox").forEach { table ->
            jdbcClient.sql("DELETE FROM $table WHERE catalog_id = :catalogId").param("catalogId", catalogId).update()
        }
    }

    private data class Pending(val resourceId: String, val enqueuedAt: OffsetDateTime, val attempts: Int, val lastError: String?)

    private fun pending(): List<Pending> = jdbcClient
        .sql("SELECT resource_id, enqueued_at, attempts, last_error FROM search_index_outbox WHERE catalog_id = :catalogId")
        .param("catalogId", catalogId)
        .query { rs, _ ->
            Pending(rs.getString(1), rs.getObject(2, OffsetDateTime::class.java), rs.getInt(3), rs.getString(4))
        }
        .list()

    private fun clear() {
        jdbcClient.sql("DELETE FROM search_index_outbox WHERE catalog_id = :catalogId").param("catalogId", catalogId).update()
    }

    private fun row(resourceId: String): OutboxRow {
        val pending = pending().single { it.resourceId == resourceId }
        return OutboxRow(FAKE_RESOURCE, resourceId, catalogId, pending.enqueuedAt, pending.attempts)
    }

    private fun assertQueuedAlone(resourceId: String) = assertEquals(listOf(resourceId), pending().map { it.resourceId })

    @Test
    fun `register queues the resource, and later changes merge into its one row`() {
        val id = service.register(FAKE_RESOURCE, catalogId, mapOf("title" to "Title")).resource.id
        assertQueuedAlone(id)
        val first = pending().single().enqueuedAt

        service.update(FAKE_RESOURCE, catalogId, id, mapOf("title" to "Changed"))

        assertQueuedAlone(id)
        assertTrue(pending().single().enqueuedAt > first)
    }

    @Test
    fun `every lifecycle change queues the resource`() {
        val id = service.register(ARCHIVING_FAKE_RESOURCE, catalogId, mapOf("title" to "Title")).resource.id
        val steps: List<Pair<String, () -> Unit>> = listOf(
            "archive" to { service.archive(ARCHIVING_FAKE_RESOURCE, catalogId, id) },
            "create version" to { service.createVersion(ARCHIVING_FAKE_RESOURCE, catalogId, id) },
            "delete version" to {
                val open = service.findCurrent(ARCHIVING_FAKE_RESOURCE, catalogId, id).version.id
                service.deleteVersion(ARCHIVING_FAKE_RESOURCE, catalogId, id, open)
            },
            "publish" to { publicationService.publish(ARCHIVING_FAKE_RESOURCE, catalogId, id) },
            "unpublish" to { publicationService.unpublish(ARCHIVING_FAKE_RESOURCE, catalogId, id) },
        )

        steps.forEach { (name, step) ->
            clear()
            step()
            assertEquals(listOf(id), pending().map { it.resourceId }, "$name did not queue the resource")
        }
    }

    @Test
    fun `delete queues the resource, so its document is deleted`() {
        val id = service.register(FAKE_RESOURCE, catalogId, emptyMap()).resource.id
        clear()

        service.delete(FAKE_RESOURCE, catalogId, id)

        assertQueuedAlone(id)
    }

    @Test
    fun `a rolled back change queues nothing`() {
        transactionTemplate.executeWithoutResult { status ->
            service.register(FAKE_RESOURCE, catalogId, mapOf("title" to "Never"))
            status.setRollbackOnly()
        }

        assertEquals(emptyList(), pending())
    }

    @Test
    fun `a claimed row is not due again until its lease ends`() {
        val id = service.register(FAKE_RESOURCE, catalogId, emptyMap()).resource.id

        val claimed = queue.claim(10_000, Duration.ofMinutes(1))
        val again = queue.claim(10_000, Duration.ofMinutes(1))

        jdbcClient.sql("UPDATE search_index_outbox SET next_attempt_at = clock_timestamp()").update()

        assertTrue(claimed.any { it.resourceId == id })
        assertTrue(again.none { it.resourceId == id })
    }

    @Test
    fun `completing removes the row, unless it was queued again after the claim`() {
        val id = service.register(FAKE_RESOURCE, catalogId, emptyMap()).resource.id
        val claimed = row(id)
        service.update(FAKE_RESOURCE, catalogId, id, mapOf("title" to "Changed after the claim"))

        queue.complete(claimed)
        assertQueuedAlone(id)

        queue.complete(row(id))
        assertEquals(emptyList(), pending())
    }

    @Test
    fun `failing records the error and backs off, unless the row was queued again`() {
        val id = service.register(FAKE_RESOURCE, catalogId, emptyMap()).resource.id

        queue.fail(row(id), "boom", Duration.ofSeconds(30))

        val failed = pending().single()
        assertEquals(1, failed.attempts)
        assertEquals("boom", failed.lastError)
        val due = jdbcClient.sql("SELECT next_attempt_at > clock_timestamp() FROM search_index_outbox WHERE resource_id = :id")
            .param("id", id).query(Boolean::class.java).single()
        assertTrue(due)

        val stale = row(id).copy(enqueuedAt = row(id).enqueuedAt.minusSeconds(1))
        queue.fail(stale, "ignored", Duration.ofSeconds(30))
        assertNotEquals("ignored", pending().single().lastError)
    }

    @Test
    fun `a row counts as failing once it has failed the threshold number of times`() {
        val id = service.register(FAKE_RESOURCE, catalogId, emptyMap()).resource.id
        val before = queue.failing(2)

        queue.fail(row(id), "boom", Duration.ZERO)
        assertEquals(before, queue.failing(2))

        queue.fail(row(id), "boom", Duration.ZERO)
        assertEquals(before + 1, queue.failing(2))

        service.update(FAKE_RESOURCE, catalogId, id, mapOf("title" to "Changed"))
        assertEquals(before + 1, queue.failing(2))
    }

    @Test
    fun `a row queued again keeps its failures and is due at once`() {
        val id = service.register(FAKE_RESOURCE, catalogId, emptyMap()).resource.id
        queue.fail(row(id), "boom", Duration.ofMinutes(5))

        service.update(FAKE_RESOURCE, catalogId, id, mapOf("title" to "Changed"))

        val requeued = pending().single()
        assertEquals(1, requeued.attempts)
        assertEquals("boom", requeued.lastError)
        assertTrue(queue.claim(10_000, Duration.ofMinutes(1)).any { it.resourceId == id })
    }

    @Test
    fun `the oldest age counts from a row's first change, however often it is queued again`() {
        val id = service.register(FAKE_RESOURCE, catalogId, emptyMap()).resource.id
        jdbcClient.sql("UPDATE search_index_outbox SET first_enqueued_at = clock_timestamp() - interval '1 hour' WHERE resource_id = :id")
            .param("id", id)
            .update()

        service.update(FAKE_RESOURCE, catalogId, id, mapOf("title" to "Changed"))

        assertTrue(queue.oldestAge() >= Duration.ofHours(1))
    }

    @Test
    fun `failing rows are a gauge`() {
        assertEquals(queue.failing(5).toDouble(), meterRegistry.get("search.outbox.failing").gauge().value())
    }
}
