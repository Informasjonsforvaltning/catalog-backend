ALTER TABLE information_model_versions
    ADD COLUMN archived BOOLEAN NOT NULL DEFAULT FALSE;

-- At most one open (unarchived) version per resource, beside any number of archived ones.
DROP INDEX uq_information_model_versions_one_open;
CREATE UNIQUE INDEX uq_information_model_versions_one_open ON information_model_versions (resource_id) WHERE NOT archived;
