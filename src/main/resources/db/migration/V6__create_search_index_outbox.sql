-- Resources whose search document must be written or deleted. One row per resource, repeated changes merge.
CREATE TABLE search_index_outbox (
    resource_type     VARCHAR(100)             NOT NULL,
    resource_id       VARCHAR(255)             NOT NULL,
    catalog_id        VARCHAR(50)              NOT NULL,
    enqueued_at       TIMESTAMP WITH TIME ZONE NOT NULL,
    first_enqueued_at TIMESTAMP WITH TIME ZONE NOT NULL,
    attempts          INT                      NOT NULL DEFAULT 0,
    next_attempt_at   TIMESTAMP WITH TIME ZONE NOT NULL,
    last_error        TEXT,
    PRIMARY KEY (resource_type, resource_id)
);
CREATE INDEX idx_search_index_outbox_next_attempt ON search_index_outbox (next_attempt_at);

-- External versions of search documents.
CREATE SEQUENCE search_index_version_seq;

CREATE TABLE search_index_rebuild_lease (
    resource_type VARCHAR(100)             NOT NULL PRIMARY KEY,
    owner         VARCHAR(36)              NOT NULL,
    expires_at    TIMESTAMP WITH TIME ZONE NOT NULL
);
