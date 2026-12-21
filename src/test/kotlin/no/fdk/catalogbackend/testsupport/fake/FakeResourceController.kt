package no.fdk.catalogbackend.testsupport.fake

import jakarta.validation.Valid
import no.fdk.catalogbackend.core.model.JsonPatchOperation
import no.fdk.catalogbackend.core.model.ResourceRegistration
import no.fdk.catalogbackend.core.model.ResourceResponse
import no.fdk.catalogbackend.core.model.ResourceVersionInfo
import no.fdk.catalogbackend.core.model.SearchPage
import no.fdk.catalogbackend.core.model.SearchRequest
import no.fdk.catalogbackend.core.model.Suggestion
import no.fdk.catalogbackend.core.web.CatalogResourceOperations
import no.fdk.catalogbackend.security.Authorities
import org.springframework.http.MediaType
import org.springframework.http.ResponseEntity
import org.springframework.security.access.prepost.PreAuthorize
import org.springframework.web.bind.annotation.DeleteMapping
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PatchMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.RestController

/**
 * Test-only controller so publication behaviour and the version routes can be exercised through the non-archivable fake type.
 */
@RestController
@RequestMapping("/catalogs/{catalogId}/fake-resources")
class FakeResourceController(private val operations: CatalogResourceOperations, private val mapper: FakeResourceMapper) {
    @PreAuthorize(Authorities.READ)
    @GetMapping(produces = [MediaType.APPLICATION_JSON_VALUE])
    fun findAll(@PathVariable catalogId: String): ResponseEntity<List<ResourceResponse<FakeValues>>> =
        ResponseEntity.ok(operations.findAll(FAKE_RESOURCE, catalogId, mapper))

    @PreAuthorize(Authorities.READ)
    @PostMapping("/search", consumes = [MediaType.APPLICATION_JSON_VALUE], produces = [MediaType.APPLICATION_JSON_VALUE])
    fun search(
        @PathVariable catalogId: String,
        @RequestBody search: SearchRequest,
    ): ResponseEntity<SearchPage<ResourceResponse<FakeValues>>> =
        ResponseEntity.ok(operations.search(FAKE_RESOURCE, catalogId, search, mapper))

    @PreAuthorize(Authorities.READ)
    @GetMapping("/suggestions", produces = [MediaType.APPLICATION_JSON_VALUE])
    fun suggest(
        @PathVariable catalogId: String,
        @RequestParam q: String,
        @RequestParam(required = false) published: Boolean?,
    ): ResponseEntity<List<Suggestion>> = ResponseEntity.ok(operations.suggest(FAKE_RESOURCE, catalogId, q, published))

    @PreAuthorize(Authorities.READ)
    @GetMapping("/{id}", produces = [MediaType.APPLICATION_JSON_VALUE])
    fun findById(@PathVariable catalogId: String, @PathVariable id: String): ResponseEntity<ResourceResponse<FakeValues>> =
        ResponseEntity.ok(operations.findById(FAKE_RESOURCE, catalogId, id, mapper))

    @PreAuthorize(Authorities.READ)
    @GetMapping("/{id}/versions", produces = [MediaType.APPLICATION_JSON_VALUE])
    fun listVersions(@PathVariable catalogId: String, @PathVariable id: String): ResponseEntity<List<ResourceVersionInfo>> =
        ResponseEntity.ok(operations.listVersions(FAKE_RESOURCE, catalogId, id))

    @PreAuthorize(Authorities.READ)
    @GetMapping("/{id}/versions/{versionId}", produces = [MediaType.APPLICATION_JSON_VALUE])
    fun getVersion(
        @PathVariable catalogId: String,
        @PathVariable id: String,
        @PathVariable versionId: String,
    ): ResponseEntity<ResourceResponse<FakeValues>> =
        ResponseEntity.ok(operations.getVersion(FAKE_RESOURCE, catalogId, id, versionId, mapper))

    @PreAuthorize(Authorities.WRITE)
    @PostMapping(consumes = [MediaType.APPLICATION_JSON_VALUE])
    fun register(
        @PathVariable catalogId: String,
        @Valid @RequestBody registration: ResourceRegistration<FakeValues>,
    ): ResponseEntity<Void> = operations.register(FAKE_RESOURCE, catalogId, "fake-resources", registration, mapper)

    @PreAuthorize(Authorities.WRITE)
    @PatchMapping("/{id}", consumes = [MediaType.APPLICATION_JSON_VALUE], produces = [MediaType.APPLICATION_JSON_VALUE])
    fun patch(
        @PathVariable catalogId: String,
        @PathVariable id: String,
        @Valid @RequestBody operations: List<JsonPatchOperation>,
    ): ResponseEntity<ResourceResponse<FakeValues>> = ResponseEntity.ok(
        this.operations.patch(FAKE_RESOURCE, catalogId, id, operations, mapper, validatePublishable = ::requireTitle),
    )

    @PreAuthorize(Authorities.WRITE)
    @DeleteMapping("/{id}")
    fun delete(@PathVariable catalogId: String, @PathVariable id: String): ResponseEntity<Void> {
        operations.delete(FAKE_RESOURCE, catalogId, id)
        return ResponseEntity.noContent().build()
    }

    @PreAuthorize(Authorities.WRITE)
    @PostMapping("/{id}/publish", produces = [MediaType.APPLICATION_JSON_VALUE])
    fun publish(@PathVariable catalogId: String, @PathVariable id: String): ResponseEntity<ResourceResponse<FakeValues>> =
        ResponseEntity.ok(operations.publish(FAKE_RESOURCE, catalogId, id, mapper, ::requireTitle))

    @PreAuthorize(Authorities.WRITE)
    @PostMapping("/{id}/unpublish", produces = [MediaType.APPLICATION_JSON_VALUE])
    fun unpublish(@PathVariable catalogId: String, @PathVariable id: String): ResponseEntity<ResourceResponse<FakeValues>> =
        ResponseEntity.ok(operations.unpublish(FAKE_RESOURCE, catalogId, id, mapper))
}
