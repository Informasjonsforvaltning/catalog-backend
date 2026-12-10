package no.fdk.catalogbackend.core.model

import io.swagger.v3.oas.annotations.media.Schema
import jakarta.validation.Valid

/**
 * The body that registers a resource: the subset of [ResourceResponse] a client may edit.
 */
open class ResourceRegistration<C : Any>(
    @field:Schema(description = "The first version's number; 0.1.0 when omitted")
    val version: VersionNumber? = null,
    @field:Valid
    val content: C,
)

data class VersionNumber(val number: SemVer)
