package no.fdk.catalogbackend.resource.informationmodel

import io.swagger.v3.oas.annotations.Operation
import io.swagger.v3.oas.annotations.tags.Tag
import jakarta.validation.Valid
import no.fdk.catalogbackend.core.model.JsonPatchOperation
import no.fdk.catalogbackend.core.model.ResourceVersionInfo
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

@Tag(name = "Information models")
@RestController
@RequestMapping("/catalogs/{catalogId}/information-models")
class InformationModelController(
    private val operations: CatalogResourceOperations,
    private val mapper: InformationModelMapper,
    private val validator: InformationModelValidator,
) {
    @Operation(summary = "List information models in a catalog")
    @PreAuthorize(Authorities.READ)
    @GetMapping(produces = [MediaType.APPLICATION_JSON_VALUE])
    fun findAll(@PathVariable catalogId: String): ResponseEntity<List<InformationModelResponse>> =
        ResponseEntity.ok(operations.findAll(INFORMATION_MODEL, catalogId, mapper).map(::InformationModelResponse))

    @Operation(
        summary = "Search the information models of a catalog",
        description = "Free text over title and description. Filters: `published` (true or false) and `status` (status URIs). " +
            "Matching and totals follow the search index, which can lag a change by a moment; hits are read from the database.",
    )
    @PreAuthorize(Authorities.READ)
    @PostMapping("/search", consumes = [MediaType.APPLICATION_JSON_VALUE], produces = [MediaType.APPLICATION_JSON_VALUE])
    fun search(@PathVariable catalogId: String, @RequestBody search: SearchRequest): ResponseEntity<InformationModelSearchPage> =
        ResponseEntity.ok(
            InformationModelSearchPage(operations.search(INFORMATION_MODEL, catalogId, search, mapper).map(::InformationModelResponse)),
        )

    @Operation(
        summary = "Suggest information models whose title starts with what was typed",
        description = "Up to 10, best first, straight from the search index, which can lag a change by a moment.",
    )
    @PreAuthorize(Authorities.READ)
    @GetMapping("/suggestions", produces = [MediaType.APPLICATION_JSON_VALUE])
    fun suggest(
        @PathVariable catalogId: String,
        @RequestParam q: String,
        @RequestParam(required = false) published: Boolean?,
    ): ResponseEntity<List<Suggestion>> = ResponseEntity.ok(operations.suggest(INFORMATION_MODEL, catalogId, q, published))

    @Operation(summary = "Get an information model by id")
    @PreAuthorize(Authorities.READ)
    @GetMapping("/{id}", produces = [MediaType.APPLICATION_JSON_VALUE])
    fun findById(@PathVariable catalogId: String, @PathVariable id: String): ResponseEntity<InformationModelResponse> =
        ResponseEntity.ok(InformationModelResponse(operations.findById(INFORMATION_MODEL, catalogId, id, mapper)))

    @Operation(summary = "List the versions of an information model, highest version first")
    @PreAuthorize(Authorities.READ)
    @GetMapping("/{id}/versions", produces = [MediaType.APPLICATION_JSON_VALUE])
    fun listVersions(@PathVariable catalogId: String, @PathVariable id: String): ResponseEntity<List<ResourceVersionInfo>> =
        ResponseEntity.ok(operations.listVersions(INFORMATION_MODEL, catalogId, id))

    @Operation(summary = "Get one version of an information model")
    @PreAuthorize(Authorities.READ)
    @GetMapping("/{id}/versions/{versionId}", produces = [MediaType.APPLICATION_JSON_VALUE])
    fun getVersion(
        @PathVariable catalogId: String,
        @PathVariable id: String,
        @PathVariable versionId: String,
    ): ResponseEntity<InformationModelResponse> =
        ResponseEntity.ok(InformationModelResponse(operations.getVersion(INFORMATION_MODEL, catalogId, id, versionId, mapper)))

    @Operation(summary = "Register a new information model")
    @PreAuthorize(Authorities.WRITE)
    @PostMapping(consumes = [MediaType.APPLICATION_JSON_VALUE])
    fun register(@PathVariable catalogId: String, @Valid @RequestBody registration: InformationModelRegistration): ResponseEntity<Void> =
        operations.register(INFORMATION_MODEL, catalogId, "information-models", registration, mapper)

    @Operation(
        summary = "Patch the current version of an information model (RFC 6902)",
        description = "Paths address the response shape: /content/** and /version/number on an open version. " +
            "A published model must stay publishable, see publish.",
    )
    @PreAuthorize(Authorities.WRITE)
    @PatchMapping("/{id}", consumes = [MediaType.APPLICATION_JSON_VALUE], produces = [MediaType.APPLICATION_JSON_VALUE])
    fun patch(
        @PathVariable catalogId: String,
        @PathVariable id: String,
        @Valid @RequestBody operations: List<JsonPatchOperation>,
    ): ResponseEntity<InformationModelResponse> = ResponseEntity.ok(
        InformationModelResponse(
            this.operations.patch(INFORMATION_MODEL, catalogId, id, operations, mapper, validatePublishable = publishable(catalogId)),
        ),
    )

    @Operation(summary = "Delete an information model")
    @PreAuthorize(Authorities.WRITE)
    @DeleteMapping("/{id}")
    fun delete(@PathVariable catalogId: String, @PathVariable id: String): ResponseEntity<Void> {
        operations.delete(INFORMATION_MODEL, catalogId, id)
        return ResponseEntity.noContent().build()
    }

    @Operation(
        summary = "Publish an information model and trigger harvest",
        description = "400 unless the model has a title, every URI, date and email in it is valid, every telephone number has a digit, " +
            "and its content writes as Turtle and RDF/XML that read back, so its RDF is complete and valid.",
    )
    @PreAuthorize(Authorities.WRITE)
    @PostMapping("/{id}/publish", produces = [MediaType.APPLICATION_JSON_VALUE])
    fun publish(@PathVariable catalogId: String, @PathVariable id: String): ResponseEntity<InformationModelResponse> =
        ResponseEntity.ok(InformationModelResponse(operations.publish(INFORMATION_MODEL, catalogId, id, mapper, publishable(catalogId))))

    @Operation(summary = "Unpublish an information model and trigger harvest")
    @PreAuthorize(Authorities.WRITE)
    @PostMapping("/{id}/unpublish", produces = [MediaType.APPLICATION_JSON_VALUE])
    fun unpublish(@PathVariable catalogId: String, @PathVariable id: String): ResponseEntity<InformationModelResponse> =
        ResponseEntity.ok(InformationModelResponse(operations.unpublish(INFORMATION_MODEL, catalogId, id, mapper)))

    private fun publishable(catalogId: String): (InformationModelValues) -> Unit = { validator.validatePublishable(catalogId, it) }
}
