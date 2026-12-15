package no.fdk.catalogbackend.core.search

import no.fdk.catalogbackend.core.spi.ResourceRegistry
import org.slf4j.LoggerFactory
import org.springframework.boot.context.event.ApplicationReadyEvent
import org.springframework.context.event.EventListener
import org.springframework.stereotype.Component

@Component
class SearchIndexInitializer(private val registry: ResourceRegistry, private val manager: SearchIndexManager) {
    @EventListener(ApplicationReadyEvent::class)
    fun initialize() {
        registry.resourceTypes.forEach { resourceType ->
            runCatching { if (!manager.isCurrent(resourceType)) manager.rebuild(resourceType) }
                .onFailure { logger.error("Could not prepare the search index of {}", resourceType, it) }
        }
    }

    private companion object {
        val logger = LoggerFactory.getLogger(SearchIndexInitializer::class.java)
    }
}
