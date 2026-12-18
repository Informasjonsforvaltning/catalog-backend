package no.fdk.catalogbackend.core.search

import org.springframework.boot.context.properties.ConfigurationProperties
import java.time.Duration

@ConfigurationProperties("application.search")
data class SearchProperties(
    val indexPrefix: String = "catalog-backend",
    val worker: Worker = Worker(),
    val initializer: Initializer = Initializer(),
) {
    /**
     * The outbox worker that feeds the index.
     *
     * @param enabled off in tests, which drain the outbox themselves
     * @param batchSize outbox rows claimed per run
     * @param delay pause between runs
     * @param failingAfter failed attempts after which a row counts as failing
     */
    data class Worker(
        val enabled: Boolean = true,
        val batchSize: Int = 100,
        val delay: Duration = Duration.ofSeconds(1),
        val failingAfter: Int = 5,
    )

    /**
     * Creates missing indices, retrying until every type has one.
     *
     * @param enabled off in tests, whose contexts create indices at startup
     * @param delay pause between attempts
     */
    data class Initializer(val enabled: Boolean = true, val delay: Duration = Duration.ofSeconds(30))
}
