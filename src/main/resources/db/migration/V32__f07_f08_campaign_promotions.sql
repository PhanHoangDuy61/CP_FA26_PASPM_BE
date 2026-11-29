-- F07/F08 product and bundle promotions. F02 regular selling prices remain
-- authoritative and are never overwritten by a promotion.
ALTER TABLE layout_placement DROP CONSTRAINT ck_placement_zone;
ALTER TABLE layout_placement ADD CONSTRAINT ck_placement_zone
    CHECK(zone IN ('BASELINE','BANNER','BUNDLE','CROSS_SELL','FBT','PROMOTION'));

CREATE TABLE campaign_promotion (
    promotion_id BIGINT NOT NULL AUTO_INCREMENT,
    store_id INT NOT NULL,
    campaign_id BIGINT NOT NULL,
    promotion_type VARCHAR(16) NOT NULL,
    product_id INT NULL,
    layout_id BIGINT NOT NULL,
    block_no INT NOT NULL,
    discount_type VARCHAR(20) NOT NULL,
    discount_value DECIMAL(12,2) NOT NULL,
    reference_price DECIMAL(12,2) NULL,
    reference_cost DECIMAL(12,2) NULL,
    final_price DECIMAL(12,2) NULL,
    starts_at DATETIME(6) NOT NULL,
    ends_at DATETIME(6) NOT NULL,
    allow_below_cost BOOLEAN NOT NULL DEFAULT FALSE,
    below_cost_reason VARCHAR(1000) NULL,
    approved_by INT NULL,
    activated_at DATETIME(6) NULL,
    created_by INT NOT NULL,
    updated_by INT NOT NULL,
    version BIGINT NOT NULL DEFAULT 1,
    created_at DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    updated_at DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    PRIMARY KEY (promotion_id),
    CONSTRAINT uq_campaign_promotion_store_id UNIQUE (store_id,promotion_id),
    CONSTRAINT uq_campaign_promotion_store_campaign_id UNIQUE (store_id,campaign_id,promotion_id),
    CONSTRAINT fk_campaign_promotion_campaign FOREIGN KEY (store_id,campaign_id)
        REFERENCES campaign(store_id,campaign_id),
    CONSTRAINT fk_campaign_promotion_layout FOREIGN KEY (store_id,layout_id)
        REFERENCES storefront_layout(store_id,layout_id),
    CONSTRAINT fk_campaign_promotion_product FOREIGN KEY (store_id,product_id)
        REFERENCES product(store_id,product_id),
    CONSTRAINT fk_campaign_promotion_approver FOREIGN KEY (approved_by)
        REFERENCES app_user(user_id),
    CONSTRAINT fk_campaign_promotion_creator FOREIGN KEY (created_by)
        REFERENCES app_user(user_id),
    CONSTRAINT fk_campaign_promotion_updater FOREIGN KEY (updated_by)
        REFERENCES app_user(user_id),
    CONSTRAINT ck_campaign_promotion_type CHECK (promotion_type IN ('PRODUCT','BUNDLE')),
    CONSTRAINT ck_campaign_promotion_discount CHECK (discount_type IN ('PERCENT','FIXED_AMOUNT','FIXED_PRICE')),
    CONSTRAINT ck_campaign_promotion_value CHECK (discount_value >= 0),
    CONSTRAINT ck_campaign_promotion_version CHECK (version > 0),
    CONSTRAINT ck_campaign_promotion_dates CHECK (ends_at > starts_at),
    CONSTRAINT ck_campaign_promotion_target CHECK (
        (promotion_type='PRODUCT' AND product_id IS NOT NULL AND discount_type IN ('PERCENT','FIXED_AMOUNT')) OR
        (promotion_type='BUNDLE' AND product_id IS NULL AND discount_type IN ('PERCENT','FIXED_PRICE'))
    ),
    CONSTRAINT ck_campaign_promotion_frozen_price CHECK (
        (reference_price IS NULL AND reference_cost IS NULL AND final_price IS NULL AND activated_at IS NULL) OR
        (reference_price IS NOT NULL AND reference_cost IS NOT NULL AND final_price IS NOT NULL
            AND activated_at IS NOT NULL)
    ),
    CONSTRAINT ck_campaign_promotion_below_cost_reason CHECK (
        allow_below_cost=FALSE OR CHAR_LENGTH(TRIM(below_cost_reason)) > 0
    ),
    INDEX ix_campaign_promotion_campaign (store_id,campaign_id),
    INDEX ix_campaign_promotion_product_dates (store_id,product_id,starts_at,ends_at),
    INDEX ix_campaign_promotion_layout_block (store_id,layout_id,promotion_type,block_no)
);
