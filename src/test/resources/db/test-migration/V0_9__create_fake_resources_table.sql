-- Test scope only. Mirrors the canonical identity and version blocks.
CREATE TABLE fake_resources (
    id                          VARCHAR(255) NOT NULL PRIMARY KEY,
    catalog_id                  VARCHAR(50)  NOT NULL,
    published                   BOOLEAN      NOT NULL DEFAULT FALSE,
    published_date              TIMESTAMP WITH TIME ZONE,
    created                     TIMESTAMP WITH TIME ZONE NOT NULL,
    last_modified               TIMESTAMP WITH TIME ZONE,
    uri                         VARCHAR(500),
    latest_published_version_id VARCHAR(255)
);

CREATE INDEX idx_fake_resources_catalog_id ON fake_resources (catalog_id);
CREATE INDEX idx_fake_resources_catalog_published ON fake_resources (catalog_id, published);

CREATE TABLE fake_resource_versions (
    id             VARCHAR(255) NOT NULL PRIMARY KEY,
    resource_id    VARCHAR(255) NOT NULL REFERENCES fake_resources (id) ON DELETE CASCADE,
    catalog_id     VARCHAR(50)  NOT NULL,
    version_major  INT          NOT NULL,
    version_minor  INT          NOT NULL,
    version_patch  INT          NOT NULL,
    published      BOOLEAN      NOT NULL DEFAULT FALSE,
    published_date TIMESTAMP WITH TIME ZONE,
    created        TIMESTAMP WITH TIME ZONE NOT NULL,
    last_modified  TIMESTAMP WITH TIME ZONE,
    data           JSONB,
    CONSTRAINT uq_fake_resource_versions_number UNIQUE (resource_id, version_major, version_minor, version_patch)
);

CREATE UNIQUE INDEX uq_fake_resource_versions_one_open ON fake_resource_versions (resource_id);
CREATE INDEX idx_fake_resource_versions_resource_published ON fake_resource_versions (resource_id, published);
CREATE INDEX idx_fake_resource_versions_catalog_id ON fake_resource_versions (catalog_id);

ALTER TABLE fake_resources ADD CONSTRAINT fk_fake_resources_latest_published
    FOREIGN KEY (latest_published_version_id) REFERENCES fake_resource_versions (id);
