CREATE TABLE resource_history (
    id            VARCHAR(255)             NOT NULL PRIMARY KEY,
    seq           BIGINT                   GENERATED ALWAYS AS IDENTITY,
    resource_type VARCHAR(100)             NOT NULL,
    catalog_id    VARCHAR(50)              NOT NULL,
    resource_id   VARCHAR(255)             NOT NULL,
    person_id     TEXT                     NOT NULL,
    person_email  TEXT,
    person_name   TEXT,
    datetime      TIMESTAMP WITH TIME ZONE NOT NULL,
    operations    JSONB                    NOT NULL
);
CREATE INDEX idx_resource_history_resource ON resource_history (resource_type, catalog_id, resource_id, seq);
CREATE INDEX idx_resource_history_catalog ON resource_history (resource_type, catalog_id, seq);
