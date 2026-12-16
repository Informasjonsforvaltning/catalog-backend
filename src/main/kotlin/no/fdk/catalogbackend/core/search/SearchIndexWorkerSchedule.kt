package no.fdk.catalogbackend.core.search

import org.springframework.boot.autoconfigure.condition.ConditionalOnBooleanProperty
import org.springframework.scheduling.annotation.Scheduled
import org.springframework.stereotype.Component

@Component
@ConditionalOnBooleanProperty("application.search.worker.enabled", matchIfMissing = true)
class SearchIndexWorkerSchedule(private val worker: SearchIndexWorker) {
    @Scheduled(fixedDelayString = "\${application.search.worker.delay:1s}")
    fun run() {
        worker.drain()
    }
}
