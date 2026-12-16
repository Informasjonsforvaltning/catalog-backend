package no.fdk.catalogbackend.core.search

import no.fdk.catalogbackend.core.model.ResourceType
import no.fdk.catalogbackend.core.spi.ResourceRegistry
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Component
import java.time.Duration

/**
 * Writes the current state of each queued resource to every index of its type, or deletes
 * its document when the resource is gone. A failed row is retried with exponential backoff.
 */
@Component
class SearchIndexWorker(
    private val queue: SearchIndexQueue,
    private val registry: ResourceRegistry,
    private val manager: SearchIndexManager,
    private val properties: SearchProperties,
) {
    /** Processes due rows until none are left, returns how many were claimed. */
    fun drain(): Int {
        var claimed = 0
        repeat(MAX_BATCHES) {
            val rows = queue.claim(properties.worker.batchSize, LEASE)
            if (rows.isEmpty()) return claimed
            claimed += rows.size
            rows.groupBy { it.resourceType }.forEach { (resourceType, typeRows) -> process(resourceType, typeRows) }
        }
        return claimed
    }

    private fun process(resourceType: ResourceType, rows: List<OutboxRow>) {
        if (resourceType !in registry.resourceTypes) {
            logger.warn("Dropping {} search outbox row(s) of unknown resource type {}", rows.size, resourceType)
            rows.forEach(queue::complete)
            return
        }
        runCatching {
            val documentVersion = queue.nextVersion()
            val ids = rows.map { it.resourceId }
            val resources = registry.store(resourceType).findAllById(ids).associateBy { it.id }
            val versions = registry.versionStore(resourceType).findCurrentVersions(resources.keys)
            val targets = manager.writeTargets(resourceType)
            check(targets.isNotEmpty()) { "No search index exists for $resourceType" }

            val operations = ids.flatMap { id ->
                val resource = resources[id]
                val version = versions[id]
                targets.map { target ->
                    if (resource != null && version != null) {
                        manager.indexOperation(target, resourceType, resource, version, documentVersion)
                    } else {
                        manager.deleteOperation(target, id, documentVersion)
                    }
                }
            }
            manager.bulk(operations, requireAlias = true)
        }.fold(
            onSuccess = { failures ->
                rows.forEach { row -> failures[row.resourceId]?.let { fail(row, it) } ?: queue.complete(row) }
            },
            onFailure = { error ->
                logger.warn("Could not index {} {} resource(s), will retry", rows.size, resourceType, error)
                rows.forEach { fail(it, error.message ?: error.javaClass.simpleName) }
            },
        )
    }

    private fun fail(row: OutboxRow, error: String) {
        if (row.attempts + 1 == properties.worker.failingAfter) {
            logger.error(
                "The search document of {} {} has failed {} times, last: {}",
                row.resourceType,
                row.resourceId,
                row.attempts + 1,
                error,
            )
        }
        queue.fail(row, error, backoff(row.attempts))
    }

    private companion object {
        val logger = LoggerFactory.getLogger(SearchIndexWorker::class.java)
        const val MAX_BATCHES = 100
        val LEASE: Duration = Duration.ofMinutes(1)
        val MAX_BACKOFF: Duration = Duration.ofMinutes(5)

        fun backoff(previousAttempts: Int): Duration =
            Duration.ofSeconds(1L shl previousAttempts.coerceAtMost(16)).coerceAtMost(MAX_BACKOFF)
    }
}
