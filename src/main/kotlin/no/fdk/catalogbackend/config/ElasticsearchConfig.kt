package no.fdk.catalogbackend.config

import co.elastic.clients.transport.rest5_client.Rest5ClientOptions
import co.elastic.clients.transport.rest5_client.low_level.RequestOptions
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration

@Configuration
class ElasticsearchConfig {
    @Bean
    fun elasticsearchClientOptions(): Rest5ClientOptions = Rest5ClientOptions(
        RequestOptions.DEFAULT.toBuilder()
            .addHeader("Accept", COMPATIBLE_WITH_8)
            .addHeader("Content-Type", COMPATIBLE_WITH_8)
            .build(),
        false,
    )

    private companion object {
        const val COMPATIBLE_WITH_8 = "application/vnd.elasticsearch+json;compatible-with=8"
    }
}
