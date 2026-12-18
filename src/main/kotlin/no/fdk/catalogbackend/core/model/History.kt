package no.fdk.catalogbackend.core.model

import io.swagger.v3.oas.annotations.Parameter
import io.swagger.v3.oas.annotations.media.Schema
import jakarta.validation.constraints.Max
import jakarta.validation.constraints.Min
import java.time.Instant

@Schema(description = "One change to a resource, as a JSON Patch from the state before to the state after")
data class HistoryEntry(
    @field:Schema(description = "Id of the change")
    val id: String,
    @field:Schema(description = "Catalog of the changed resource")
    val catalogId: String,
    @field:Schema(description = "Id of the changed resource")
    val resourceId: String,
    @field:Schema(description = "Who made the change")
    val person: HistoryPerson,
    @field:Schema(description = "When the change was made")
    val datetime: Instant,
    @field:Schema(
        description = "RFC 6902 operations that turn the resource before the change into the resource after it, " +
            "with paths into the response shape (`/content/...`, `/version/number`)",
    )
    val operations: List<JsonPatchOperation>,
)

@Schema(description = "The user who made a change, as named by their token")
data class HistoryPerson(
    @field:Schema(description = "User id")
    val id: String,
    @field:Schema(description = "The user's email, when the token has one")
    val email: String?,
    @field:Schema(description = "The user's full name, when the token has one")
    val name: String?,
)

@Schema(description = "One page of changes")
data class HistoryPage(
    @field:Schema(description = "The changes of this page")
    val hits: List<HistoryEntry>,
    val page: PageMeta,
)

/** Query parameters of the history routes. */
data class HistoryPaging(
    @field:Parameter(description = "Zero-based page number")
    @field:Min(0)
    val page: Int = 0,
    @field:Parameter(description = "Changes per page, 1 to 100")
    @field:Min(1)
    @field:Max(100)
    val size: Int = 20,
    @field:Parameter(description = "`ASC` (oldest first) or `DESC` (newest first, the default), in any case")
    val sortOrder: SortDirection = SortDirection.DESC,
)
