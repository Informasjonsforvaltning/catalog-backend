package no.fdk.catalogbackend.core.search

import org.springframework.boot.autoconfigure.condition.ConditionalOnBooleanProperty
import org.springframework.scheduling.annotation.Scheduled
import org.springframework.stereotype.Component

@Component
@ConditionalOnBooleanProperty("application.search.initializer.enabled", matchIfMissing = true)
class SearchIndexInitializerSchedule(private val initializer: SearchIndexInitializer) {
    @Scheduled(initialDelay = 0, fixedDelayString = "\${application.search.initializer.delay:30s}")
    fun run() {
        initializer.ensureIndices()
    }
}
