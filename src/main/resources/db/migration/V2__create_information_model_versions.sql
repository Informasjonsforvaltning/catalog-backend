-- Moves information-model content into a version table. information_models keeps the identity
-- (stable id, catalog, URI, lifecycle state); every version row holds the content.

CREATE TABLE information_model_versions (
    id             VARCHAR(255) NOT NULL PRIMARY KEY,
    resource_id    VARCHAR(255) NOT NULL REFERENCES information_models (id) ON DELETE CASCADE,
    catalog_id     VARCHAR(50)  NOT NULL,
    version_major  INT          NOT NULL,
    version_minor  INT          NOT NULL,
    version_patch  INT          NOT NULL,
    published      BOOLEAN      NOT NULL DEFAULT FALSE,
    published_date TIMESTAMP WITH TIME ZONE,
    created        TIMESTAMP WITH TIME ZONE NOT NULL,
    last_modified  TIMESTAMP WITH TIME ZONE,
    data           JSONB,
    CONSTRAINT uq_information_model_versions_number UNIQUE (resource_id, version_major, version_minor, version_patch)
);

-- Until versions can be archived, every information model has exactly one version.
CREATE UNIQUE INDEX uq_information_model_versions_one_open ON information_model_versions (resource_id);
CREATE INDEX idx_information_model_versions_resource_published ON information_model_versions (resource_id, published);
CREATE INDEX idx_information_model_versions_catalog_id ON information_model_versions (catalog_id);

-- One version per model. The user-set data.version moves to the version columns (0.1.0 when absent).
INSERT INTO information_model_versions
    (id, resource_id, catalog_id, version_major, version_minor, version_patch,
     published, published_date, created, last_modified, data)
SELECT gen_random_uuid()::text,
       m.id,
       m.catalog_id,
       COALESCE((m.data -> 'version' ->> 'major')::int, 0),
       COALESCE((m.data -> 'version' ->> 'minor')::int, CASE WHEN m.data -> 'version' ->> 'major' IS NULL THEN 1 ELSE 0 END),
       COALESCE((m.data -> 'version' ->> 'patch')::int, 0),
       m.published_date IS NOT NULL,
       m.published_date,
       m.created,
       m.last_modified,
       COALESCE(m.data, '{}'::jsonb) - 'version'
FROM information_models m;

ALTER TABLE information_models
    ADD COLUMN latest_published_version_id VARCHAR(255)
        CONSTRAINT fk_information_models_latest_published REFERENCES information_model_versions (id);

UPDATE information_models m
SET latest_published_version_id = v.id
FROM information_model_versions v
WHERE v.resource_id = m.id
  AND v.published;
