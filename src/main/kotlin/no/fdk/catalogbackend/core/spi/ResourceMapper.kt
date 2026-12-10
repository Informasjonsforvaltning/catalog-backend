package no.fdk.catalogbackend.core.spi

import no.fdk.catalogbackend.core.model.ResourceType

/**
 * Translates between a type's content and the opaque `jsonb` payload core stores on each version. Only the content:
 * core builds the rest of the response (identity, lifecycle state, version number) itself.
 *
 * @param V the type's content, as clients write it and as it appears under `content` in responses
 */
interface ResourceMapper<V : Any> {
    val resourceType: ResourceType

    /** The content class, which core reads a patched `content` into. */
    val valuesClass: Class<V>

    fun toPayload(values: V): Map<String, Any?>

    /** The content stored on a version. */
    fun toValues(payload: Map<String, Any?>?): V

    /** JSON Patch paths that may still change on an archived version, e.g. internal working fields. */
    val mutableAfterArchivePaths: Set<String> get() = emptySet()
}
