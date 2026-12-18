package no.fdk.catalogbackend.core.model

import com.fasterxml.jackson.annotation.JsonValue
import jakarta.validation.constraints.NotBlank
import tools.jackson.core.JsonGenerator
import tools.jackson.databind.SerializationContext
import tools.jackson.databind.ValueSerializer
import tools.jackson.databind.annotation.JsonSerialize

/** A single RFC 6902 operation. Serialised shape matches the spec, so the list can be handed to jakarta.json as-is. */
@JsonSerialize(using = JsonPatchOperationSerializer::class)
data class JsonPatchOperation(val op: OpEnum, @field:NotBlank val path: String, val value: Any? = null, val from: String? = null)

enum class OpEnum(@get:JsonValue val value: String) {
    ADD("add"),
    REMOVE("remove"),
    REPLACE("replace"),
    MOVE("move"),
    COPY("copy"),
    TEST("test"),
}

/** Writes `value` and `from` only for the operations that take them, as RFC 6902 does. */
class JsonPatchOperationSerializer : ValueSerializer<JsonPatchOperation>() {
    override fun serialize(operation: JsonPatchOperation, gen: JsonGenerator, ctxt: SerializationContext) {
        gen.writeStartObject()
        gen.writeStringProperty("op", operation.op.value)
        gen.writeStringProperty("path", operation.path)
        if (operation.op in WITH_VALUE) {
            gen.writeName("value")
            ctxt.writeValue(gen, operation.value)
        }
        if (operation.op in WITH_FROM) gen.writeStringProperty("from", operation.from)
        gen.writeEndObject()
    }

    private companion object {
        val WITH_VALUE = setOf(OpEnum.ADD, OpEnum.REPLACE, OpEnum.TEST)
        val WITH_FROM = setOf(OpEnum.MOVE, OpEnum.COPY)
    }
}
