package no.fdk.catalogbackend.core.search

import no.fdk.catalogbackend.core.model.ResourceType
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.stereotype.Component
import java.time.Duration
import java.util.UUID

@Component
class SearchRebuildLease(private val jdbcClient: JdbcClient) {
    fun tryAcquire(resourceType: ResourceType): Lease? {
        val owner = UUID.randomUUID().toString()
        val acquired = jdbcClient.sql(
            """
            INSERT INTO search_index_rebuild_lease (resource_type, owner, expires_at)
            VALUES (:type, :owner, clock_timestamp() + make_interval(secs => :ttlSeconds))
            ON CONFLICT (resource_type)
            DO UPDATE SET owner = EXCLUDED.owner, expires_at = EXCLUDED.expires_at
            WHERE search_index_rebuild_lease.expires_at < clock_timestamp()
            RETURNING owner
            """.trimIndent(),
        )
            .param("type", resourceType.key)
            .param("owner", owner)
            .param("ttlSeconds", TTL.toSeconds())
            .query(String::class.java)
            .optional()
            .isPresent
        return if (acquired) Lease(resourceType, owner) else null
    }

    fun renew(lease: Lease): Boolean = jdbcClient.sql(
        """
        UPDATE search_index_rebuild_lease SET expires_at = clock_timestamp() + make_interval(secs => :ttlSeconds)
        WHERE resource_type = :type AND owner = :owner
        """.trimIndent(),
    )
        .param("ttlSeconds", TTL.toSeconds())
        .param("type", lease.resourceType.key)
        .param("owner", lease.owner)
        .update() == 1

    fun release(lease: Lease) {
        jdbcClient.sql("DELETE FROM search_index_rebuild_lease WHERE resource_type = :type AND owner = :owner")
            .param("type", lease.resourceType.key)
            .param("owner", lease.owner)
            .update()
    }

    fun <T> withLease(resourceType: ResourceType, block: (Lease) -> T): T? {
        val lease = tryAcquire(resourceType) ?: return null
        return try {
            block(lease)
        } finally {
            release(lease)
        }
    }

    companion object {
        val TTL: Duration = Duration.ofMinutes(2)
    }
}

data class Lease(val resourceType: ResourceType, val owner: String)
