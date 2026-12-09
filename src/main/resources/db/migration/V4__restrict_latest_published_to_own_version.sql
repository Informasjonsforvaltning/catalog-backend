-- The latest published version must belong to the same model.
ALTER TABLE information_model_versions
    ADD CONSTRAINT uq_information_model_versions_resource_version UNIQUE (resource_id, id);

ALTER TABLE information_models
    DROP CONSTRAINT fk_information_models_latest_published,
    ADD CONSTRAINT fk_information_models_latest_published
        FOREIGN KEY (id, latest_published_version_id) REFERENCES information_model_versions (resource_id, id);

-- The catalog_id in a version must match its containing identity.
ALTER TABLE information_models
    ADD CONSTRAINT uq_information_models_id_catalog UNIQUE (id, catalog_id);

ALTER TABLE information_model_versions
    DROP CONSTRAINT information_model_versions_resource_id_fkey,
    ADD CONSTRAINT fk_information_model_versions_resource
        FOREIGN KEY (resource_id, catalog_id) REFERENCES information_models (id, catalog_id) ON DELETE CASCADE;
