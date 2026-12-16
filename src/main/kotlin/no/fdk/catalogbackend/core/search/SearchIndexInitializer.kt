package no.fdk.catalogbackend.core.search

import no.fdk.catalogbackend.core.model.ResourceType
import no.fdk.catalogbackend.core.spi.ResourceRegistry
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Component

/** Creates the index of every type that has none, use `POST /search/reindex` to rebuild index with new mapping. */
@Component
class SearchIndexInitializer(private val registry: ResourceRegistry, private val manager: SearchIndexManager) {
    /** Whether every type now has an index. */
    fun ensureIndices(): Boolean = registry.resourceTypes.map(::ensureIndex).all { it }

    private fun ensureIndex(resourceType: ResourceType): Boolean = runCatching {
        if (manager.aliasTargets(resourceType).isEmpty()) return@runCatching manager.createIfMissing(resourceType)
        if (!manager.isCurrent(resourceType)) {
            logger.warn(
                "The search index of {} has another mapping, run POST /search/reindex?type={}",
                resourceType,
                registry.metadata(resourceType).pathSegment,
            )
        }
        true
    }.getOrElse {
        logger.error("Could not prepare the search index of {}, will retry", resourceType, it)
        false
    }

    private companion object {
        val logger = LoggerFactory.getLogger(SearchIndexInitializer::class.java)
    }
}
