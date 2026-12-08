package no.fdk.catalogbackend.core.persistence

import jakarta.persistence.Id
import jakarta.persistence.MappedSuperclass
import no.fdk.catalogbackend.core.model.SemVer
import org.hibernate.annotations.JdbcTypeCode
import org.hibernate.type.SqlTypes
import java.time.Instant

/**
 * One version of a resource, holding all of its content.
 */
@MappedSuperclass
abstract class ResourceVersionEntity {
    @Id
    var id: String = ""

    /** Id of the owning [CatalogResourceEntity]. */
    var resourceId: String = ""

    /** Copied from the owning resource and never changed, so lookups need no join. */
    var catalogId: String = ""

    var versionMajor: Int = 0

    var versionMinor: Int = 1

    var versionPatch: Int = 0

    /** Whether this version has been published. */
    var published: Boolean = false

    /** Instant this version was first published. */
    var publishedDate: Instant? = null

    /** Only the internal paths of a resource may change on an archived version. */
    var archived: Boolean = false

    var created: Instant = Instant.EPOCH

    var lastModified: Instant? = null

    @JdbcTypeCode(SqlTypes.JSON)
    var data: Map<String, Any?>? = null

    var version: SemVer
        get() = SemVer(versionMajor, versionMinor, versionPatch)
        set(value) {
            versionMajor = value.major
            versionMinor = value.minor
            versionPatch = value.patch
        }
}
