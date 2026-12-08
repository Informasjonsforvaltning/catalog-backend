package no.fdk.catalogbackend.core.service

import jakarta.json.Json
import no.fdk.catalogbackend.core.model.JsonPatchOperation
import no.fdk.catalogbackend.exception.BadRequestException
import org.springframework.stereotype.Service
import tools.jackson.databind.ObjectMapper
import java.io.StringReader

@Service
class JsonPatchService(private val objectMapper: ObjectMapper) {
    /**
     * Applies [operations] to [original]. When [allowedPaths] is given, every operation must stay within
     * those paths (used for archived versions, where only a few fields may still change).
     */
    fun <T : Any> patch(original: T, operations: List<JsonPatchOperation>, clazz: Class<T>, allowedPaths: Set<String>? = null): T {
        if (operations.isEmpty()) throw BadRequestException("Patch document is empty.")

        rejectImmutablePaths(operations)
        if (allowedPaths != null) rejectPathsOutside(operations, allowedPaths)

        return try {
            val patch = Json.createReader(StringReader(objectMapper.writeValueAsString(operations))).readArray()
            val target = Json.createReader(StringReader(objectMapper.writeValueAsString(original))).readObject()

            objectMapper.readValue(Json.createPatch(patch).apply(target).toString(), clazz)
        } catch (ex: Exception) {
            throw BadRequestException("Failed to apply patch: ${ex.message}")
        }
    }

    private fun rejectImmutablePaths(operations: List<JsonPatchOperation>) {
        val violations = operations
            .flatMap { listOfNotNull(it.path, it.from) }
            .filter { path -> IMMUTABLE_PATHS.any { path == it || path.startsWith("$it/") } }
            .distinct()

        if (violations.isNotEmpty()) {
            throw BadRequestException("Patch operations on immutable path(s) ${violations.joinToString()} are not allowed.")
        }
    }

    private fun rejectPathsOutside(operations: List<JsonPatchOperation>, allowedPaths: Set<String>) {
        val violations = operations
            .flatMap { listOfNotNull(it.path, it.from) }
            .filterNot { path -> allowedPaths.any { path == it || path.startsWith("$it/") } }
            .distinct()

        if (violations.isNotEmpty()) {
            throw BadRequestException("Path(s) ${violations.joinToString()} cannot be changed on an archived version.")
        }
    }

    companion object {
        val IMMUTABLE_PATHS = setOf("/id", "/catalogId", "/created", "/lastModified", "/published", "/publishedDate", "/uri", "/archived")
    }
}

inline fun <reified T : Any> JsonPatchService.patch(original: T, operations: List<JsonPatchOperation>): T =
    patch(original, operations, T::class.java)
