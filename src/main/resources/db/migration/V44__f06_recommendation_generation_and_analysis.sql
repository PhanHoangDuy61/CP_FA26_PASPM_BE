-- DEC-20261228-01. Additive only: existing recommendation rows are never changed.
-- One row per effective generation of a mining run. An identical repeat (same rules, nothing created) adds no row.
CREATE TABLE recommendation_generation (
    generation_id BIGINT AUTO_INCREMENT PRIMARY KEY,
    store_id INT NOT NULL,
    run_id BIGINT NOT NULL,
    policy_version BIGINT NOT NULL,
    rule_version VARCHAR(80) NOT NULL,
    mined_group_count INT NOT NULL,
    created_by INT NOT NULL,
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT uq_rec_generation_store UNIQUE(store_id,generation_id),
    CONSTRAINT fk_rec_generation_run FOREIGN KEY(store_id,run_id) REFERENCES mining_run(store_id,run_id),
    CONSTRAINT fk_rec_generation_actor FOREIGN KEY(created_by) REFERENCES app_user(user_id),
    CONSTRAINT ck_rec_generation_counts CHECK(policy_version>0 AND mined_group_count>=0)
);
CREATE INDEX ix_rec_generation_run ON recommendation_generation(store_id,run_id,generation_id);
CREATE TABLE recommendation_generation_type (
    generation_id BIGINT NOT NULL,
    store_id INT NOT NULL,
    type VARCHAR(16) NOT NULL,
    created_count INT NOT NULL,
    reused_count INT NOT NULL,
    skipped_group_count INT NOT NULL,
    skipped_check_count INT NOT NULL,
    PRIMARY KEY(generation_id,type),
    CONSTRAINT fk_rec_generation_type FOREIGN KEY(store_id,generation_id) REFERENCES recommendation_generation(store_id,generation_id),
    CONSTRAINT ck_rec_generation_type CHECK(type IN ('BUNDLE','CROSS_SELL','FBT','BANNER')),
    CONSTRAINT ck_rec_generation_type_counts CHECK(created_count>=0 AND reused_count>=0 AND skipped_group_count>=0 AND skipped_check_count>=skipped_group_count)
);
CREATE TABLE recommendation_generation_skip (
    generation_id BIGINT NOT NULL,
    store_id INT NOT NULL,
    type VARCHAR(16) NOT NULL,
    reason VARCHAR(60) NOT NULL,
    group_count INT NOT NULL,
    check_count INT NOT NULL,
    PRIMARY KEY(generation_id,type,reason),
    CONSTRAINT fk_rec_generation_skip FOREIGN KEY(generation_id,type) REFERENCES recommendation_generation_type(generation_id,type),
    CONSTRAINT ck_rec_generation_skip_counts CHECK(group_count>0 AND check_count>=group_count)
);
-- Metrics derived from the frozen baskets and frozen weights of the recommendation's own snapshot.
-- group_hash identifies one group (snapshot, frozen input, threshold, utility, type, product set, anchor) without policy or rule version.
CREATE TABLE recommendation_analysis (
    recommendation_id BIGINT PRIMARY KEY,
    store_id INT NOT NULL,
    group_hash CHAR(64) NOT NULL,
    label VARCHAR(16) NOT NULL,
    metrics JSON NOT NULL,
    summary JSON NOT NULL,
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT fk_rec_analysis_rec FOREIGN KEY(store_id,recommendation_id) REFERENCES recommendation(store_id,recommendation_id),
    CONSTRAINT ck_rec_analysis_label CHECK(label IN ('HYBRID','BEHAVIOR','BUSINESS','VALUE_ONLY'))
);
CREATE INDEX ix_rec_analysis_group ON recommendation_analysis(store_id,group_hash,recommendation_id);
