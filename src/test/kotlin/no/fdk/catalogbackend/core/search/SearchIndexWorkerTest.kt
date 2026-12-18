package no.fdk.catalogbackend.core.search

import co.elastic.clients.elasticsearch.ElasticsearchClient
import co.elastic.clients.elasticsearch._types.mapping.TypeMapping
import co.elastic.clients.elasticsearch.indices.IndexSettings
import no.fdk.catalogbackend.core.service.CatalogResourceService
import no.fdk.catalogbackend.core.spi.ResourceRegistry
import no.fdk.catalogbackend.testsupport.ElasticsearchTestcontainer
import no.fdk.catalogbackend.testsupport.PostgresTestcontainer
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
import tools.jackson.databind.ObjectMapper
import java.io.StringReader
import java.util.UUID
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

@Tag("integration")
@ActiveProfiles("test")
@SpringBootTest
@WithMockUser
@Import(PostgresTestcontainer::class, ElasticsearchTestcontainer::class)
class SearchIndexWorkerTest(
    @param:Autowired val service: CatalogResourceService,
    @param:Autowired val worker: SearchIndexWorker,
    @param:Autowired val manager: SearchIndexManager,
    @param:Autowired val registry: ResourceRegistry,
    @param:Autowired val client: ElasticsearchClient,
    @param:Autowired val jdbcClient: JdbcClient,
    @param:Autowired val objectMapper: ObjectMapper,
) {
    private val catalogId = "w-${UUID.randomUUID().toString().take(8)}"
    private val alias get() = manager.alias(FAKE_RESOURCE)

    @AfterEach
    fun restore() {
        listOf("fake_resources", "search_index_outbox").forEach { table ->
            jdbcClient.sql("DELETE FROM $table WHERE catalog_id = :catalogId").param("catalogId", catalogId).update()
        }
        if (!manager.isCurrent(FAKE_RESOURCE)) manager.rebuild(FAKE_RESOURCE)
    }

    private fun register(title: String) = service.register(FAKE_RESOURCE, catalogId, mapOf("title" to title)).resource.id

    @Suppress("UNCHECKED_CAST")
    private fun indexedTitle(id: String, index: String = alias): Any? {
        val source = client.get({ it.index(index).id(id) }, Map::class.java).source() as Map<String, Any?>? ?: return null
        return (source["content"] as Map<String, Any?>)["exactTitle"]
    }

    private fun setLastModified(id: String, expression: String) {
        jdbcClient.sql("UPDATE fake_resources SET last_modified = $expression WHERE id = :id").param("id", id).update()
    }

    private data class Pending(val attempts: Int, val lastError: String?)

    private fun pending(id: String): Pending? = jdbcClient
        .sql("SELECT attempts, last_error FROM search_index_outbox WHERE resource_id = :id")
        .param("id", id)
        .query { rs, _ -> Pending(rs.getInt(1), rs.getString(2)) }
        .list()
        .singleOrNull()

    @Test
    fun `a registered resource is indexed and its row removed`() {
        val id = register("Registered")
        assertNull(indexedTitle(id))

        worker.drain()

        assertEquals("Registered", indexedTitle(id))
        assertNull(pending(id))
    }

    @Test
    fun `a change replaces the document`() {
        val id = register("Before")
        worker.drain()

        service.update(FAKE_RESOURCE, catalogId, id, mapOf("title" to "After"))
        worker.drain()

        assertEquals("After", indexedTitle(id))
    }

    @Test
    fun `a deleted resource loses its document`() {
        val id = register("Doomed")
        worker.drain()

        service.delete(FAKE_RESOURCE, catalogId, id)
        worker.drain()

        assertNull(indexedTitle(id))
        assertNull(pending(id))
    }

    @Test
    fun `a change from an instance whose clock lags still replaces the document`() {
        val id = register("Before")
        worker.drain()

        service.update(FAKE_RESOURCE, catalogId, id, mapOf("title" to "After"))
        setLastModified(id, "now() - interval '1 hour'")
        worker.drain()

        assertEquals("After", indexedTitle(id))
    }

    @Test
    fun `a delete removes a document last written by an instance whose clock runs ahead`() {
        val id = register("Ahead")
        setLastModified(id, "now() + interval '1 hour'")
        worker.drain()
        assertEquals("Ahead", indexedTitle(id))

        service.delete(FAKE_RESOURCE, catalogId, id)
        worker.drain()

        assertNull(indexedTitle(id))
    }

    @Test
    fun `changes reach every index of the type, so an index being rebuilt misses none`() {
        val building = SearchIndexLayout.physicalName(alias, "000000000000", 1)
        val mappings = SearchIndexLayout.mappings(registry.searchDefinition(FAKE_RESOURCE).contentMapping)
        client.indices().create { request ->
            request.index(building)
                .aliases(SearchIndexLayout.writeAlias(building)) { it }
                .settings(IndexSettings.of { it.withJson(StringReader(objectMapper.writeValueAsString(SearchIndexLayout.settings))) })
                .mappings(TypeMapping.of { it.withJson(StringReader(objectMapper.writeValueAsString(mappings))) })
        }
        try {
            val id = register("Both")

            worker.drain()

            assertEquals("Both", indexedTitle(id))
            assertEquals("Both", indexedTitle(id, building))
        } finally {
            client.indices().delete { it.index(building) }
        }
    }

    @Test
    fun `without an index the row is kept with its error, and indexed on retry`() {
        client.indices().get { it.index(SearchIndexLayout.physicalPattern(alias)) }.indices().keys
            .forEach { index -> client.indices().delete { it.index(index) } }
        val id = register("Waiting")

        worker.drain()

        val failed = assertNotNull(pending(id))
        assertEquals(1, failed.attempts)
        assertTrue(failed.lastError!!.contains("No search index"), failed.lastError)

        manager.rebuild(FAKE_RESOURCE)
        jdbcClient.sql(
            "UPDATE search_index_outbox SET next_attempt_at = clock_timestamp() WHERE resource_id = :id",
        ).param("id", id).update()
        worker.drain()

        assertNull(pending(id))
        assertEquals("Waiting", indexedTitle(id))
    }

    @Test
    fun `a row of a type that no longer exists is dropped`() {
        val id = UUID.randomUUID().toString()
        jdbcClient.sql(
            """
            INSERT INTO search_index_outbox (resource_type, resource_id, catalog_id, enqueued_at, first_enqueued_at, next_attempt_at)
            VALUES ('GONE', :id, :catalogId, clock_timestamp(), clock_timestamp(), clock_timestamp())
            """.trimIndent(),
        ).param("id", id).param("catalogId", catalogId).update()

        worker.drain()

        assertNull(pending(id))
        assertFalse(registry.resourceTypes.any { it.key == "GONE" })
    }
}
