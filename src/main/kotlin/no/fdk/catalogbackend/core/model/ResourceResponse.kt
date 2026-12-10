package no.fdk.catalogbackend.core.model

import io.swagger.v3.oas.annotations.media.Schema
import java.time.Instant

/** A resource as the JSON API returns it. */
open class ResourceResponse<C : Any>(
    @field:Schema(description = "Stable public id")
    val id: String,
    val catalogId: String,
    @field:Schema(description = "Stable public URI")
    val uri: String?,
    val created: Instant,
    @field:Schema(description = "Last change to the resource or any of its versions")
    val lastModified: Instant?,
    @field:Schema(description = "Whether the resource is publicly visible")
    val published: Boolean,
    @field:Schema(description = "Instant of the first publish of any version")
    val publishedDate: Instant?,
    @field:Schema(description = "Id of the latest published version")
    val latestPublishedVersionId: String?,
    @field:Schema(description = "The version this response shows")
    val version: ResourceVersionInfo,
    @field:Schema(description = "The content of the relevant version")
    val content: C,
) {
    /** Copies [other], for a type's concrete subclass. */
    constructor(other: ResourceResponse<C>) : this(
        id = other.id,
        catalogId = other.catalogId,
        uri = other.uri,
        created = other.created,
        lastModified = other.lastModified,
        published = other.published,
        publishedDate = other.publishedDate,
        latestPublishedVersionId = other.latestPublishedVersionId,
        version = other.version,
        content = other.content,
    )
}
