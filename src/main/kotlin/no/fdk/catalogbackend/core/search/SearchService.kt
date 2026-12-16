package no.fdk.catalogbackend.core.search

import co.elastic.clients.elasticsearch.ElasticsearchClient
import co.elastic.clients.elasticsearch._types.ElasticsearchException
import no.fdk.catalogbackend.core.model.ResourceType
import no.fdk.catalogbackend.core.model.SearchRequest
import no.fdk.catalogbackend.core.service.VersionedResource
import no.fdk.catalogbackend.core.spi.ResourceRegistry
import no.fdk.catalogbackend.exception.ServiceUnavailableException
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service
import java.io.IOException

@Service
class SearchService(
    private val client: ElasticsearchClient,
    private val registry: ResourceRegistry,
    private val manager: SearchIndexManager,
    private val queryFactory: SearchQueryFactory,
) {
    fun search(resourceType: ResourceType, catalogId: String, search: SearchRequest): SearchHits {
        val request = queryFactory.searchRequest(manager.alias(resourceType), catalogId, search, registry.searchDefinition(resourceType))
        val response = try {
            client.search(request, Void::class.java)
        } catch (e: ElasticsearchException) {
            throw unavailable(resourceType, e)
        } catch (e: IOException) {
            throw unavailable(resourceType, e)
        }

        val ids = response.hits().hits().mapNotNull { it.id() }
        val resources = registry.store(resourceType).findAllById(ids).filter { it.catalogId == catalogId }.associateBy { it.id }
        val versions = registry.versionStore(resourceType).findCurrentVersions(resources.keys)
        val hits = ids.mapNotNull { id -> resources[id]?.let { resource -> versions[id]?.let { VersionedResource(resource, it) } } }

        return SearchHits(hits, response.hits().total()?.value() ?: hits.size.toLong())
    }

    private fun unavailable(resourceType: ResourceType, cause: Exception): ServiceUnavailableException {
        logger.error("Search of {} failed", resourceType, cause)
        return ServiceUnavailableException("Search is unavailable, try again later", cause)
    }

    private companion object {
        val logger = LoggerFactory.getLogger(SearchService::class.java)
    }
}

data class SearchHits(val resources: List<VersionedResource>, val total: Long)
