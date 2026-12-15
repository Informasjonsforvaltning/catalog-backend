package no.fdk.catalogbackend.config

import co.elastic.clients.elasticsearch.ElasticsearchClient
import no.fdk.catalogbackend.testsupport.ElasticsearchTestcontainer
import no.fdk.catalogbackend.testsupport.PostgresTestcontainer
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.context.annotation.Import
import org.springframework.test.context.ActiveProfiles

@Tag("integration")
@ActiveProfiles("test")
@SpringBootTest
@Import(PostgresTestcontainer::class, ElasticsearchTestcontainer::class)
class ElasticsearchConfigTest {
    @Autowired
    private lateinit var client: ElasticsearchClient

    @Test
    fun `the 9 client talks to an 8 cluster`() {
        val version = client.info().version().number()
        assertTrue(version.startsWith("8."), "expected an 8.x cluster, got $version")
    }
}
