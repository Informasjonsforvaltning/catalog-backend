package no.fdk.catalogbackend.core.service

import jakarta.json.Json
import no.fdk.catalogbackend.core.model.JsonPatchOperation
import no.fdk.catalogbackend.exception.BadRequestException
import org.springframework.stereotype.Service
import tools.jackson.databind.JsonNode
import tools.jackson.databind.ObjectMapper
import java.io.StringReader

@Service
class JsonPatchService(private val objectMapper: ObjectMapper) {
    /**
     * Applies [operations] to the JSON form of [original] and returns the result as a tree.
     * Every operations `path` and `from` must lie within [allowedPaths].
     */
    fun patch(
        original: Any,
        operations: List<JsonPatchOperation>,
        allowedPaths: Set<String>,
        refusal: (String) -> String = { "Path(s) $it cannot be changed." },
    ): JsonNode {
        if (operations.isEmpty()) throw BadRequestException("Patch document is empty.")

        val violations = operations
            .flatMap { listOfNotNull(it.path, it.from) }
            .filterNot { path -> allowedPaths.any { path == it || path.startsWith("$it/") } }
            .distinct()
        if (violations.isNotEmpty()) throw BadRequestException(refusal(violations.joinToString()))

        return try {
            val patch = Json.createReader(StringReader(objectMapper.writeValueAsString(operations))).readArray()
            val target = Json.createReader(StringReader(objectMapper.writeValueAsString(original))).readObject()

            objectMapper.readTree(Json.createPatch(patch).apply(target).toString())
        } catch (ex: Exception) {
            throw BadRequestException("Failed to apply patch: ${ex.message}")
        }
    }

    /** Reads the node at [pointer] in a patched tree into [clazz]. */
    fun <T : Any> read(patched: JsonNode, pointer: String, clazz: Class<T>): T {
        val node = patched.at(pointer)
        if (node.isMissingNode || node.isNull) throw BadRequestException("Patch must leave $pointer in place.")
        return try {
            objectMapper.treeToValue(node, clazz)
        } catch (ex: Exception) {
            throw BadRequestException("Invalid value at $pointer: ${ex.message}")
        }
    }
}
