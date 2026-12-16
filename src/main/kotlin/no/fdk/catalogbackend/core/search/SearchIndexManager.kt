package no.fdk.catalogbackend.core.search

import co.elastic.clients.elasticsearch.ElasticsearchClient
import co.elastic.clients.elasticsearch._types.VersionType
import co.elastic.clients.elasticsearch._types.mapping.TypeMapping
import co.elastic.clients.elasticsearch.core.bulk.BulkOperation
import co.elastic.clients.elasticsearch.indices.IndexSettings
import no.fdk.catalogbackend.core.model.ResourceType
import no.fdk.catalogbackend.core.persistence.CatalogResourceEntity
import no.fdk.catalogbackend.core.persistence.ResourceVersionEntity
import no.fdk.catalogbackend.core.spi.ResourceRegistry
import org.slf4j.LoggerFactory
import org.springframework.jdbc.core.ConnectionCallback
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.stereotype.Component
import tools.jackson.databind.ObjectMapper
import java.io.StringReader
import java.sql.Connection
import java.util.concurrent.atomic.AtomicLong

/**
 * Creates, fills and swaps the physical indices, see [SearchIndexLayout].
 *
 * A rebuild fills a new index from Postgres while searches still read the old one,
 * then moves the alias in one atomic step and deletes every other index of the type.
 */
@Component
class SearchIndexManager(
    private val client: ElasticsearchClient,
    private val registry: ResourceRegistry,
    private val documentFactory: SearchDocumentFactory,
    private val queue: SearchIndexQueue,
    private val properties: SearchProperties,
    private val jdbcTemplate: JdbcTemplate,
    private val objectMapper: ObjectMapper,
) {
    fun alias(resourceType: ResourceType): String =
        SearchIndexLayout.alias(properties.indexPrefix, registry.metadata(resourceType).pathSegment)

    fun hash(resourceType: ResourceType): String = SearchIndexLayout.hash(SearchIndexLayout.settings, mappings(resourceType))

    /** The physical indices an alias points at. */
    fun aliasTargets(resourceType: ResourceType): Set<String> = aliasTargets(alias(resourceType))

    /** Whether the alias points at exactly one index, built from the current settings and mappings. */
    fun isCurrent(resourceType: ResourceType): Boolean {
        val targets = aliasTargets(resourceType)
        return targets.size == 1 && SearchIndexLayout.isOfHash(targets.single(), alias(resourceType), hash(resourceType))
    }

    fun writeTargets(resourceType: ResourceType): List<String> = physicalIndices(alias(resourceType))
        .mapNotNull { (index, state) -> SearchIndexLayout.writeAlias(index).takeIf { it in state.aliases() } }
        .sorted()

    /** Builds a new index of every resource of the type and moves the alias to it. */
    fun rebuild(resourceType: ResourceType): Boolean = withLock(resourceType) { rebuildLocked(resourceType) } ?: false

    /** Builds the type's index unless it has one, false while another instance holds the lock. */
    fun createIfMissing(resourceType: ResourceType): Boolean = withLock(resourceType) {
        if (aliasTargets(resourceType).isEmpty()) rebuildLocked(resourceType)
        true
    } ?: false

    /**
     * A bulk operation indexing the resource with its current version into [index].
     * [documentVersion] comes from [SearchIndexQueue.nextVersion], taken before the state was read.
     */
    fun indexOperation(
        index: String,
        resourceType: ResourceType,
        resource: CatalogResourceEntity,
        version: ResourceVersionEntity,
        documentVersion: Long,
    ): BulkOperation = BulkOperation.of { operation ->
        operation.index { indexing ->
            indexing.index(index)
                .id(resource.id)
                .version(documentVersion)
                .versionType(VersionType.External)
                .document(documentFactory.document(resourceType, resource, version))
        }
    }

    fun deleteOperation(index: String, resourceId: String, documentVersion: Long): BulkOperation = BulkOperation.of { operation ->
        operation.delete { deletion ->
            deletion.index(index)
                .id(resourceId)
                .version(documentVersion)
                .versionType(VersionType.External)
        }
    }

    /** Runs [operations], a version conflict means a newer state is already indexed. */
    fun bulk(operations: List<BulkOperation>, requireAlias: Boolean = false): Map<String, String> {
        if (operations.isEmpty()) return emptyMap()
        val response = client.bulk { it.operations(operations).requireAlias(requireAlias) }
        if (!response.errors()) return emptyMap()
        return response.items()
            .filter { item ->
                val error = item.error() ?: return@filter false
                item.status() != VERSION_CONFLICT && !(requireAlias && error.type() == INDEX_NOT_FOUND)
            }
            .associate { item -> (item.id() ?: "") to (item.error()?.reason() ?: item.error()?.type() ?: "unknown error") }
    }

    private val lastSuffix = AtomicLong()

    private fun nextSuffix(): Long = lastSuffix.updateAndGet { maxOf(it + 1, System.currentTimeMillis()) }

    fun lockKey(resourceType: ResourceType): Pair<Int, Int> = LOCK_NAMESPACE to resourceType.key.hashCode()

    private fun rebuildLocked(resourceType: ResourceType): Boolean {
        val alias = alias(resourceType)
        val mappings = mappings(resourceType)
        val name = SearchIndexLayout.physicalName(
            alias,
            SearchIndexLayout.hash(SearchIndexLayout.settings, mappings),
            nextSuffix(),
        )

        createIndex(name, mappings)
        try {
            val count = load(resourceType, name)
            client.indices().refresh { it.index(name) }
            moveAlias(alias, name)
            logger.info("Search index {} now serves {} with {} resource(s)", name, alias, count)
        } catch (e: Exception) {
            runCatching { client.indices().delete { it.index(name) } }
            throw e
        }
        deleteAllBut(alias, name)
        return true
    }

    private fun createIndex(name: String, mappings: Map<String, Any>) {
        client.indices().create { request ->
            request.index(name)
                .aliases(SearchIndexLayout.writeAlias(name)) { it }
                .settings(IndexSettings.of { it.withJson(StringReader(objectMapper.writeValueAsString(SearchIndexLayout.settings))) })
                .mappings(TypeMapping.of { it.withJson(StringReader(objectMapper.writeValueAsString(mappings))) })
        }
    }

    /** Indexes every resource of the type into [index], a page at a time. */
    private fun load(resourceType: ResourceType, index: String): Int {
        val store = registry.store(resourceType)
        val versionStore = registry.versionStore(resourceType)
        var lastId: String? = null
        var total = 0
        do {
            val documentVersion = queue.nextVersion()
            val resources = store.findPageAfter(lastId, PAGE_SIZE)
            lastId = resources.lastOrNull()?.id
            val versions = versionStore.findCurrentVersions(resources.map { it.id })
            val operations = resources.mapNotNull { resource ->
                versions[resource.id]?.let { indexOperation(index, resourceType, resource, it, documentVersion) }
            }
            val failures = bulk(operations)
            check(failures.isEmpty()) { "Indexing failed for ${failures.size} resource(s), first: ${failures.values.first()}" }
            total += operations.size
        } while (resources.size == PAGE_SIZE)
        return total
    }

    private fun moveAlias(alias: String, index: String) {
        val current = aliasTargets(alias)
        if (current.isEmpty()) deleteIndexNamedLikeAlias(alias)
        client.indices().updateAliases { request ->
            current.forEach { old -> request.actions { action -> action.remove { it.index(old).alias(alias) } } }
            request.actions { action -> action.add { it.index(index).alias(alias) } }
        }
    }

    private fun deleteIndexNamedLikeAlias(alias: String) {
        if (client.indices().exists { it.index(alias) }.value()) {
            logger.warn("Deleting index {}, which takes the name of the search alias", alias)
            client.indices().delete { it.index(alias) }
        }
    }

    private fun deleteAllBut(alias: String, keep: String) {
        val stale = physicalIndices(alias).keys - keep
        stale.forEach { index ->
            runCatching {
                client.indices().delete { it.index(index) }
            }.onFailure { logger.warn("Could not delete stale search index {}", index, it) }
        }
    }

    private fun physicalIndices(alias: String) = client.indices().get { it.index(SearchIndexLayout.physicalPattern(alias)) }.indices()
        .filterKeys { SearchIndexLayout.isPhysicalOf(it, alias) }

    private fun aliasTargets(alias: String): Set<String> = if (client.indices().existsAlias {
            it.name(alias)
        }.value()
    ) {
        client.indices().getAlias { it.name(alias) }.aliases().keys
    } else {
        emptySet()
    }

    private fun mappings(resourceType: ResourceType): Map<String, Any> =
        SearchIndexLayout.mappings(registry.searchDefinition(resourceType).contentMapping)

    private fun <T> withLock(resourceType: ResourceType, block: () -> T): T? = jdbcTemplate.execute(
        ConnectionCallback { connection ->
            val key = lockKey(resourceType)
            if (!connection.advisory("pg_try_advisory_lock", key)) {
                logger.info("Another instance is rebuilding the search index of {}", resourceType)
                return@ConnectionCallback null
            }
            try {
                block()
            } finally {
                connection.advisory("pg_advisory_unlock", key)
            }
        },
    )

    private fun Connection.advisory(function: String, key: Pair<Int, Int>): Boolean =
        prepareStatement("SELECT $function(?, ?)").use { statement ->
            statement.setInt(1, key.first)
            statement.setInt(2, key.second)
            statement.executeQuery().use { it.next() && it.getBoolean(1) }
        }

    private companion object {
        val logger = LoggerFactory.getLogger(SearchIndexManager::class.java)
        const val PAGE_SIZE = 500
        const val LOCK_NAMESPACE = 0x53524348
        const val VERSION_CONFLICT = 409
        const val INDEX_NOT_FOUND = "index_not_found_exception"
    }
}
