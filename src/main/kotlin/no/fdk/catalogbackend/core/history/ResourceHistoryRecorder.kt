package no.fdk.catalogbackend.core.history

import jakarta.json.Json
import jakarta.json.JsonObject
import no.fdk.catalogbackend.core.model.HistoryEntry
import no.fdk.catalogbackend.core.model.HistoryPerson
import no.fdk.catalogbackend.core.model.JsonPatchOperation
import no.fdk.catalogbackend.core.model.ResourceType
import no.fdk.catalogbackend.core.persistence.CatalogResourceEntity
import no.fdk.catalogbackend.core.persistence.ResourceVersionEntity
import no.fdk.catalogbackend.core.spi.ResourceRegistry
import no.fdk.catalogbackend.exception.UnidentifiedUserException
import no.fdk.catalogbackend.security.currentUser
import org.springframework.stereotype.Component
import org.springframework.transaction.annotation.Propagation
import org.springframework.transaction.annotation.Transactional
import tools.jackson.databind.JsonNode
import tools.jackson.databind.ObjectMapper
import tools.jackson.databind.node.ArrayNode
import tools.jackson.databind.node.ObjectNode
import tools.jackson.module.kotlin.readValue
import java.io.StringReader
import java.time.Instant
import java.util.UUID

/** A version's number and content as history diffs them, with nulls dropped. */
@JvmInline
value class HistorySnapshot(val document: JsonObject)

/** Writes a resource's history entries, in the transaction of the change. */
@Component
class ResourceHistoryRecorder(
    private val registry: ResourceRegistry,
    private val store: ResourceHistoryStore,
    private val objectMapper: ObjectMapper,
) {
    /** The version's number and content as the type's mapper reads them, taken before the change touches the entity. */
    fun snapshot(resourceType: ResourceType, version: ResourceVersionEntity): HistorySnapshot {
        val document = objectMapper.createObjectNode().apply {
            putObject(VERSION).put(NUMBER, version.version.toString())
            set(CONTENT, objectMapper.valueToTree<JsonNode>(registry.mapper(resourceType).toValues(version.data)))
        }
        return HistorySnapshot(document.withoutNulls().toJakarta())
    }

    /** Appends the diff from [before] (null for a new resource) to [after] by the current user, unless the diff is empty. */
    @Transactional(propagation = Propagation.MANDATORY)
    fun record(
        resourceType: ResourceType,
        resource: CatalogResourceEntity,
        before: HistorySnapshot?,
        after: HistorySnapshot,
        datetime: Instant,
    ) {
        val operations = diff(before?.document ?: EMPTY, after.document)
        if (operations.isEmpty()) return

        store.append(
            resourceType,
            HistoryEntry(
                id = UUID.randomUUID().toString(),
                catalogId = resource.catalogId,
                resourceId = resource.id,
                person = currentPerson(),
                datetime = datetime,
                operations = operations,
            ),
        )
    }

    /** Deletes the resource's whole history, with the resource. */
    @Transactional(propagation = Propagation.MANDATORY)
    fun deleteAll(resourceType: ResourceType, resource: CatalogResourceEntity) =
        store.deleteForResource(resourceType, resource.catalogId, resource.id)

    private fun diff(before: JsonObject, after: JsonObject): List<JsonPatchOperation> =
        objectMapper.readValue(Json.createDiff(before, after).toString())

    private fun currentPerson(): HistoryPerson =
        currentUser()?.let { HistoryPerson(id = it.id, email = it.email, name = it.name) } ?: noUser()

    private fun noUser(): Nothing =
        throw UnidentifiedUserException("A change must be made by an identified user, so its history names them")

    private fun JsonNode.withoutNulls(): JsonNode = when (this) {
        is ObjectNode -> objectMapper.createObjectNode().also { copy ->
            properties().filterNot { it.value.isNull }.forEach { (name, value) -> copy.set(name, value.withoutNulls()) }
        }

        is ArrayNode -> objectMapper.createArrayNode().also { copy -> forEach { copy.add(it.withoutNulls()) } }

        else -> this
    }

    private fun JsonNode.toJakarta(): JsonObject = Json.createReader(StringReader(objectMapper.writeValueAsString(this))).readObject()

    private companion object {
        const val VERSION = "version"
        const val NUMBER = "number"
        const val CONTENT = "content"
        val EMPTY: JsonObject = Json.createObjectBuilder()
            .add(VERSION, Json.createObjectBuilder())
            .add(CONTENT, Json.createObjectBuilder())
            .build()
    }
}
