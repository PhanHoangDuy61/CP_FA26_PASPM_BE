-- DEC-20261130-04: a new campaign is created from one COMPLETED Analysis (mining run). The run is stored once, when the
-- campaign is inserted, and never updated. Campaigns created before this migration keep NULL: no provenance is invented.
-- The composite foreign key keeps the run in the same Store as the campaign (a NULL column is not checked).
ALTER TABLE campaign ADD COLUMN source_mining_run_id BIGINT NULL;
ALTER TABLE campaign ADD CONSTRAINT fk_campaign_source_run
    FOREIGN KEY (store_id, source_mining_run_id) REFERENCES mining_run(store_id, run_id);
CREATE INDEX ix_campaign_source_run ON campaign(store_id, source_mining_run_id);
