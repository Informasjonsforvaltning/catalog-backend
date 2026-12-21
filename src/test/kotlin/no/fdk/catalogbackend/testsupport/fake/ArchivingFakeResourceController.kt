package no.fdk.catalogbackend.testsupport.fake

import jakarta.validation.Valid
import no.fdk.catalogbackend.core.model.JsonPatchOperation
import no.fdk.catalogbackend.core.model.ResourceRegistration
import no.fdk.catalogbackend.core.model.ResourceResponse
import no.fdk.catalogbackend.core.model.ResourceVersionInfo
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
import org.springframework.web.bind.annotation.RestController

/**
 * Test-only controller so archiving and versions can be exercised through the archiving fake type.
 */
@RestController
@RequestMapping("/catalogs/{catalogId}/archiving-fake-resources")
class ArchivingFakeResourceController(private val operations: CatalogResourceOperations, private val mapper: ArchivingFakeResourceMapper) {
    @PreAuthorize(Authorities.READ)
    @GetMapping("/{id}", produces = [MediaType.APPLICATION_JSON_VALUE])
    fun findById(@PathVariable catalogId: String, @PathVariable id: String): ResponseEntity<ResourceResponse<FakeValues>> =
        ResponseEntity.ok(operations.findById(ARCHIVING_FAKE_RESOURCE, catalogId, id, mapper))

    @PreAuthorize(Authorities.READ)
    @GetMapping("/{id}/versions", produces = [MediaType.APPLICATION_JSON_VALUE])
    fun listVersions(@PathVariable catalogId: String, @PathVariable id: String): ResponseEntity<List<ResourceVersionInfo>> =
        ResponseEntity.ok(operations.listVersions(ARCHIVING_FAKE_RESOURCE, catalogId, id))

    @PreAuthorize(Authorities.READ)
    @GetMapping("/{id}/versions/{versionId}", produces = [MediaType.APPLICATION_JSON_VALUE])
    fun getVersion(
        @PathVariable catalogId: String,
        @PathVariable id: String,
        @PathVariable versionId: String,
    ): ResponseEntity<ResourceResponse<FakeValues>> =
        ResponseEntity.ok(operations.getVersion(ARCHIVING_FAKE_RESOURCE, catalogId, id, versionId, mapper))

    @PreAuthorize(Authorities.WRITE)
    @PostMapping(consumes = [MediaType.APPLICATION_JSON_VALUE])
    fun register(
        @PathVariable catalogId: String,
        @Valid @RequestBody registration: ResourceRegistration<FakeValues>,
    ): ResponseEntity<Void> = operations.register(ARCHIVING_FAKE_RESOURCE, catalogId, "archiving-fake-resources", registration, mapper)

    @PreAuthorize(Authorities.WRITE)
    @PatchMapping("/{id}", consumes = [MediaType.APPLICATION_JSON_VALUE], produces = [MediaType.APPLICATION_JSON_VALUE])
    fun patch(
        @PathVariable catalogId: String,
        @PathVariable id: String,
        @Valid @RequestBody operations: List<JsonPatchOperation>,
    ): ResponseEntity<ResourceResponse<FakeValues>> = ResponseEntity.ok(
        this.operations.patch(ARCHIVING_FAKE_RESOURCE, catalogId, id, operations, mapper, validatePublishable = ::requireTitle),
    )

    @PreAuthorize(Authorities.WRITE)
    @DeleteMapping("/{id}")
    fun delete(@PathVariable catalogId: String, @PathVariable id: String): ResponseEntity<Void> {
        operations.delete(ARCHIVING_FAKE_RESOURCE, catalogId, id)
        return ResponseEntity.noContent().build()
    }

    @PreAuthorize(Authorities.WRITE)
    @PostMapping("/{id}/publish", produces = [MediaType.APPLICATION_JSON_VALUE])
    fun publish(@PathVariable catalogId: String, @PathVariable id: String): ResponseEntity<ResourceResponse<FakeValues>> =
        ResponseEntity.ok(operations.publish(ARCHIVING_FAKE_RESOURCE, catalogId, id, mapper, ::requireTitle))

    @PreAuthorize(Authorities.WRITE)
    @PostMapping("/{id}/unpublish", produces = [MediaType.APPLICATION_JSON_VALUE])
    fun unpublish(@PathVariable catalogId: String, @PathVariable id: String): ResponseEntity<ResourceResponse<FakeValues>> =
        ResponseEntity.ok(operations.unpublish(ARCHIVING_FAKE_RESOURCE, catalogId, id, mapper))

    @PreAuthorize(Authorities.WRITE)
    @PostMapping("/{id}/archive", produces = [MediaType.APPLICATION_JSON_VALUE])
    fun archive(@PathVariable catalogId: String, @PathVariable id: String): ResponseEntity<ResourceResponse<FakeValues>> =
        ResponseEntity.ok(operations.archive(ARCHIVING_FAKE_RESOURCE, catalogId, id, mapper, ::requireTitle))

    @PreAuthorize(Authorities.WRITE)
    @PostMapping("/{id}/versions")
    fun createVersion(@PathVariable catalogId: String, @PathVariable id: String): ResponseEntity<Void> =
        operations.createVersion(ARCHIVING_FAKE_RESOURCE, catalogId, "archiving-fake-resources", id)

    @PreAuthorize(Authorities.WRITE)
    @DeleteMapping("/{id}/versions/{versionId}")
    fun deleteVersion(@PathVariable catalogId: String, @PathVariable id: String, @PathVariable versionId: String): ResponseEntity<Void> {
        operations.deleteVersion(ARCHIVING_FAKE_RESOURCE, catalogId, id, versionId)
        return ResponseEntity.noContent().build()
    }
}
