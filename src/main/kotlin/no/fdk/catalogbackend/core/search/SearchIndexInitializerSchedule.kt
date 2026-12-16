package no.fdk.catalogbackend.core.search

import org.springframework.boot.autoconfigure.condition.ConditionalOnBooleanProperty
import org.springframework.scheduling.annotation.Scheduled
import org.springframework.stereotype.Component

@Component
@ConditionalOnBooleanProperty("application.search.initializer.enabled", matchIfMissing = true)
class SearchIndexInitializerSchedule(private val initializer: SearchIndexInitializer) {
    @Volatile
    private var done = false

    val isDone: Boolean get() = done

    @Scheduled(initialDelay = 0, fixedDelayString = "\${application.search.initializer.delay:30s}")
    fun run() {
        if (!done) done = initializer.ensureIndices()
    }
}
