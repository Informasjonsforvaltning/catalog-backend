package no.fdk.catalogbackend.core.web

import io.swagger.v3.oas.annotations.Operation
import io.swagger.v3.oas.annotations.Parameter
import io.swagger.v3.oas.annotations.tags.Tag
import jakarta.validation.Valid
import no.fdk.catalogbackend.core.history.ResourceHistoryService
import no.fdk.catalogbackend.core.model.HistoryEntry
import no.fdk.catalogbackend.core.model.HistoryPage
import no.fdk.catalogbackend.core.model.HistoryPaging
import no.fdk.catalogbackend.core.model.ResourceType
import no.fdk.catalogbackend.core.spi.ResourceRegistry
import no.fdk.catalogbackend.exception.NotFoundException
import no.fdk.catalogbackend.security.Authorities
import org.springdoc.core.annotations.ParameterObject
import org.springframework.http.MediaType
import org.springframework.http.ResponseEntity
import org.springframework.security.access.prepost.PreAuthorize
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RestController

/** History routes for every resource type, resolved by path segment. */
@Tag(name = "History")
@RestController
@RequestMapping("/catalogs/{catalogId}", produces = [MediaType.APPLICATION_JSON_VALUE])
class ResourceHistoryController(private val registry: ResourceRegistry, private val history: ResourceHistoryService) {
    @Operation(
        summary = "Changes to every resource of one type in a catalog",
        description = "Newest first unless `sortOrder` is `ASC`. A deleted resource's history is deleted with it.",
    )
    @PreAuthorize(Authorities.READ)
    @GetMapping("/$HISTORY/{pathSegment}")
    fun catalogHistory(
        @PathVariable catalogId: String,
        @Parameter(description = "The type's path segment, e.g. information-models") @PathVariable pathSegment: String,
        @Valid @ParameterObject paging: HistoryPaging,
    ): ResponseEntity<HistoryPage> = ResponseEntity.ok(history.catalogHistory(resourceType(pathSegment), catalogId, paging))

    @Operation(summary = "Changes to one resource", description = "Newest first unless `sortOrder` is `ASC`.")
    @PreAuthorize(Authorities.READ)
    @GetMapping("/{pathSegment}/{id}/$HISTORY")
    fun resourceHistory(
        @PathVariable catalogId: String,
        @Parameter(description = "The type's path segment, e.g. information-models") @PathVariable pathSegment: String,
        @PathVariable id: String,
        @Valid @ParameterObject paging: HistoryPaging,
    ): ResponseEntity<HistoryPage> = ResponseEntity.ok(history.resourceHistory(resourceType(pathSegment), catalogId, id, paging))

    @Operation(summary = "One change to a resource")
    @PreAuthorize(Authorities.READ)
    @GetMapping("/{pathSegment}/{id}/$HISTORY/{historyId}")
    fun historyEntry(
        @PathVariable catalogId: String,
        @Parameter(description = "The type's path segment, e.g. information-models") @PathVariable pathSegment: String,
        @PathVariable id: String,
        @PathVariable historyId: String,
    ): ResponseEntity<HistoryEntry> = ResponseEntity.ok(history.entry(resourceType(pathSegment), catalogId, id, historyId))

    private fun resourceType(pathSegment: String): ResourceType =
        registry.resourceTypeForPathSegment(pathSegment) ?: throw NotFoundException("Unknown resource type $pathSegment")

    private companion object {
        const val HISTORY = ResourceRegistry.HISTORY_PATH_SEGMENT
    }
}
