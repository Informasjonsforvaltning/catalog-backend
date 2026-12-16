package no.fdk.catalogbackend.testsupport

import no.fdk.catalogbackend.core.search.SearchIndexInitializer
import org.springframework.beans.factory.ObjectProvider
import org.springframework.boot.context.event.ApplicationReadyEvent
import org.springframework.boot.test.context.TestConfiguration
import org.springframework.boot.testcontainers.service.connection.ServiceConnection
import org.springframework.context.ApplicationListener
import org.springframework.context.annotation.Bean
import org.testcontainers.elasticsearch.ElasticsearchContainer

@TestConfiguration(proxyBeanMethods = false)
class ElasticsearchTestcontainer {
    @Bean(destroyMethod = "")
    @ServiceConnection
    fun elasticsearchContainer(): ElasticsearchContainer = container

    @Bean
    fun createSearchIndices(initializer: ObjectProvider<SearchIndexInitializer>) = ApplicationListener<ApplicationReadyEvent> {
        initializer.ifAvailable { check(it.ensureIndices()) { "Could not create the search indices" } }
    }

    companion object {
        val container: ElasticsearchContainer by lazy {
            ElasticsearchContainer("docker.elastic.co/elasticsearch/elasticsearch:8.19.19")
                .withEnv(mapOf("xpack.security.enabled" to "false", "ES_JAVA_OPTS" to "-Xms512m -Xmx512m"))
                .apply { start() }
        }
    }
}
