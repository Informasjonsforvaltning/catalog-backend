package no.fdk.catalogbackend.core.web

import no.fdk.catalogbackend.core.model.SortDirection
import org.springframework.core.convert.converter.Converter
import org.springframework.stereotype.Component

/** Reads `ASC` / `DESC` query parameters in any case. */
@Component
class SortDirectionConverter : Converter<String, SortDirection> {
    override fun convert(source: String): SortDirection = SortDirection.valueOf(source.trim().uppercase())
}
