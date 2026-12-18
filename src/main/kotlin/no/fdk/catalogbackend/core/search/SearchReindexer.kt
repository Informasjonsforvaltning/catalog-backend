package no.fdk.catalogbackend.core.search

import no.fdk.catalogbackend.core.model.ResourceType
import org.slf4j.LoggerFactory
import org.springframework.beans.factory.annotation.Qualifier
import org.springframework.core.task.TaskExecutor
import org.springframework.stereotype.Component

@Component
class SearchReindexer(
    private val manager: SearchIndexManager,
    private val leases: SearchRebuildLease,
    @param:Qualifier("applicationTaskExecutor") private val taskExecutor: TaskExecutor,
) {
    fun start(resourceTypes: List<ResourceType>): ReindexStart {
        val acquired = resourceTypes.associateWith { leases.tryAcquire(it) }
        val started = acquired.mapNotNull { (_, lease) -> lease }
        started.forEachIndexed { index, lease ->
            try {
                taskExecutor.execute { rebuild(lease) }
            } catch (e: RuntimeException) {
                started.drop(index).forEach(leases::release)
                throw e
            }
        }
        return ReindexStart(
            started = started.map { it.resourceType },
            skipped = acquired.filterValues { it == null }.keys.toList(),
        )
    }

    private fun rebuild(lease: Lease) {
        try {
            manager.rebuild(lease)
        } catch (e: Exception) {
            logger.error("Reindex of {} failed", lease.resourceType, e)
        } finally {
            leases.release(lease)
        }
    }

    private companion object {
        val logger = LoggerFactory.getLogger(SearchReindexer::class.java)
    }
}

data class ReindexStart(val started: List<ResourceType>, val skipped: List<ResourceType>)
