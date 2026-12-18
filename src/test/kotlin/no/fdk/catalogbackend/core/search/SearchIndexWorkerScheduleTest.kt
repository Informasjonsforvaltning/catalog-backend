package no.fdk.catalogbackend.core.search

import no.fdk.catalogbackend.testsupport.ElasticsearchTestcontainer
import no.fdk.catalogbackend.testsupport.PostgresTestcontainer
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.context.ApplicationContext
import org.springframework.context.annotation.Import
import org.springframework.scheduling.config.ScheduledTaskHolder
import org.springframework.test.context.ActiveProfiles
import kotlin.test.assertTrue

@Tag("integration")
@ActiveProfiles("test")
@SpringBootTest(properties = ["application.search.worker.enabled=true"])
@Import(PostgresTestcontainer::class, ElasticsearchTestcontainer::class)
class SearchIndexWorkerScheduleTest(@param:Autowired val context: ApplicationContext) {
    @Test
    fun `the worker is scheduled when enabled`() {
        val tasks = context.getBeansOfType(ScheduledTaskHolder::class.java).values.flatMap { it.scheduledTasks }

        assertTrue(context.getBeansOfType(SearchIndexWorkerSchedule::class.java).isNotEmpty())
        assertTrue(tasks.any { it.task.toString().contains("SearchIndexWorkerSchedule.run") }, "scheduled: $tasks")
    }
}
