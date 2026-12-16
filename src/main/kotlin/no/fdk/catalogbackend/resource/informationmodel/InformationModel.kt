package no.fdk.catalogbackend.resource.informationmodel

import io.swagger.v3.oas.annotations.media.Schema
import no.fdk.catalogbackend.core.model.ContactPoint
import no.fdk.catalogbackend.core.model.LocalizedStrings
import no.fdk.catalogbackend.core.model.ResourceRegistration
import no.fdk.catalogbackend.core.model.ResourceRelation
import no.fdk.catalogbackend.core.model.ResourceResponse
import no.fdk.catalogbackend.core.model.SearchPage
import no.fdk.catalogbackend.core.model.VersionNumber

data class ModelDocument(
    val title: LocalizedStrings? = null,
    val language: String? = null,
    val format: String? = null,
    val seeAlso: String? = null,
)

@Schema(description = "Information-model content, stored per version (jsonb payload)")
data class InformationModelValues(
    val title: LocalizedStrings? = null,
    val description: LocalizedStrings? = null,
    val contactPoints: List<ContactPoint>? = null,
    @field:Schema(description = "Model maturity status (adms:status). URI from the EU Product status vocabulary.")
    val status: String? = null,
    @field:Schema(description = "Homepage for the information model (foaf:homepage). URI of a document with more information.")
    val homepage: String? = null,
    @field:Schema(description = "Creator of the information model (dct:creator). URI of an agent.")
    val creator: String? = null,
    @field:Schema(description = "Subjects of the information model (dct:subject). URIs of concepts or themes.")
    val subjects: List<String>? = null,
    @field:Schema(description = "Relations to other information models, type is the predicate URI and source is the related model URI.")
    val relations: List<ResourceRelation>? = null,
    @field:Schema(description = "Representations of the information model.")
    val hasFormat: List<ModelDocument>? = null,
    val issued: String? = null,
    val modified: String? = null,
)

/** Concrete so OpenAPI names the schema. */
@Schema(name = "InformationModel", description = "An information model: identity, one version and its content")
class InformationModelResponse(response: ResourceResponse<InformationModelValues>) : ResourceResponse<InformationModelValues>(response)

/** Concrete so OpenAPI names the schema. */
@Schema(name = "InformationModelSearchPage", description = "One page of information models matching a search")
class InformationModelSearchPage(page: SearchPage<InformationModelResponse>) : SearchPage<InformationModelResponse>(page)

/** Concrete so OpenAPI names the schema. */
@Schema(name = "InformationModelRegistration", description = "Registers an information model")
class InformationModelRegistration(version: VersionNumber? = null, content: InformationModelValues) :
    ResourceRegistration<InformationModelValues>(version, content)
