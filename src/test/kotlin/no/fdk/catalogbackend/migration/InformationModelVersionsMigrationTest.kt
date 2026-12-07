package no.fdk.catalogbackend.migration

import org.flywaydb.core.Flyway
import org.junit.jupiter.api.AfterAll
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.TestInstance
import org.testcontainers.postgresql.PostgreSQLContainer
import java.sql.Connection
import java.sql.DriverManager
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

/**
 * Seeds information models at V1, migrates to the latest version, and checks that V2 moved their content
 * into one version each and V3 dropped the identity table's content column.
 * Runs against its own container so the Spring test database is never migrated partially.
 */
@Tag("integration")
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class InformationModelVersionsMigrationTest {
    private val postgres = PostgreSQLContainer("postgres:16")

    @BeforeAll
    fun migrate() {
        postgres.start()
        flyway("1").migrate()
        connection().use { conn ->
            conn.createStatement().use {
                it.executeUpdate(
                    """
                    INSERT INTO information_models (id, catalog_id, published, published_date, created, last_modified, uri, data) VALUES
                      ('published', '910244132', TRUE, '2026-01-02T00:00:00Z', '2026-01-01T00:00:00Z', '2026-01-03T00:00:00Z',
                       'http://example.com/information-models/published',
                       '{"title": {"nb": "Publisert"}, "version": {"major": 1, "minor": 2, "patch": 3}}'),
                      ('draft', '910244132', FALSE, NULL, '2026-01-01T00:00:00Z', NULL,
                       'http://example.com/information-models/draft', '{"title": {"nb": "Utkast"}}'),
                      ('withdrawn', '910244132', FALSE, '2026-01-02T00:00:00Z', '2026-01-01T00:00:00Z', NULL,
                       'http://example.com/information-models/withdrawn', '{"version": null}'),
                      ('empty', '123456789', FALSE, NULL, '2026-01-01T00:00:00Z', NULL, NULL, NULL)
                    """.trimIndent(),
                )
            }
        }
        flyway("latest").migrate()
    }

    @AfterAll
    fun stop() = postgres.stop()

    private fun flyway(target: String) = Flyway.configure()
        .dataSource(postgres.jdbcUrl, postgres.username, postgres.password)
        .locations("classpath:db/migration")
        .target(target)
        .load()

    private fun connection(): Connection = DriverManager.getConnection(postgres.jdbcUrl, postgres.username, postgres.password)

    private data class Row(
        val versionId: String,
        val catalogId: String,
        val version: String,
        val published: Boolean,
        val publishedDate: String?,
        val created: String,
        val title: String?,
        val hasVersionKey: Boolean,
        val pointer: String?,
    )

    private fun row(resourceId: String): Row = connection().use { conn ->
        conn.prepareStatement(
            """
            SELECT v.id, v.catalog_id, v.version_major || '.' || v.version_minor || '.' || v.version_patch AS version,
                   v.published, v.published_date::text, v.created::text, v.data -> 'title' ->> 'nb' AS title,
                   (v.data -> 'version') IS NOT NULL AS has_version_key, m.latest_published_version_id
            FROM information_model_versions v JOIN information_models m ON m.id = v.resource_id
            WHERE v.resource_id = ?
            """.trimIndent(),
        ).use { stmt ->
            stmt.setString(1, resourceId)
            stmt.executeQuery().use { rs ->
                val rows = mutableListOf<Row>()
                while (rs.next()) {
                    rows += Row(
                        versionId = rs.getString(1),
                        catalogId = rs.getString(2),
                        version = rs.getString(3),
                        published = rs.getBoolean(4),
                        publishedDate = rs.getString(5),
                        created = rs.getString(6),
                        title = rs.getString(7),
                        hasVersionKey = rs.getBoolean(8),
                        pointer = rs.getString(9),
                    )
                }
                rows.single()
            }
        }
    }

    @Test
    fun `a published model becomes a published version that the pointer names`() {
        val row = row("published")

        assertEquals("1.2.3", row.version)
        assertEquals(true, row.published)
        assertNotNull(row.publishedDate)
        assertEquals(row.versionId, row.pointer)
        assertEquals("Publisert", row.title)
        assertEquals(false, row.hasVersionKey)
        assertEquals("910244132", row.catalogId)
    }

    @Test
    fun `a never published model becomes an unpublished version 0_1_0 without a pointer`() {
        val row = row("draft")

        assertEquals("0.1.0", row.version)
        assertEquals(false, row.published)
        assertNull(row.publishedDate)
        assertNull(row.pointer)
        assertEquals("Utkast", row.title)
    }

    @Test
    fun `a withdrawn model keeps its once-published version and pointer`() {
        val row = row("withdrawn")

        assertEquals("0.1.0", row.version)
        assertEquals(true, row.published)
        assertEquals(row.versionId, row.pointer)
        assertEquals(false, row.hasVersionKey)
    }

    @Test
    fun `a model with no payload gets an empty one`() {
        val row = row("empty")

        assertEquals("0.1.0", row.version)
        assertNull(row.title)
        assertEquals("123456789", row.catalogId)
    }

    @Test
    fun `every model has exactly one version`() {
        connection().use { conn ->
            conn.createStatement().use { stmt ->
                stmt.executeQuery("SELECT count(*) FROM information_model_versions").use { rs ->
                    rs.next()
                    assertEquals(4, rs.getInt(1))
                }
            }
        }
    }

    @Test
    fun `the identity table no longer has a content column`() {
        connection().use { conn ->
            conn.metaData.getColumns(null, null, "information_models", "data").use { rs ->
                assertEquals(false, rs.next())
            }
        }
    }
}
