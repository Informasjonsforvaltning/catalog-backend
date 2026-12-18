package no.fdk.catalogbackend.core.search

import io.micrometer.core.instrument.Gauge
import io.micrometer.core.instrument.MeterRegistry
import org.springframework.stereotype.Component

/** How far the search index lags. Rows in the outbox, and the age of the oldest change not yet indexed. */
@Component
class SearchOutboxMetrics(queue: SearchIndexQueue, properties: SearchProperties, meterRegistry: MeterRegistry) {
    init {
        Gauge.builder("search.outbox.size", queue) { it.size().toDouble() }
            .description("Resources whose search document is out of date")
            .register(meterRegistry)
        Gauge.builder("search.outbox.failing", queue) { it.failing(properties.worker.failingAfter).toDouble() }
            .description("Resources whose search document has failed to be written ${properties.worker.failingAfter} times or more")
            .register(meterRegistry)
        Gauge.builder("search.outbox.oldest.age", queue) { it.oldestAge().toMillis() / 1000.0 }
            .description("Age of the oldest change not yet in the search index")
            .baseUnit("seconds")
            .register(meterRegistry)
    }
}
