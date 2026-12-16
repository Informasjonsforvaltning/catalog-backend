package no.fdk.catalogbackend.core.search

import no.fdk.catalogbackend.core.spi.ResourceRegistry
import org.springframework.stereotype.Component

/** Fails startup when a type's search definition names unmapped or wrongly typed paths. */
@Component
class SearchDefinitionValidator(registry: ResourceRegistry) {
    init {
        val invalid = registry.resourceTypes
            .associateWith { SearchMappings.problems(registry.searchDefinition(it)) }
            .filterValues { it.isNotEmpty() }
        require(invalid.isEmpty()) {
            val detail = invalid.entries.joinToString("; ") { (type, problems) -> "$type: ${problems.joinToString(", ")}" }
            "Invalid search definition: $detail"
        }
    }
}
