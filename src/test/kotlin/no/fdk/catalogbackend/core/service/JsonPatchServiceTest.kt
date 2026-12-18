package no.fdk.catalogbackend.core.service

import no.fdk.catalogbackend.core.model.JsonPatchOperation
import no.fdk.catalogbackend.core.model.OpEnum
import no.fdk.catalogbackend.core.model.SemVer
import no.fdk.catalogbackend.exception.BadRequestException
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import tools.jackson.databind.JsonNode
import tools.jackson.module.kotlin.jacksonObjectMapper
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

@Tag("unit")
class JsonPatchServiceTest {
    private val service = JsonPatchService(jacksonObjectMapper())

    private data class Content(val title: String?, val identifier: String? = null, val keywords: List<String> = emptyList())

    private data class Version(val number: SemVer, val archived: Boolean = false)

    private data class Target(val id: String, val version: Version, val content: Content)

    private val original =
        Target(id = "resource-1", version = Version(SemVer(1, 0, 0)), content = Content(title = "Original", keywords = listOf("a")))

    private val allowed = setOf("/content", "/version/number")

    private fun patch(vararg operations: JsonPatchOperation, allowedPaths: Set<String> = allowed): JsonNode =
        service.patch(original, operations.toList(), allowedPaths)

    private fun JsonNode.content(): Content = service.read(this, "/content", Content::class.java)

    @Test
    fun `replace updates an allowed field`() {
        assertEquals("Updated", patch(JsonPatchOperation(OpEnum.REPLACE, "/content/title", "Updated")).content().title)
    }

    @Test
    fun `add appends to a list`() {
        assertEquals(listOf("a", "b"), patch(JsonPatchOperation(OpEnum.ADD, "/content/keywords/-", "b")).content().keywords)
    }

    @Test
    fun `remove clears a nullable field`() {
        assertEquals(null, patch(JsonPatchOperation(OpEnum.REMOVE, "/content/title")).content().title)
    }

    @Test
    fun `replace with null clears a nullable field`() {
        assertEquals(null, patch(JsonPatchOperation(OpEnum.REPLACE, "/content/title", null)).content().title)
    }

    @Test
    fun `a version number is read back from its string form`() {
        val patched = patch(JsonPatchOperation(OpEnum.REPLACE, "/version/number", "2.1.0"))

        assertEquals(SemVer(2, 1, 0), service.read(patched, "/version/number", SemVer::class.java))
    }

    @Test
    fun `a malformed version number is a bad request`() {
        val patched = patch(JsonPatchOperation(OpEnum.REPLACE, "/version/number", "2.1"))

        assertFailsWith<BadRequestException> { service.read(patched, "/version/number", SemVer::class.java) }
    }

    @Test
    fun `paths outside the allow-list are refused with the given message`() {
        val exception = assertFailsWith<BadRequestException> {
            service.patch(original, listOf(JsonPatchOperation(OpEnum.REPLACE, "/id", "hijacked")), allowed) { "Refused: $it" }
        }

        assertEquals("Refused: /id", exception.message)
    }

    @Test
    fun `a sibling of an allowed path is refused`() {
        assertFailsWith<BadRequestException> { patch(JsonPatchOperation(OpEnum.REPLACE, "/version/archived", true)) }
    }

    @Test
    fun `paths that only share a prefix with an allowed path are refused`() {
        assertFailsWith<BadRequestException> { patch(JsonPatchOperation(OpEnum.ADD, "/contentX", "x")) }
    }

    @Test
    fun `an empty allow-list refuses every change`() {
        assertFailsWith<BadRequestException> {
            patch(JsonPatchOperation(OpEnum.ADD, "/content/keywords/-", "b"), allowedPaths = emptySet())
        }
    }

    @Test
    fun `the source of a copy or move is checked as well as its target`() {
        assertFailsWith<BadRequestException> { patch(JsonPatchOperation(OpEnum.COPY, "/content/title", from = "/id")) }
        assertFailsWith<BadRequestException> { patch(JsonPatchOperation(OpEnum.MOVE, "/content/title", from = "/id")) }
    }

    @Test
    fun `content removed by a patch cannot be read back`() {
        val patched = patch(JsonPatchOperation(OpEnum.REMOVE, "/content"))

        assertFailsWith<BadRequestException> { patched.content() }
    }

    @Test
    fun `an empty patch is rejected rather than silently doing nothing`() {
        assertFailsWith<BadRequestException> { service.patch(original, emptyList(), allowed) }
    }

    @Test
    fun `a patch against a missing path fails as a bad request`() {
        assertFailsWith<BadRequestException> { patch(JsonPatchOperation(OpEnum.REPLACE, "/content/nonexistent", "x")) }
    }
}
