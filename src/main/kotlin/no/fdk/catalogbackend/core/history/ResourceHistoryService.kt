package no.fdk.catalogbackend.core.history

import no.fdk.catalogbackend.core.model.HistoryEntry
import no.fdk.catalogbackend.core.model.HistoryPage
import no.fdk.catalogbackend.core.model.HistoryPaging
import no.fdk.catalogbackend.core.model.ResourceType
import no.fdk.catalogbackend.core.spi.ResourceRegistry
import no.fdk.catalogbackend.exception.NotFoundException
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

/** Reads history for the history routes. */
@Service
class ResourceHistoryService(private val registry: ResourceRegistry, private val store: ResourceHistoryStore) {
    /** Changes to every resource of the type in the catalog. */
    @Transactional(readOnly = true)
    fun catalogHistory(resourceType: ResourceType, catalogId: String, paging: HistoryPaging): HistoryPage =
        store.page(resourceType, catalogId, null, paging.page, paging.size, paging.sortOrder)

    /** Changes to one resource, or a 404 when it is not in the catalog. */
    @Transactional(readOnly = true)
    fun resourceHistory(resourceType: ResourceType, catalogId: String, id: String, paging: HistoryPaging): HistoryPage {
        requireResource(resourceType, catalogId, id)
        return store.page(resourceType, catalogId, id, paging.page, paging.size, paging.sortOrder)
    }

    /** One change, or a 404 when the resource is not in the catalog or the change is not the resource's. */
    @Transactional(readOnly = true)
    fun entry(resourceType: ResourceType, catalogId: String, id: String, historyId: String): HistoryEntry {
        requireResource(resourceType, catalogId, id)
        return store.find(resourceType, catalogId, id, historyId)
            ?: throw NotFoundException("No change $historyId to resource $id in catalog $catalogId")
    }

    private fun requireResource(resourceType: ResourceType, catalogId: String, id: String) {
        registry.store(resourceType).findById(catalogId, id)
            ?: throw NotFoundException("No $resourceType with id $id in catalog $catalogId")
    }
}
