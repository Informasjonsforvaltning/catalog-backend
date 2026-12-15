package no.fdk.catalogbackend.core.search

import org.springframework.boot.context.properties.ConfigurationProperties
import java.time.Duration

@ConfigurationProperties("application.search")
data class SearchProperties(val indexPrefix: String = "catalog-backend", val worker: Worker = Worker()) {
    /**
     * The outbox worker that feeds the index.
     *
     * @param enabled off in tests, which drain the outbox themselves
     * @param batchSize outbox rows claimed per run
     * @param delay pause between runs
     */
    data class Worker(val enabled: Boolean = true, val batchSize: Int = 100, val delay: Duration = Duration.ofSeconds(1))
}
