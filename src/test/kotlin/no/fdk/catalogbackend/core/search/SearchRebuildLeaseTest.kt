package no.fdk.catalogbackend.core.search

import no.fdk.catalogbackend.core.model.ResourceType
import no.fdk.catalogbackend.testsupport.ElasticsearchTestcontainer
import no.fdk.catalogbackend.testsupport.PostgresTestcontainer
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.context.annotation.Import
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.test.context.ActiveProfiles
import java.util.UUID
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

@Tag("integration")
@ActiveProfiles("test")
@SpringBootTest
@Import(PostgresTestcontainer::class, ElasticsearchTestcontainer::class)
class SearchRebuildLeaseTest(@param:Autowired val leases: SearchRebuildLease, @param:Autowired val jdbcClient: JdbcClient) {
    private val type = ResourceType("LEASE_${UUID.randomUUID().toString().take(8)}")

    @AfterEach
    fun cleanUp() {
        jdbcClient.sql("DELETE FROM search_index_rebuild_lease WHERE resource_type = :type").param("type", type.key).update()
    }

    @Test
    fun `a held lease cannot be taken until it is released`() {
        val lease = assertNotNull(leases.tryAcquire(type))

        assertNull(leases.tryAcquire(type))

        leases.release(lease)
        assertNotNull(leases.tryAcquire(type))
    }

    @Test
    fun `an expired lease can be taken over, and its old owner can no longer renew it`() {
        val stale = assertNotNull(leases.tryAcquire(type))
        jdbcClient.sql(
            "UPDATE search_index_rebuild_lease SET expires_at = clock_timestamp() - interval '1 second' WHERE resource_type = :type",
        )
            .param("type", type.key)
            .update()

        val taken = assertNotNull(leases.tryAcquire(type))

        assertFalse(leases.renew(stale))
        assertTrue(leases.renew(taken))
    }

    @Test
    fun `only the owner releases a lease`() {
        val lease = assertNotNull(leases.tryAcquire(type))

        leases.release(lease.copy(owner = "someone-else"))
        assertNull(leases.tryAcquire(type))

        leases.release(lease)
        assertNotNull(leases.tryAcquire(type))
    }
}
