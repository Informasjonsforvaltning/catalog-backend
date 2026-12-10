# CLAUDE.md

Guidance for humans and AI agents working in this repository.

## Stack

- Kotlin / Java / Spring Boot / Maven (`finalName=app`)
- PostgreSQL + JPA + Flyway (`ddl-auto: validate` in every profile)
- Jena for RDF; springdoc for OpenAPI (no hand-maintained `specification.yaml`)
- Tests: JUnit `@Tag("unit")` → Surefire, `@Tag("integration")` → Failsafe; JaCoCo merges to `./target/site/jacoco/jacoco.xml`

```bash
mvn spring-boot:run
mvn clean verify          # ktlint + unit + integration (Testcontainers Postgres)
mvn ktlint:format
```

Local API docs: http://localhost:8080/swagger-ui/index.html

## Role vocabulary

JWT claim `authorities` (comma-delimited, no prefix). SpEL constants live in `security/Authorities.kt`:

| Authority | Meaning |
|---|---|
| `system:root:admin` | Platform admin (sees all catalogs on `/catalogs/count`) |
| `organization:{catalogId}:admin` | Org admin for that catalog |
| `organization:{catalogId}:write` | Create / patch / delete / publish / unpublish |
| `organization:{catalogId}:read` | Read JSON APIs for that catalog |

Public (no token): `GET /graphs/**`, actuator `/ping` `/ready` `/prometheus`, swagger/OpenAPI.

## Architecture

Feature-first packaging with an enforced dependency direction:

```
no.fdk.catalogbackend
├── config/ security/ exception/     # cross-cutting
├── core/                            # mechanism only — never names a concrete type or table
│   ├── model/ spi/ persistence/ service/
│   ├── publication/ rdf/ web/
└── resource/<type>/                 # one self-contained package per resource type
```

**Invariant (enforced by `ArchitectureTest`):**

- `core..` must not depend on `resource..`
- Resource types must not depend on each other
- Only `resource..` may declare `@Entity` / `@Table`
- Controllers live in `core.web` or `resource..`
- Core reaches storage through `ResourceStore` / `ResourceVersionStore`, never `*Repository`

Core owns CRUD/patch/publish/RDF *pipelines*. Features own meaning: domain fields, validation, RDF vocabulary/mapping, harvest metadata (`ResourceTypeMetadata`), and the physical table.

`ResourceType` is a value class (`ResourceType("INFORMATION_MODEL")`), declared as a constant in the feature package — **not** an enum in core. Adding a type requires **zero core edits**.

Startup: `ResourceRegistry` fails fast if a type is missing store / version store / metadata / mapper / RDF writer, or if two types claim the same `pathSegment`.

## Canonical tables: identity + versions

Every resource type has **two** tables. The identity table holds what is the same for every version (stable id, catalog, URI, created) plus lifecycle state; it has **no** content column. The version table holds all content, one row per version. Timestamps are `WITH TIME ZONE` — Hibernate maps `Instant` to `TIMESTAMP_UTC`.

```sql
CREATE TABLE <table> (
    id                          VARCHAR(255) NOT NULL PRIMARY KEY,   -- stable public id
    catalog_id                  VARCHAR(50)  NOT NULL,
    published                   BOOLEAN      NOT NULL DEFAULT FALSE, -- visible/harvested; false = never published or withdrawn
    published_date              TIMESTAMP WITH TIME ZONE,            -- first publish of any version
    created                     TIMESTAMP WITH TIME ZONE NOT NULL,
    last_modified               TIMESTAMP WITH TIME ZONE,
    uri                         VARCHAR(500),                        -- stable public URI
    latest_published_version_id VARCHAR(255)                         -- version served on the public RDF routes
);
CREATE INDEX idx_<table>_catalog_id ON <table> (catalog_id);
CREATE INDEX idx_<table>_catalog_published ON <table> (catalog_id, published);
ALTER TABLE <table> ADD CONSTRAINT uq_<table>_id_catalog UNIQUE (id, catalog_id);  -- target of fk_<table>_versions_resource

CREATE TABLE <table>_versions (
    id             VARCHAR(255) NOT NULL PRIMARY KEY,
    resource_id    VARCHAR(255) NOT NULL,
    catalog_id     VARCHAR(50)  NOT NULL,                            -- copied from the resource, never changed
    version_major  INT          NOT NULL,
    version_minor  INT          NOT NULL,
    version_patch  INT          NOT NULL,
    published      BOOLEAN      NOT NULL DEFAULT FALSE,              -- this version has been published
    published_date TIMESTAMP WITH TIME ZONE,                         -- first publish of this version
    archived       BOOLEAN      NOT NULL DEFAULT FALSE,              -- frozen; never reset, survives unpublish
    created        TIMESTAMP WITH TIME ZONE NOT NULL,
    last_modified  TIMESTAMP WITH TIME ZONE,
    data           JSONB,                                            -- all content
    CONSTRAINT uq_<table>_versions_number UNIQUE (resource_id, version_major, version_minor, version_patch),
    CONSTRAINT uq_<table>_versions_resource_version UNIQUE (resource_id, id),  -- target of fk_<table>_latest_published
    CONSTRAINT fk_<table>_versions_resource                                    -- version's catalog_id must match its resource's
        FOREIGN KEY (resource_id, catalog_id) REFERENCES <table> (id, catalog_id) ON DELETE CASCADE
);
CREATE UNIQUE INDEX uq_<table>_versions_one_open ON <table>_versions (resource_id) WHERE NOT archived;  -- at most one open version
CREATE INDEX idx_<table>_versions_resource_published ON <table>_versions (resource_id, published);
CREATE INDEX idx_<table>_versions_catalog_id ON <table>_versions (catalog_id);
ALTER TABLE <table> ADD CONSTRAINT fk_<table>_latest_published
    FOREIGN KEY (id, latest_published_version_id) REFERENCES <table>_versions (resource_id, id);  -- own versions only
```

- The **current** version is the highest version number; it is what the JSON API reads and patches. Register creates `0.1.0` unless the registration body supplies `version.number`.
- Publish marks the current version published and points `latest_published_version_id` at it. The composite FK guarantees the pointer names one of the resource's **own** versions; never relax it to `(latest_published_version_id) → <table>_versions (id)`. Likewise `fk_<table>_versions_resource` keeps a version's copied `catalog_id` equal to its resource's; never relax it to `(resource_id) → <table> (id)`. Unpublish only clears the resource's `published`; versions and the pointer are kept.
- `publishedDate` (on both tables) is the instant of the **first** publish; it is retained across unpublish/republish.
- Postgres `timestamptz` is microsecond-precision — core truncates `Instant.now()` to micros before persist (`CatalogResourceService.now()`).
- The version number lives in the three INT columns, never in `data`. A new number must be higher than every other version of the resource, and an archived version's number never changes.

### Archiving (per type: `ResourceTypeMetadata.archivable`, default `false`)

- **Non-archivable** types (information models) have one version, edited in place before and after publish; patching the published version triggers harvest.
- **Archivable** types (concepts, later): publish always sets `archived = true` on the version and turns an open `0.x.y` into `1.0.0`. Unpublish leaves versions archived.
  - A version can also be archived without publishing (`POST /{id}/archive`); it keeps its number, and publishing it later serves it unchanged. Archiving a non-archivable type is a 400, and so is archiving an archived version.
  - An archived version is frozen: a patch may only touch the mapper's `mutableAfterArchivePaths` (`/content/...` working fields that must never be written to RDF; never `/version/number`), and does not trigger harvest.
  - `POST /{id}/versions` creates the **next version**: a copy of the current archived version with patch + 1. While an open version exists it is a 409 (the partial unique index is the backstop); on a non-archivable type it is a 400.
  - Publishing the next version archives it and moves `latest_published_version_id`; until then the public RDF stays on the archived version.
  - `DELETE /{id}/versions/{versionId}` deletes an open, never published version that is not the resource's only one; anything else is a 400.
  - A resource with an archived version cannot be deleted (400).

### JSON shape (every type)

Core builds every JSON response as `ResourceResponse<Values>`; the type's mapper only supplies `content`:

```json
{
  "id": "…", "catalogId": "…", "uri": "…", "created": "…", "lastModified": "…",
  "published": true, "publishedDate": "…", "latestPublishedVersionId": "…",
  "version": { "id": "…", "resourceId": "…", "number": "1.0.2", "published": false, "publishedDate": null,
               "archived": false, "latestPublished": false, "created": "…", "lastModified": "…" },
  "content": { "title": … }
}
```

- Top level: the resource identity and public state, identical whichever version is shown. `version`: that version's own state (a `ResourceVersionInfo`, the same object `GET /{id}/versions` lists). `content`: that version's content.
- Register body is `ResourceRegistration<Values>`: `{ "version"?: { "number": "1.2.0" }, "content": { … } }`.
- `SemVer` is always the string `major.minor.patch` in JSON (and in `?version=` on the RDF routes); the number lives only in the version columns, never in `content`.
- Each type declares concrete subclasses (`class XResponse(r: ResourceResponse<XValues>) : ResourceResponse<XValues>(r)`, `class XRegistration(…) : ResourceRegistration<XValues>(…)`, each with `@Schema(name = …)`) and uses them in its controller signatures, so the OpenAPI document gets named schemas.

### Version routes (every type)

- `GET /{id}/versions` lists every version, highest first, as `ResourceVersionInfo` (version id, number, `published`, `publishedDate`, `archived`, `latestPublished`, timestamps) without content. `READ` authority.
- `GET /{id}/versions/{versionId}` (the version's id, as listed by `GET /{id}/versions` — not its number) returns that version as a `ResourceResponse`, the same shape `GET /{id}` gives for the current one; 404 when the version is unknown or belongs to another resource. `READ` authority.

Type-specific columns/indexes may be added after these blocks. `@MappedSuperclass CatalogResourceEntity` / `ResourceVersionEntity` plus `ddl-auto: validate` catch type drift at startup.

## Adding a resource type

Checklist — one package, one migration (two tables), zero core edits:

1. Create `resource/<type>/` (and optionally `resource/<type>/rdf/`).
2. Declare `val MY_TYPE = ResourceType("MY_TYPE")` in that package.
3. Add Flyway migration `V<n>__create_<table>.sql` (in `src/main/resources/db/migration`, `n ≥ 2`) using the canonical identity and version blocks above. Test-only tables live in `src/test/resources/db/test-migration` and use versions below `V1` (`V0_<n>__…`) so they never collide with production migrations.
4. Persistence (declarative lines, identity and version side by side):
   - `@Entity @Table` entity extending `CatalogResourceEntity`, and one extending `ResourceVersionEntity`
   - repositories extending `CatalogResourceRepository<Entity>` and `ResourceVersionRepository<VersionEntity>`
   - `@Component` stores extending `JpaResourceStore<Entity>(MY_TYPE, repository, Entity::class, ::Entity)` and `JpaResourceVersionStore<VersionEntity>(MY_TYPE, repository, VersionEntity::class, ::VersionEntity)`
5. Implement beans:
   - `ResourceTypeMetadata` — `pathSegment`, `dataSourceType`, `harvestDataType`, and `archivable` when versions should be frozen (today: on publish, or on request)
   - `ResourceMapper<Values>` — `valuesClass` and version jsonb payload ↔ `Values` (content only; core builds the rest of the response); `mutableAfterArchivePaths` (`/content/...`) for an archivable type
   - `XResponse` / `XRegistration` concrete subclasses of `ResourceResponse` / `ResourceRegistration` for OpenAPI (see JSON shape)
   - `ResourceRdfWriter` — write a version's content into a Jena `Model` under the resource's stored `uri`, whichever version it is (URI resources, not blank nodes, for catalog and resource)
6. Thin `@RestController` under `/catalogs/{catalogId}/{pathSegment}` that delegates to `CatalogResourceOperations` (CRUD + publish/unpublish + `GET /{id}/versions[/{versionId}]`; `POST /{id}/archive`, `POST /{id}/versions` and `DELETE /{id}/versions/{versionId}` for an archivable type). Do **not** extend a Spring MVC base class for `@PreAuthorize` — use delegation.
7. Golden RDF fixtures under `src/test/resources` and isomorphism tests; contract/auth tests as needed.
8. Run `mvn clean verify`. If a contribution is missing, `ResourceRegistry` fails at context startup.

Publish/harvest wiring is automatic: first publish in a catalog for that type creates a harvest-admin datasource; subsequent publishes/unpublishes/patches (when published) trigger harvest via `HarvestCatalogEvent` after commit.

### Public RDF routes

- Catalog graph: `GET /graphs/catalogs/{catalogId}/{pathSegment}`
- Resource graph: `GET /graphs/{pathSegment}/{id}` (the latest published version)
- Version graph: `GET /graphs/{pathSegment}/{id}?version={major.minor.patch}` (one published version, selected by version number) — **archivable types only**. 400 on a non-archivable type (its single version is edited in place, so a number is no stable link) or when the number is not `major.minor.patch`; 404 when the resource is not published (never, or withdrawn) or the version was never published.
- For an archivable type, both resource and version graphs send `Content-Location: /graphs/{pathSegment}/{id}?version={number}` naming the version they hold (exposed to CORS). A non-archivable type sends none.

Every graph identifies the resource by the `uri` stored on its identity row: all versions share that one IRI, and no version-specific IRI is minted. The `version` query parameter selects which version's content is served; it is not part of the subject. The resource and version graphs hold only what the type's writer emits; core adds no version-link triples (each type decides whether and how to link versions). Open and archived-but-unpublished versions are never served.

Minted identifier IRIs use `application.resourceIdentifierHost` plus the type's `pathSegment` — not the `/graphs` API base.

## Conventions

- JSON Patch addresses the response shape and is an allow-list: an open version accepts `/content/**` and `/version/number`; an archived one only the mapper's `mutableAfterArchivePaths`. Everything else is a 400.
- Harvest-admin calls swallow failures (`runCatching`) so a harvest outage never fails the user request; RestTemplate has finite connect/read timeouts
- Prefer `@Transactional` on service methods that own the unit of work, not on `CatalogResourceOperations`
- Test packages mirror main packages; use the fake resource types under `testsupport/fake` (`FAKE`, and `ARCHIVING_FAKE` which is archivable) for type-agnostic core tests (they are component-scanned into integration tests)

## Deferred (do not invent here)

- catalog-history-service integration
- Pagination (siblings return `List<T>`; add in `ResourceStore` / service / operations when datasets migrate)
- RDF import
- Cross-type feeds beyond `/catalogs/count`
