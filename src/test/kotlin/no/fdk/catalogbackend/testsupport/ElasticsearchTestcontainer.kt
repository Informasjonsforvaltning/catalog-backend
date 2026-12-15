package no.fdk.catalogbackend.testsupport

import org.springframework.boot.test.context.TestConfiguration
import org.springframework.boot.testcontainers.service.connection.ServiceConnection
import org.springframework.context.annotation.Bean
import org.testcontainers.elasticsearch.ElasticsearchContainer

@TestConfiguration(proxyBeanMethods = false)
class ElasticsearchTestcontainer {
    @Bean(destroyMethod = "")
    @ServiceConnection
    fun elasticsearchContainer(): ElasticsearchContainer = container

    companion object {
        val container: ElasticsearchContainer by lazy {
            ElasticsearchContainer("docker.elastic.co/elasticsearch/elasticsearch:8.10.2")
                .withEnv(mapOf("xpack.security.enabled" to "false", "ES_JAVA_OPTS" to "-Xms512m -Xmx512m"))
                .apply { start() }
        }
    }
}
