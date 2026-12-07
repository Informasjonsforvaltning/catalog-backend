package no.fdk.catalogbackend.core.persistence

import jakarta.persistence.Id
import jakarta.persistence.MappedSuperclass
import java.time.Instant

/**
 * Identity of a resource: what is the same for every version, plus its lifecycle state.
 * All content lives in the type's version table, see [ResourceVersionEntity].
 */
@MappedSuperclass
abstract class CatalogResourceEntity {
    /** Stable public id, shared by every version. */
    @Id
    var id: String = ""

    var catalogId: String = ""

    /** Whether the resource is publicly visible and harvested (false = never published, or withdrawn). */
    var published: Boolean = false

    /** Instant of the first successful publish of any version. */
    var publishedDate: Instant? = null

    var created: Instant = Instant.EPOCH

    var lastModified: Instant? = null

    /** Stable public URI. */
    var uri: String? = null

    /** The version served on the public RDF routes, null until the first publish. */
    var latestPublishedVersionId: String? = null
}
