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
ALTER TABLE fake_resources ADD CONSTRAINT uq_fake_resources_id_catalog UNIQUE (id, catalog_id);

CREATE TABLE fake_resource_versions (
    id             VARCHAR(255) NOT NULL PRIMARY KEY,
    resource_id    VARCHAR(255) NOT NULL,
    catalog_id     VARCHAR(50)  NOT NULL,
    version_major  INT          NOT NULL,
    version_minor  INT          NOT NULL,
    version_patch  INT          NOT NULL,
    published      BOOLEAN      NOT NULL DEFAULT FALSE,
    published_date TIMESTAMP WITH TIME ZONE,
    archived       BOOLEAN      NOT NULL DEFAULT FALSE,
    created        TIMESTAMP WITH TIME ZONE NOT NULL,
    last_modified  TIMESTAMP WITH TIME ZONE,
    data           JSONB,
    CONSTRAINT uq_fake_resource_versions_number UNIQUE (resource_id, version_major, version_minor, version_patch),
    CONSTRAINT uq_fake_resource_versions_resource_version UNIQUE (resource_id, id),
    CONSTRAINT fk_fake_resource_versions_resource
        FOREIGN KEY (resource_id, catalog_id) REFERENCES fake_resources (id, catalog_id) ON DELETE CASCADE
);

CREATE UNIQUE INDEX uq_fake_resource_versions_one_open ON fake_resource_versions (resource_id) WHERE NOT archived;
CREATE INDEX idx_fake_resource_versions_resource_published ON fake_resource_versions (resource_id, published);
CREATE INDEX idx_fake_resource_versions_catalog_id ON fake_resource_versions (catalog_id);

ALTER TABLE fake_resources ADD CONSTRAINT fk_fake_resources_latest_published
    FOREIGN KEY (id, latest_published_version_id) REFERENCES fake_resource_versions (resource_id, id);

-- A second fake type that archives versions on publish.
CREATE TABLE archiving_fake_resources (
    id                          VARCHAR(255) NOT NULL PRIMARY KEY,
    catalog_id                  VARCHAR(50)  NOT NULL,
    published                   BOOLEAN      NOT NULL DEFAULT FALSE,
    published_date              TIMESTAMP WITH TIME ZONE,
    created                     TIMESTAMP WITH TIME ZONE NOT NULL,
    last_modified               TIMESTAMP WITH TIME ZONE,
    uri                         VARCHAR(500),
    latest_published_version_id VARCHAR(255)
);

CREATE INDEX idx_archiving_fake_resources_catalog_id ON archiving_fake_resources (catalog_id);
CREATE INDEX idx_archiving_fake_resources_catalog_published ON archiving_fake_resources (catalog_id, published);
ALTER TABLE archiving_fake_resources ADD CONSTRAINT uq_archiving_fake_resources_id_catalog UNIQUE (id, catalog_id);

CREATE TABLE archiving_fake_resource_versions (
    id             VARCHAR(255) NOT NULL PRIMARY KEY,
    resource_id    VARCHAR(255) NOT NULL,
    catalog_id     VARCHAR(50)  NOT NULL,
    version_major  INT          NOT NULL,
    version_minor  INT          NOT NULL,
    version_patch  INT          NOT NULL,
    published      BOOLEAN      NOT NULL DEFAULT FALSE,
    published_date TIMESTAMP WITH TIME ZONE,
    archived       BOOLEAN      NOT NULL DEFAULT FALSE,
    created        TIMESTAMP WITH TIME ZONE NOT NULL,
    last_modified  TIMESTAMP WITH TIME ZONE,
    data           JSONB,
    CONSTRAINT uq_archiving_fake_resource_versions_number UNIQUE (resource_id, version_major, version_minor, version_patch),
    CONSTRAINT uq_archiving_fake_resource_versions_resource_version UNIQUE (resource_id, id),
    CONSTRAINT fk_archiving_fake_resource_versions_resource
        FOREIGN KEY (resource_id, catalog_id) REFERENCES archiving_fake_resources (id, catalog_id) ON DELETE CASCADE
);

CREATE UNIQUE INDEX uq_archiving_fake_resource_versions_one_open ON archiving_fake_resource_versions (resource_id) WHERE NOT archived;
CREATE INDEX idx_archiving_fake_resource_versions_resource_published ON archiving_fake_resource_versions (resource_id, published);
CREATE INDEX idx_archiving_fake_resource_versions_catalog_id ON archiving_fake_resource_versions (catalog_id);

ALTER TABLE archiving_fake_resources ADD CONSTRAINT fk_archiving_fake_resources_latest_published
    FOREIGN KEY (id, latest_published_version_id) REFERENCES archiving_fake_resource_versions (resource_id, id);
