package no.fdk.catalogbackend.core.history

import no.fdk.catalogbackend.core.model.HistoryEntry
import no.fdk.catalogbackend.core.model.HistoryPage
import no.fdk.catalogbackend.core.model.HistoryPerson
import no.fdk.catalogbackend.core.model.JsonPatchOperation
import no.fdk.catalogbackend.core.model.PageMeta
import no.fdk.catalogbackend.core.model.ResourceType
import no.fdk.catalogbackend.core.model.SortDirection
import org.springframework.jdbc.core.RowMapper
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.stereotype.Component
import org.springframework.transaction.annotation.Propagation
import org.springframework.transaction.annotation.Transactional
import tools.jackson.databind.ObjectMapper
import tools.jackson.module.kotlin.readValue
import java.time.OffsetDateTime
import java.time.ZoneOffset

/** Plain JDBC access to `resource_history`, ordered by `seq`. */
@Component
class ResourceHistoryStore(private val jdbcClient: JdbcClient, private val objectMapper: ObjectMapper) {
    /** Inserts an entry under the resource's lock, so `seq` follows the order of its changes. */
    @Transactional(propagation = Propagation.MANDATORY)
    fun append(resourceType: ResourceType, entry: HistoryEntry) {
        jdbcClient.sql(
            """
            INSERT INTO resource_history
                (id, resource_type, catalog_id, resource_id, person_id, person_email, person_name, datetime, operations)
            VALUES (:id, :type, :catalogId, :resourceId, :personId, :personEmail, :personName, :datetime, CAST(:operations AS jsonb))
            """.trimIndent(),
        )
            .param("id", entry.id)
            .param("type", resourceType.key)
            .param("catalogId", entry.catalogId)
            .param("resourceId", entry.resourceId)
            .param("personId", entry.person.id)
            .param("personEmail", entry.person.email)
            .param("personName", entry.person.name)
            .param("datetime", entry.datetime.atOffset(ZoneOffset.UTC))
            .param("operations", objectMapper.writeValueAsString(entry.operations))
            .update()
    }

    /** One page of the type's entries in the catalog, or of one resource's when [resourceId] is given. */
    @Transactional(readOnly = true)
    fun page(
        resourceType: ResourceType,
        catalogId: String,
        resourceId: String?,
        page: Int,
        size: Int,
        direction: SortDirection,
    ): HistoryPage {
        val where = "resource_type = :type AND catalog_id = :catalogId" + if (resourceId != null) " AND resource_id = :resourceId" else ""
        val params = buildMap {
            put("type", resourceType.key)
            put("catalogId", catalogId)
            if (resourceId != null) put("resourceId", resourceId)
        }

        val total = jdbcClient.sql("SELECT count(*) FROM resource_history WHERE $where")
            .params(params)
            .query(Long::class.java)
            .single()
        val hits = jdbcClient
            .sql(
                "SELECT $COLUMNS FROM resource_history WHERE $where " +
                    "ORDER BY seq ${direction.name} LIMIT :limit OFFSET :offset",
            )
            .params(params)
            .param("limit", size)
            .param("offset", page.toLong() * size)
            .query(rowMapper)
            .list()

        return HistoryPage(hits, PageMeta(number = page, size = size, totalElements = total, totalPages = (total + size - 1) / size))
    }

    /** The entry, if it belongs to that type, catalog and resource. */
    @Transactional(readOnly = true)
    fun find(resourceType: ResourceType, catalogId: String, resourceId: String, id: String): HistoryEntry? = jdbcClient
        .sql(
            "SELECT $COLUMNS FROM resource_history " +
                "WHERE id = :id AND resource_type = :type AND catalog_id = :catalogId AND resource_id = :resourceId",
        )
        .param("id", id)
        .param("type", resourceType.key)
        .param("catalogId", catalogId)
        .param("resourceId", resourceId)
        .query(rowMapper)
        .optional()
        .orElse(null)

    /** Deletes every entry of one resource. */
    @Transactional(propagation = Propagation.MANDATORY)
    fun deleteForResource(resourceType: ResourceType, catalogId: String, resourceId: String) {
        jdbcClient.sql("DELETE FROM resource_history WHERE resource_type = :type AND catalog_id = :catalogId AND resource_id = :resourceId")
            .param("type", resourceType.key)
            .param("catalogId", catalogId)
            .param("resourceId", resourceId)
            .update()
    }

    private val rowMapper = RowMapper { rs, _ ->
        HistoryEntry(
            id = rs.getString("id"),
            catalogId = rs.getString("catalog_id"),
            resourceId = rs.getString("resource_id"),
            person = HistoryPerson(
                id = rs.getString("person_id"),
                email = rs.getString("person_email"),
                name = rs.getString("person_name"),
            ),
            datetime = rs.getObject("datetime", OffsetDateTime::class.java).toInstant(),
            operations = objectMapper.readValue<List<JsonPatchOperation>>(rs.getString("operations")),
        )
    }

    private companion object {
        const val COLUMNS = "id, catalog_id, resource_id, person_id, person_email, person_name, datetime, operations"
    }
}
