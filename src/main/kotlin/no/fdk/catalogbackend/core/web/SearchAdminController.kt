package no.fdk.catalogbackend.core.web

import io.swagger.v3.oas.annotations.Operation
import io.swagger.v3.oas.annotations.tags.Tag
import no.fdk.catalogbackend.core.search.SearchReindexer
import no.fdk.catalogbackend.core.spi.ResourceRegistry
import no.fdk.catalogbackend.exception.BadRequestException
import no.fdk.catalogbackend.exception.ConflictException
import no.fdk.catalogbackend.security.Authorities
import org.springframework.http.MediaType
import org.springframework.http.ResponseEntity
import org.springframework.security.access.prepost.PreAuthorize
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.RestController

@Tag(name = "Search administration")
@RestController
@RequestMapping("/search")
class SearchAdminController(private val registry: ResourceRegistry, private val reindexer: SearchReindexer) {
    @Operation(
        summary = "Rebuild search indices from Postgres",
        description = "Every type, or the one whose path segment is `type`. Runs in the background; searches keep using " +
            "the old index until the new one is complete. Returns the path segments being rebuilt; a type another " +
            "instance is already rebuilding is skipped, and when every requested type is skipped the answer is 409.",
    )
    @PreAuthorize(Authorities.IS_ROOT_ADMIN)
    @PostMapping("/reindex", produces = [MediaType.APPLICATION_JSON_VALUE])
    fun reindex(@RequestParam(required = false) type: String?): ResponseEntity<List<String>> {
        val resourceTypes = if (type == null) {
            registry.resourceTypes
        } else {
            listOf(registry.resourceTypeForPathSegment(type) ?: throw BadRequestException("Unknown resource type $type"))
        }
        val (started, skipped) = reindexer.start(resourceTypes)
        if (started.isEmpty()) {
            throw ConflictException("Already being rebuilt: ${skipped.joinToString { registry.metadata(it).pathSegment }}")
        }
        return ResponseEntity.accepted().body(started.map { registry.metadata(it).pathSegment })
    }
}
