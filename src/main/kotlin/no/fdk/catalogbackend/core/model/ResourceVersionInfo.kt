package no.fdk.catalogbackend.core.model

import io.swagger.v3.oas.annotations.media.Schema
import java.time.Instant

@Schema(description = "A version of a resource, including its id, number and lifecycle state")
data class ResourceVersionInfo(
    @field:Schema(description = "Version id, the {versionId} in GET /{id}/versions/{versionId}")
    val id: String,
    @field:Schema(description = "Id of the resource this version belongs to")
    val resourceId: String,
    @field:Schema(description = "Version number, major.minor.patch")
    val number: SemVer,
    @field:Schema(description = "Whether this version has been published")
    val published: Boolean,
    @field:Schema(description = "When this version was first published")
    val publishedDate: Instant?,
    @field:Schema(description = "Whether this version is archived")
    val archived: Boolean,
    @field:Schema(description = "Whether this is the latest published version")
    val latestPublished: Boolean,
    @field:Schema(description = "When this version was created")
    val created: Instant,
    @field:Schema(description = "Last change to this version")
    val lastModified: Instant?,
)
