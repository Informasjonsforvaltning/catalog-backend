# CLAUDE.md

Guidance for humans and AI agents working in this repository.

## Stack

- Kotlin / Java / Spring Boot / Maven (`finalName=app`)
- PostgreSQL + JPA + Flyway (`ddl-auto: validate` in every profile)
- Jena for RDF; springdoc for OpenAPI (no hand-maintained `specification.yaml`)
- Elasticsearch 9.5 for search (Boot's client)
- Tests: JUnit `@Tag("unit")` → Surefire, `@Tag("integration")` → Failsafe; JaCoCo merges to `./target/site/jacoco/jacoco.xml`

```bash
mvn spring-boot:run
mvn clean verify          # ktlint + unit + integration (Testcontainers Postgres + Elasticsearch)
mvn ktlint:format
```

Local API docs: http://localhost:8080/swagger-ui/index.html

## Role vocabulary

JWT claim `authorities` (comma-delimited, no prefix). SpEL constants live in `security/Authorities.kt`:

| Authority | Meaning |
|---|---|
| `system:root:admin` | Platform admin (sees all catalogs on `/catalogs/count`; `POST /search/reindex`) |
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
│   ├── history/ publication/ rdf/ search/ web/
└── resource/<type>/                 # one self-contained package per resource type
```

**Invariant (enforced by `ArchitectureTest`):**

- `core..` must not depend on `resource..`
- Resource types must not depend on each other
- Only `resource..` may declare `@Entity` / `@Table` (core's tables, `search_index_outbox`, `search_index_rebuild_lease` and `resource_history`, are plain JDBC)
- Controllers live in `core.web` or `resource..`
- Core reaches storage through `ResourceStore` / `ResourceVersionStore`, never `*Repository`

Core owns CRUD/patch/publish/RDF *pipelines*. Features own meaning: domain fields, validation, RDF vocabulary/mapping, harvest metadata (`ResourceTypeMetadata`), and the physical table.

`ResourceType` is a value class (`ResourceType("INFORMATION_MODEL")`), declared as a constant in the feature package — **not** an enum in core. Adding a type requires **zero core edits**.

Startup: `ResourceRegistry` fails fast if a type is missing store / version store / metadata / mapper / RDF writer / search definition, if two types claim the same `pathSegment`, or if one claims `history` (reserved for the history feed); `SearchDefinitionValidator` fails it if a search definition names unmapped or wrongly typed paths.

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
  - A version can also be archived without publishing (`POST /{id}/archive`); it keeps its number, and publishing it later serves it unchanged. Archiving checks the type's `validatePublishable` as publishing does, and publishing an archived version does not check it again. Archiving a non-archivable type is a 400, and so is archiving an archived version.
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
   - `XResponse` / `XRegistration` / `XSearchPage` concrete subclasses of `ResourceResponse` / `ResourceRegistration` / `SearchPage` for OpenAPI (see JSON shape)
   - `ResourceRdfWriter` — write a version's content into a Jena `Model` under the resource's stored `uri`, whichever version it is (URI resources, not blank nodes, for catalog and resource)
   - `ResourceSearchDefinition` — `contentMapping` (built with `SearchMappings`), `content(payload)`, `label(payload)`, `textFields` (each a `localizedText()` path, with phrase and prefix boosts) and named `filters` (`keyword()` / `bool()` paths). See Search.
6. Thin `@RestController` under `/catalogs/{catalogId}/{pathSegment}` that delegates to `CatalogResourceOperations` (CRUD + publish/unpublish + `GET /{id}/versions[/{versionId}]` + `POST /search` + `GET /suggestions`; `POST /{id}/archive`, `POST /{id}/versions` and `DELETE /{id}/versions/{versionId}` for an archivable type). Do **not** extend a Spring MVC base class for `@PreAuthorize` — use delegation.
   - `validate` (register, patch) checks every save; `validatePublishable` (publish, archive, patch) is the stricter rule a version must meet to go public or be frozen. Pass the same function to all three. It runs under the resource lock before anything is written: on publish unless the version is already archived, on archive, and on a patch of the version the public RDF routes serve (a published non-archivable resource). A frozen version is never checked again, so a later rule change never blocks publishing it. Example: `InformationModelValidator` requires a title, names by its patch path each URI, date, email or telephone the RDF writer would drop or mangle (URIs must also pass `String.isRdfIri()`, Jena's check, since RDF/XML rejects some IRIs Turtle only warns about), and, when nothing else is wrong, writes the content with the real writer to check it reads back as Turtle and RDF/XML (`Model.roundTripError(lang)`, which fails on parse errors and ignores warnings).
7. Golden RDF fixtures under `src/test/resources` and isomorphism tests; contract/auth tests as needed.
8. Run `mvn clean verify`. If a contribution is missing, `ResourceRegistry` fails at context startup.

History and its routes are automatic too: nothing to add per type (see History).

Publish/harvest wiring is automatic: first publish in a catalog for that type creates a harvest-admin datasource; subsequent publishes/unpublishes/patches (when published) trigger harvest via `HarvestCatalogEvent` after commit.

### Public RDF routes

- Catalog graph: `GET /graphs/catalogs/{catalogId}/{pathSegment}`
- Resource graph: `GET /graphs/{pathSegment}/{id}` (the latest published version)
- Version graph: `GET /graphs/{pathSegment}/{id}?version={major.minor.patch}` (one published version, selected by version number) — **archivable types only**. 400 on a non-archivable type (its single version is edited in place, so a number is no stable link) or when the number is not `major.minor.patch`; 404 when the resource is not published (never, or withdrawn) or the version was never published.
- For an archivable type, both resource and version graphs send `Content-Location: /graphs/{pathSegment}/{id}?version={number}` naming the version they hold (exposed to CORS). A non-archivable type sends none.

Every graph identifies the resource by the `uri` stored on its identity row: all versions share that one IRI, and no version-specific IRI is minted. The `version` query parameter selects which version's content is served; it is not part of the subject. The resource and version graphs hold only what the type's writer emits; core adds no version-link triples (each type decides whether and how to link versions). Open and archived-but-unpublished versions are never served.

Minted identifier IRIs use `application.resourceIdentifierHost` plus the type's `pathSegment` — not the `/graphs` API base.

## Search

One Elasticsearch document per resource, holding its current version. Core builds the document around the type's `content` (`SearchDocumentFactory`) and owns every query; the type only supplies its `ResourceSearchDefinition`.

- **Index:** clients only use the alias `{application.search.indexPrefix}-{pathSegment}` (prefix from env `SEARCH_INDEX_PREFIX`, default `catalog-backend`; give environments that share a cluster different prefixes). It points at one physical index `{alias}-{hash}-{millis}`, where the hash covers settings, mappings and `SearchIndexLayout.LAYOUT_VERSION`. Each physical index has its own write alias `{index}-write`. Mappings are `dynamic: strict`.
- **Rebuild** (`SearchIndexManager.rebuild`): fills a new index from Postgres, swaps the alias atomically, deletes every other index of the type. A failed rebuild deletes its new index unless the alias may already point at it. Runs on `POST /search/reindex[?type={pathSegment}]` (root admin, background, 202 with the types started; a type whose lease another instance holds is skipped, and 409 when every requested type is). A lease row in `search_index_rebuild_lease` (renewed after every page; a rebuild that loses it aborts without moving the alias) lets one instance rebuild a type at a time, and works behind a transaction-mode pooler. Bump `LAYOUT_VERSION` when changing what core puts around settings and mappings.
- **Startup and after** (`SearchIndexInitializer`, scheduled every `application.search.initializer.delay`): only creates the index of a type that has none, so a lost index is recreated on the next tick. An index of another hash is left in place with a warning (once per index), so instances of different versions never undo each other's index. A change to settings or mappings therefore ships with a `POST /search/reindex?type=` after the deploy; until then writes the old mapping rejects fail and retry in the outbox.
- **Outbox:** every mutating service method calls `SearchIndexQueue.enqueue` inside its transaction (it is `MANDATORY`); a new mutating method must too. `SearchIndexWorker` (scheduled; `application.search.worker.enabled`) claims rows with a lease, writes the current state, or a delete, to every write alias of the type with `require_alias`, and retries per row with backoff. Documents carry an external version from `search_index_version_seq`, taken after the claim and before the state is read (per page in a rebuild), so the write of the latest committed state always wins whatever the instances' clocks say.
- **Routes** (`READ`): `POST /catalogs/{catalogId}/{pathSegment}/search` with `{query, filters, sort, page, size}` returns `SearchPage` (`hits` + `page`); ES returns ids and hits are loaded from Postgres, so each equals `GET /{id}`. `size` ≤ 100, first 10 000 hits only. Filters: core's `published` on every type, plus the definition's own; unknown ones are a 400, and so is a value of the wrong type (a `bool()` path takes true or false, a `keyword()` path a string or a list of strings). `GET .../suggestions?q=&published=` returns up to 10 `Suggestion`s straight from the index's `label`. Filters, totals and suggestions follow the index, which lags Postgres by the outbox delay: a hit can briefly contradict its filter, a page can hold fewer than `size` hits, and a suggestion can name a resource just changed or deleted (documented in the OpenAPI texts; not re-checked). A failing Elasticsearch is a 503.
- Elasticsearch health is excluded from `/ready`: the outbox absorbs an outage. Metrics: `search.outbox.size`, `search.outbox.oldest.age` (from a row's first change; queueing it again keeps that and its failure count), and `search.outbox.failing` (rows that failed `application.search.worker.failingAfter` times or more, default 5; a row reaching it is logged as an error). Failing rows keep retrying at most every 5 minutes.
- **Tests:** every integration test imports `ElasticsearchTestcontainer` (one container per JVM, and it creates the indices when the context is ready; never close a context, e.g. `@DirtiesContext`, or the container stops). Tests drain the outbox themselves (`worker.drain()`, then refresh the alias). All contexts share the index and the token's catalog, so search tests tag their resources with a random word and clean up committed rows.

## History

Core keeps the change history of every resource (`core/history`), replacing catalog-history-service for the types migrated here. One plain-JDBC table, `resource_history`, keyed by `(resource_type, catalog_id, resource_id)`: history belongs to the resource, not to a version.

- **What an entry holds:** an RFC 6902 diff (jakarta `Json.createDiff`) between two snapshots `{version: {number}, content}` of a version, with content from the type's mapper, so paths match PATCH and the response shape (`/content/...`, `/version/number`). Nulls are dropped from both snapshots, so a field set to `null` is a `remove`. Plus the person and `datetime` (the change's `now()`, taken once the resource is locked).
- **When:** `ResourceHistoryRecorder.record` runs in the transaction of the change (`MANDATORY`): register (from `{version: {}, content: {}}`), patch (current version before → after), `POST /{id}/versions` (the archived version → its copy), `DELETE /{id}/versions/{versionId}` (the deleted version → the version that is current again) and publish (only an archivable type's `0.x.y → 1.0.0`). Published and archived state are never recorded, so archive and unpublish write nothing; an empty diff writes no entry. A new mutating method that changes a version's number or content must record too.
- **Ordering:** every change to an existing resource first takes `CatalogResourceService.lockForChange` (`SELECT … FOR UPDATE` on the identity row), so changes to one resource run in turn and each diff starts where the previous one ended; replaying a resource's history gives its current version. Entries are ordered by `seq` (an identity column, assigned at insert under that lock), never by `datetime`, which comes from the instance's clock. A patch reads, applies and writes under that lock (`update(…) { current -> VersionChange }`). A new mutating method must lock first too.
- **Deleting a resource** deletes its history in the same transaction.
- **Person:** from the token: `user_name` (else `sub`), `name`, `email`; any other authentication gives just its name. A change with no authenticated user throws `UnidentifiedUserException` (a 500), so service-level tests run as a user (`@WithMockUser`, or `asUser { }` from `testsupport/TestUser.kt` where MockMvc requests must stay anonymous).
- **Routes** (`ResourceHistoryController` → `ResourceHistoryService`, `READ`), each returning `HistoryPage` (`hits` + `page`) with the query parameters of `HistoryPaging`: `page`, `size` (1–100) and `sortOrder` (`SortDirection`: `ASC` | `DESC` in any case, via `SortDirectionConverter`; default `DESC`); a bad value is a 400:
  - `GET /catalogs/{catalogId}/history/{pathSegment}`: every resource of the type in the catalog. Not `/{pathSegment}/history`, which a type's `GET /{id}` outranks whenever its segment is long.
  - `GET /catalogs/{catalogId}/{pathSegment}/{id}/history` and `.../history/{historyId}` (a `HistoryEntry`): 404 when the resource is not in the catalog, or the entry is not the resource's.
- No backfill: resources migrated from elsewhere start with an empty history.

## Conventions

- JSON Patch addresses the response shape and is an allow-list: an open version accepts `/content/**` and `/version/number`; an archived one only the mapper's `mutableAfterArchivePaths`. Everything else is a 400.
- Harvest-admin calls swallow failures (`runCatching`) so a harvest outage never fails the user request; RestTemplate has finite connect/read timeouts
- Prefer `@Transactional` on service methods that own the unit of work, not on `CatalogResourceOperations`
- Test packages mirror main packages; use the fake resource types under `testsupport/fake` (`FAKE`, and `ARCHIVING_FAKE` which is archivable) for type-agnostic core tests (they are component-scanned into integration tests)

## Deferred (do not invent here)

- Pagination of `findAll` (siblings return `List<T>`; search is paged, add it in `ResourceStore` / service / operations when datasets migrate)
- RDF import
- Cross-type feeds beyond `/catalogs/count`
- Keyset paging of history (`count(*)` + `OFFSET` today, which slows on deep pages of a long catalog feed)
