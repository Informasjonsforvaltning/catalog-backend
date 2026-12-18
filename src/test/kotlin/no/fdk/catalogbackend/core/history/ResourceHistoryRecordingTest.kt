package no.fdk.catalogbackend.core.history

import jakarta.json.Json
import jakarta.json.JsonObject
import no.fdk.catalogbackend.core.model.HistoryEntry
import no.fdk.catalogbackend.core.model.HistoryPerson
import no.fdk.catalogbackend.core.model.JsonPatchOperation
import no.fdk.catalogbackend.core.model.OpEnum
import no.fdk.catalogbackend.core.model.ResourceType
import no.fdk.catalogbackend.core.model.SemVer
import no.fdk.catalogbackend.core.model.SortDirection
import no.fdk.catalogbackend.core.publication.PublicationService
import no.fdk.catalogbackend.core.service.CatalogResourceService
import no.fdk.catalogbackend.core.service.VersionChange
import no.fdk.catalogbackend.core.web.CatalogResourceOperations
import no.fdk.catalogbackend.exception.UnidentifiedUserException
import no.fdk.catalogbackend.testsupport.ElasticsearchTestcontainer
import no.fdk.catalogbackend.testsupport.PostgresTestcontainer
import no.fdk.catalogbackend.testsupport.TEST_USER_EMAIL
import no.fdk.catalogbackend.testsupport.TEST_USER_ID
import no.fdk.catalogbackend.testsupport.TEST_USER_NAME
import no.fdk.catalogbackend.testsupport.asUser
import no.fdk.catalogbackend.testsupport.fake.ARCHIVING_FAKE_RESOURCE
import no.fdk.catalogbackend.testsupport.fake.ArchivingFakeResourceMapper
import no.fdk.catalogbackend.testsupport.fake.FAKE_RESOURCE
import no.fdk.catalogbackend.testsupport.jwtAuthentication
import no.fdk.catalogbackend.testsupport.startMockServer
import no.fdk.catalogbackend.testsupport.stopMockServer
import no.fdk.catalogbackend.testsupport.update
import org.junit.jupiter.api.AfterAll
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.context.annotation.Import
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken
import org.springframework.test.context.ActiveProfiles
import tools.jackson.databind.ObjectMapper
import java.io.StringReader
import java.util.UUID
import java.util.concurrent.CompletableFuture
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

@Tag("integration")
@ActiveProfiles("test")
@SpringBootTest
@Import(PostgresTestcontainer::class, ElasticsearchTestcontainer::class)
class ResourceHistoryRecordingTest(
    @param:Autowired val service: CatalogResourceService,
    @param:Autowired val publicationService: PublicationService,
    @param:Autowired val resourceOperations: CatalogResourceOperations,
    @param:Autowired val archivingMapper: ArchivingFakeResourceMapper,
    @param:Autowired val store: ResourceHistoryStore,
    @param:Autowired val recorder: ResourceHistoryRecorder,
    @param:Autowired val objectMapper: ObjectMapper,
    @param:Autowired val jdbcClient: JdbcClient,
) {
    companion object {
        @JvmStatic
        @BeforeAll
        fun setup() = startMockServer()

        @JvmStatic
        @AfterAll
        fun teardown() = stopMockServer()

        val EMPTY_SNAPSHOT: JsonObject = Json.createObjectBuilder()
            .add("version", Json.createObjectBuilder())
            .add("content", Json.createObjectBuilder())
            .build()
    }

    private val catalogId = "r-${UUID.randomUUID().toString().take(8)}"

    @AfterEach
    fun deleteCatalog() {
        listOf("fake_resources", "archiving_fake_resources", "resource_history", "search_index_outbox").forEach { table ->
            jdbcClient.sql("DELETE FROM $table WHERE catalog_id = :catalogId").param("catalogId", catalogId).update()
        }
    }

    private fun history(resourceType: ResourceType, id: String): List<HistoryEntry> =
        store.page(resourceType, catalogId, id, page = 0, size = 100, direction = SortDirection.ASC).hits

    private fun operations(resourceType: ResourceType, id: String) = history(resourceType, id).map { it.operations }

    private fun register(resourceType: ResourceType = FAKE_RESOURCE, payload: Map<String, Any?> = mapOf("title" to "Title")) =
        asUser { service.register(resourceType, catalogId, payload).resource.id }

    private fun op(op: OpEnum, path: String, value: Any? = null) = JsonPatchOperation(op, path, value)

    @Test
    fun `register records the version number and every content field that has a value`() {
        val id = register(payload = mapOf("title" to "Title", "description" to null))

        val entry = history(FAKE_RESOURCE, id).single()
        assertEquals(
            listOf(op(OpEnum.ADD, "/version/number", "0.1.0"), op(OpEnum.ADD, "/content/title", "Title")),
            entry.operations,
        )
        assertEquals(HistoryPerson(TEST_USER_ID, TEST_USER_EMAIL, TEST_USER_NAME), entry.person)
        assertEquals(catalogId, entry.catalogId)
        assertEquals(id, entry.resourceId)
    }

    @Test
    fun `an update records what changed, and nothing when nothing did`() {
        val id = register(payload = mapOf("title" to "Title", "description" to "Description"))

        asUser {
            service.update(FAKE_RESOURCE, catalogId, id, mapOf("title" to "Changed", "internalNote" to "Note"))
            service.update(FAKE_RESOURCE, catalogId, id, mapOf("title" to "Changed", "internalNote" to "Note"))
            service.update(FAKE_RESOURCE, catalogId, id, mapOf("title" to "Changed", "internalNote" to "Note"), SemVer(0, 2, 0))
        }

        assertEquals(
            listOf(
                listOf(
                    op(OpEnum.REPLACE, "/content/title", "Changed"),
                    op(OpEnum.REMOVE, "/content/description"),
                    op(OpEnum.ADD, "/content/internalNote", "Note"),
                ).sortedBy { it.path },
                listOf(op(OpEnum.REPLACE, "/version/number", "0.2.0")),
            ),
            operations(FAKE_RESOURCE, id).drop(1).map { ops -> ops.sortedBy { it.path } },
        )
    }

    @Test
    fun `changes to one resource run in turn, so its history replays to the stored version`() {
        val id = register()
        val firstHoldsLock = CountDownLatch(1)
        val releaseFirst = CountDownLatch(1)
        val secondEntered = CountDownLatch(1)
        val executor = Executors.newFixedThreadPool(2)
        try {
            val first = CompletableFuture.runAsync({
                asUser {
                    service.update(FAKE_RESOURCE, catalogId, id) {
                        firstHoldsLock.countDown()
                        releaseFirst.await(10, TimeUnit.SECONDS)
                        VersionChange(mapOf("title" to "First"))
                    }
                }
            }, executor)
            assertTrue(firstHoldsLock.await(10, TimeUnit.SECONDS))

            val second = CompletableFuture.supplyAsync({
                asUser {
                    var seen: Any? = null
                    service.update(FAKE_RESOURCE, catalogId, id) { current ->
                        secondEntered.countDown()
                        seen = current.version.data?.get("title")
                        VersionChange(mapOf("title" to "$seen, then second"))
                    }
                    seen
                }
            }, executor)

            assertFalse(secondEntered.await(500, TimeUnit.MILLISECONDS), "the second change ran while the first held the resource")
            releaseFirst.countDown()
            first.get(10, TimeUnit.SECONDS)
            assertEquals("First", second.get(10, TimeUnit.SECONDS))
        } finally {
            releaseFirst.countDown()
            executor.shutdownNow()
        }

        val entries = history(FAKE_RESOURCE, id)
        val replayed = entries.fold(EMPTY_SNAPSHOT) { document, entry -> Json.createPatch(entry.operations.toJakarta()).apply(document) }
        assertEquals(3, entries.size)
        assertEquals(recorder.snapshot(FAKE_RESOURCE, service.findCurrent(FAKE_RESOURCE, catalogId, id).version).document, replayed)
    }

    private fun List<JsonPatchOperation>.toJakarta() = Json.createReader(StringReader(objectMapper.writeValueAsString(this))).readArray()

    @Test
    fun `a new version records its number against the archived version it copies`() {
        val id = register(ARCHIVING_FAKE_RESOURCE)

        asUser {
            service.archive(ARCHIVING_FAKE_RESOURCE, catalogId, id)
            service.createVersion(ARCHIVING_FAKE_RESOURCE, catalogId, id)
        }

        assertEquals(listOf(op(OpEnum.REPLACE, "/version/number", "0.1.1")), operations(ARCHIVING_FAKE_RESOURCE, id).last())
        assertEquals(2, history(ARCHIVING_FAKE_RESOURCE, id).size, "archiving itself is not recorded")
    }

    @Test
    fun `deleting a version records the way back to the version that is current again`() {
        val id = register(ARCHIVING_FAKE_RESOURCE)
        val next = asUser {
            service.archive(ARCHIVING_FAKE_RESOURCE, catalogId, id)
            service.createVersion(ARCHIVING_FAKE_RESOURCE, catalogId, id).version.id.also {
                service.update(ARCHIVING_FAKE_RESOURCE, catalogId, id, mapOf("title" to "Next", "description" to "New"))
            }
        }

        asUser { service.deleteVersion(ARCHIVING_FAKE_RESOURCE, catalogId, id, next) }

        assertEquals(
            listOf(
                op(OpEnum.REMOVE, "/content/description"),
                op(OpEnum.REPLACE, "/content/title", "Title"),
                op(OpEnum.REPLACE, "/version/number", "0.1.0"),
            ),
            operations(ARCHIVING_FAKE_RESOURCE, id).last().sortedBy { it.path },
        )
    }

    @Test
    fun `publishing records a renumbered version, but never the published or archived state`() {
        val archiving = register(ARCHIVING_FAKE_RESOURCE)
        val plain = register(FAKE_RESOURCE)

        asUser {
            publicationService.publish(ARCHIVING_FAKE_RESOURCE, catalogId, archiving)
            publicationService.unpublish(ARCHIVING_FAKE_RESOURCE, catalogId, archiving)
            publicationService.publish(FAKE_RESOURCE, catalogId, plain)
            publicationService.unpublish(FAKE_RESOURCE, catalogId, plain)
        }

        assertEquals(
            listOf(op(OpEnum.REPLACE, "/version/number", "1.0.0")),
            operations(ARCHIVING_FAKE_RESOURCE, archiving).drop(1).single(),
        )
        assertEquals(1, history(FAKE_RESOURCE, plain).size)
    }

    @Test
    fun `a patch to an archived version records the working field it changed`() {
        val id = register(ARCHIVING_FAKE_RESOURCE)
        val note = op(OpEnum.ADD, "/content/internalNote", "Checked")

        asUser {
            service.archive(ARCHIVING_FAKE_RESOURCE, catalogId, id)
            resourceOperations.patch(ARCHIVING_FAKE_RESOURCE, catalogId, id, listOf(note), archivingMapper)
        }

        assertEquals(2, history(ARCHIVING_FAKE_RESOURCE, id).size)
        assertEquals(listOf(note), operations(ARCHIVING_FAKE_RESOURCE, id).last())
    }

    @Test
    fun `publishing a version archived before records nothing, as it keeps its number`() {
        val id = register(ARCHIVING_FAKE_RESOURCE)

        asUser {
            service.archive(ARCHIVING_FAKE_RESOURCE, catalogId, id)
            publicationService.publish(ARCHIVING_FAKE_RESOURCE, catalogId, id)
        }

        assertEquals(1, history(ARCHIVING_FAKE_RESOURCE, id).size)
    }

    @Test
    fun `deleting a resource deletes its history`() {
        val deleted = register()
        val kept = register()

        asUser { service.delete(FAKE_RESOURCE, catalogId, deleted) }

        assertEquals(emptyList(), history(FAKE_RESOURCE, deleted))
        assertEquals(1, history(FAKE_RESOURCE, kept).size)
    }

    @Test
    fun `the person is the token's user, its subject without a user name, or the name of another authentication`() {
        val bySubject = asUser(jwtAuthentication(mapOf("sub" to "service-account"))) {
            service.register(FAKE_RESOURCE, catalogId, mapOf("title" to "Title")).resource.id
        }
        val byName = asUser(UsernamePasswordAuthenticationToken.authenticated("someone", null, emptyList())) {
            service.register(FAKE_RESOURCE, catalogId, mapOf("title" to "Title")).resource.id
        }

        assertEquals(HistoryPerson("service-account", null, null), history(FAKE_RESOURCE, bySubject).single().person)
        assertEquals(HistoryPerson("someone", null, null), history(FAKE_RESOURCE, byName).single().person)
    }

    @Test
    fun `a change without an authenticated user fails and leaves nothing behind`() {
        assertThrows<UnidentifiedUserException> { service.register(FAKE_RESOURCE, catalogId, mapOf("title" to "Title")) }

        assertTrue(service.findAll(FAKE_RESOURCE, catalogId).isEmpty())
        assertEquals(0, store.page(FAKE_RESOURCE, catalogId, null, page = 0, size = 1, direction = SortDirection.DESC).page.totalElements)
    }
}
