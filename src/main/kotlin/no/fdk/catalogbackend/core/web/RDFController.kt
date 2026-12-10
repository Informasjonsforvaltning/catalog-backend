package no.fdk.catalogbackend.core.web

import io.swagger.v3.oas.annotations.Operation
import io.swagger.v3.oas.annotations.Parameter
import io.swagger.v3.oas.annotations.responses.ApiResponse
import io.swagger.v3.oas.annotations.responses.ApiResponses
import io.swagger.v3.oas.annotations.tags.Tag
import no.fdk.catalogbackend.core.rdf.RdfService
import no.fdk.catalogbackend.core.rdf.jenaLangFromAcceptHeader
import no.fdk.catalogbackend.core.rdf.mediaType
import org.springframework.http.HttpHeaders
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.RequestHeader
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.RestController

@Tag(name = "RDF graphs")
@RestController
@RequestMapping(
    value = ["/graphs"],
    produces = [
        "text/turtle",
        "application/rdf+json",
        "application/rdf+xml",
        "application/ld+json",
        "application/n-triples",
        "application/n-quads",
        "application/trig",
        "application/trix",
    ],
)
class RDFController(private val rdfService: RdfService) {
    @Operation(summary = "Serialize published resources of one type in a catalog")
    @GetMapping("/catalogs/{catalogId}/{pathSegment}")
    fun getCatalog(
        @RequestHeader(HttpHeaders.ACCEPT) accept: String?,
        @PathVariable catalogId: String,
        @PathVariable pathSegment: String,
    ): ResponseEntity<String> {
        val lang = jenaLangFromAcceptHeader(accept)
        return ResponseEntity.ok()
            .contentType(lang.mediaType())
            .body(rdfService.serializeCatalog(catalogId, pathSegment, lang))
    }

    @Operation(summary = "Serialize one published resource by type path segment and id, at its latest or a given published version")
    @ApiResponses(
        ApiResponse(responseCode = "200", description = "The graph"),
        ApiResponse(
            responseCode = "400",
            description = "The query parameter is malformed or used on a type that does not support versioning",
        ),
        ApiResponse(
            responseCode = "404",
            description = "Unknown type or is not published",
        ),
    )
    @GetMapping("/{pathSegment}/{id}")
    fun getResource(
        @RequestHeader(HttpHeaders.ACCEPT) accept: String?,
        @PathVariable pathSegment: String,
        @PathVariable id: String,
        @Parameter(description = "Published version number, omit for the latest published version")
        @RequestParam(required = false)
        version: String?,
    ): ResponseEntity<String> {
        val lang = jenaLangFromAcceptHeader(accept)
        val graph = if (version == null) {
            rdfService.serializeResource(pathSegment, id, lang)
        } else {
            rdfService.serializeVersion(pathSegment, id, version, lang)
        }
        val response = ResponseEntity.ok().contentType(lang.mediaType())
        graph.contentLocation?.let { response.header(HttpHeaders.CONTENT_LOCATION, it) }
        return response.body(graph.body)
    }
}
