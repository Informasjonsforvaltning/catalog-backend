package no.fdk.catalogbackend.core.model

import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import tools.jackson.module.kotlin.jacksonObjectMapper
import tools.jackson.module.kotlin.readValue
import kotlin.test.assertEquals

@Tag("unit")
class JsonPatchOperationTest {
    private val objectMapper = jacksonObjectMapper()

    private fun json(operation: JsonPatchOperation) = objectMapper.readTree(objectMapper.writeValueAsString(operation))

    @Test
    fun `each operation is written with only the members it takes`() {
        assertEquals(
            objectMapper.readTree("""{"op":"remove","path":"/content/title"}"""),
            json(JsonPatchOperation(OpEnum.REMOVE, "/content/title", value = "ignored", from = "/ignored")),
        )
        assertEquals(
            objectMapper.readTree("""{"op":"move","path":"/content/title","from":"/content/name"}"""),
            json(JsonPatchOperation(OpEnum.MOVE, "/content/title", value = "ignored", from = "/content/name")),
        )
        assertEquals(
            objectMapper.readTree("""{"op":"add","path":"/content/keywords/-","value":{"nb":["a",1]}}"""),
            json(JsonPatchOperation(OpEnum.ADD, "/content/keywords/-", mapOf("nb" to listOf("a", 1)), from = "/ignored")),
        )
    }

    @Test
    fun `a null value is kept on the operations that take one`() {
        listOf(OpEnum.ADD, OpEnum.REPLACE, OpEnum.TEST).forEach { op ->
            assertEquals(
                objectMapper.readTree("""{"op":"${op.value}","path":"/content/title","value":null}"""),
                json(JsonPatchOperation(op, "/content/title")),
            )
        }
    }

    @Test
    fun `an operation reads back as it was written`() {
        val operations = listOf(
            JsonPatchOperation(OpEnum.REPLACE, "/content/title", mapOf("nb" to "Tittel")),
            JsonPatchOperation(OpEnum.REMOVE, "/content/description"),
            JsonPatchOperation(OpEnum.COPY, "/content/name", from = "/content/title"),
        )
        assertEquals(operations, objectMapper.readValue<List<JsonPatchOperation>>(objectMapper.writeValueAsString(operations)))
    }
}
