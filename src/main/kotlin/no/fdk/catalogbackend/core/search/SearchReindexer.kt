package no.fdk.catalogbackend.core.search

import no.fdk.catalogbackend.core.model.ResourceType
import org.slf4j.LoggerFactory
import org.springframework.beans.factory.annotation.Qualifier
import org.springframework.core.task.TaskExecutor
import org.springframework.stereotype.Component

@Component
class SearchReindexer(
    private val manager: SearchIndexManager,
    @param:Qualifier("applicationTaskExecutor") private val taskExecutor: TaskExecutor,
) {
    fun reindexInBackground(resourceTypes: List<ResourceType>) {
        taskExecutor.execute {
            resourceTypes.forEach { resourceType ->
                runCatching { manager.rebuild(resourceType) }
                    .onSuccess { rebuilt ->
                        if (!rebuilt) logger.info("Skipped reindex of {}, another instance is rebuilding it", resourceType)
                    }
                    .onFailure { logger.error("Reindex of {} failed", resourceType, it) }
            }
        }
    }

    private companion object {
        val logger = LoggerFactory.getLogger(SearchReindexer::class.java)
    }
}
