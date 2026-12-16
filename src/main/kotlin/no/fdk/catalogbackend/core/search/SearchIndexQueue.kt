package no.fdk.catalogbackend.core.search

import no.fdk.catalogbackend.core.model.ResourceType
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.stereotype.Component
import org.springframework.transaction.annotation.Propagation
import org.springframework.transaction.annotation.Transactional
import java.time.Duration
import java.time.OffsetDateTime

/**
 * Resources whose search document is out of date. Rows are written in the transaction of the change,
 * so the index can lag behind Postgres but never miss a committed change.
 */
@Component
class SearchIndexQueue(private val jdbcClient: JdbcClient) {
    @Transactional(propagation = Propagation.MANDATORY)
    fun enqueue(resourceType: ResourceType, catalogId: String, resourceId: String) {
        jdbcClient.sql(
            """
            INSERT INTO search_index_outbox (resource_type, resource_id, catalog_id, enqueued_at, first_enqueued_at, next_attempt_at)
            VALUES (:type, :id, :catalogId, clock_timestamp(), clock_timestamp(), clock_timestamp())
            ON CONFLICT (resource_type, resource_id)
            DO UPDATE SET enqueued_at = clock_timestamp(), next_attempt_at = clock_timestamp()
            """.trimIndent(),
        )
            .param("type", resourceType.key)
            .param("id", resourceId)
            .param("catalogId", catalogId)
            .update()
    }

    /** Claims up to [limit] due rows, oldest change first. */
    @Transactional
    fun claim(limit: Int, lease: Duration): List<OutboxRow> = jdbcClient.sql(
        """
        UPDATE search_index_outbox o SET next_attempt_at = clock_timestamp() + make_interval(secs => :leaseSeconds)
        FROM (
            SELECT resource_type, resource_id FROM search_index_outbox
            WHERE next_attempt_at <= clock_timestamp()
            ORDER BY enqueued_at
            LIMIT :limit
            FOR UPDATE SKIP LOCKED
        ) due
        WHERE o.resource_type = due.resource_type AND o.resource_id = due.resource_id
        RETURNING o.resource_type, o.resource_id, o.catalog_id, o.enqueued_at, o.attempts
        """.trimIndent(),
    )
        .param("leaseSeconds", lease.toSeconds())
        .param("limit", limit)
        .query { rs, _ ->
            OutboxRow(
                resourceType = ResourceType(rs.getString("resource_type")),
                resourceId = rs.getString("resource_id"),
                catalogId = rs.getString("catalog_id"),
                enqueuedAt = rs.getObject("enqueued_at", OffsetDateTime::class.java),
                attempts = rs.getInt("attempts"),
            )
        }
        .list()
        .sortedBy { it.enqueuedAt }

    /** Removes a row whose document is written, unless it was re-enqueued after the claim. */
    @Transactional
    fun complete(row: OutboxRow) {
        jdbcClient.sql("DELETE FROM search_index_outbox WHERE resource_type = :type AND resource_id = :id AND enqueued_at = :enqueuedAt")
            .param("type", row.resourceType.key)
            .param("id", row.resourceId)
            .param("enqueuedAt", row.enqueuedAt)
            .update()
    }

    /** Puts a failed row back with a later due time. */
    @Transactional
    fun fail(row: OutboxRow, error: String, retryIn: Duration) {
        jdbcClient.sql(
            """
            UPDATE search_index_outbox
            SET attempts = attempts + 1, last_error = :error, next_attempt_at = clock_timestamp() + make_interval(secs => :retrySeconds)
            WHERE resource_type = :type AND resource_id = :id AND enqueued_at = :enqueuedAt
            """.trimIndent(),
        )
            .param("error", error.take(MAX_ERROR_LENGTH))
            .param("retrySeconds", retryIn.toSeconds())
            .param("type", row.resourceType.key)
            .param("id", row.resourceId)
            .param("enqueuedAt", row.enqueuedAt)
            .update()
    }

    /** The external version of the next document writes, higher than any taken before. */
    fun nextVersion(): Long = jdbcClient.sql("SELECT nextval('search_index_version_seq')").query(Long::class.java).single()

    /** Rows waiting, due or not. */
    fun size(): Long = jdbcClient.sql("SELECT count(*) FROM search_index_outbox").query(Long::class.java).single()

    /** Rows that have failed at least [threshold] times in a row. */
    fun failing(threshold: Int): Long = jdbcClient.sql("SELECT count(*) FROM search_index_outbox WHERE attempts >= :threshold")
        .param("threshold", threshold)
        .query(Long::class.java)
        .single()

    /** Age of the oldest pending change. */
    fun oldestAge(): Duration = jdbcClient
        .sql(
            "SELECT coalesce((extract(epoch FROM clock_timestamp() - min(first_enqueued_at)) * 1000)::bigint, 0) FROM search_index_outbox",
        )
        .query(Long::class.java)
        .single()
        .let { Duration.ofMillis(it).coerceAtLeast(Duration.ZERO) }

    private companion object {
        const val MAX_ERROR_LENGTH = 2000
    }
}

data class OutboxRow(
    val resourceType: ResourceType,
    val resourceId: String,
    val catalogId: String,
    val enqueuedAt: OffsetDateTime,
    val attempts: Int,
)
