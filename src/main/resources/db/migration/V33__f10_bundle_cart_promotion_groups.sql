-- Preserve each bundle-add attempt and its actual component contributions;
-- aggregated product cart lines remain the public cart view.
CREATE TABLE shopping_cart_bundle_group (
    bundle_group_id BIGINT NOT NULL AUTO_INCREMENT,
    store_id INT NOT NULL,
    cart_id BIGINT NOT NULL,
    campaign_id BIGINT NOT NULL,
    layout_id BIGINT NOT NULL,
    layout_version BIGINT NOT NULL,
    block_no INT NOT NULL,
    promotion_id BIGINT NULL,
    expected_component_count INT NOT NULL,
    complete BOOLEAN NOT NULL DEFAULT FALSE,
    created_at DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    PRIMARY KEY (bundle_group_id),
    CONSTRAINT uq_cart_bundle_group_store_id UNIQUE (store_id,bundle_group_id),
    CONSTRAINT fk_cart_bundle_group_cart FOREIGN KEY (store_id,cart_id)
        REFERENCES shopping_cart(store_id,cart_id),
    CONSTRAINT fk_cart_bundle_group_campaign FOREIGN KEY (store_id,campaign_id)
        REFERENCES campaign(store_id,campaign_id),
    CONSTRAINT fk_cart_bundle_group_layout FOREIGN KEY (store_id,campaign_id,layout_id)
        REFERENCES storefront_layout(store_id,campaign_id,layout_id),
    CONSTRAINT fk_cart_bundle_group_revision FOREIGN KEY (store_id,layout_id,layout_version)
        REFERENCES storefront_layout_revision(store_id,layout_id,version),
    CONSTRAINT fk_cart_bundle_group_promotion FOREIGN KEY (store_id,campaign_id,promotion_id)
        REFERENCES campaign_promotion(store_id,campaign_id,promotion_id),
    CONSTRAINT ck_cart_bundle_group_components CHECK (expected_component_count > 0),
    CONSTRAINT ck_cart_bundle_group_block CHECK (block_no > 0)
);

CREATE TABLE shopping_cart_bundle_component (
    store_id INT NOT NULL,
    bundle_group_id BIGINT NOT NULL,
    product_id INT NOT NULL,
    required_quantity INT NOT NULL,
    added_quantity INT NOT NULL DEFAULT 0,
    PRIMARY KEY (store_id,bundle_group_id,product_id),
    CONSTRAINT fk_cart_bundle_component_group FOREIGN KEY (store_id,bundle_group_id)
        REFERENCES shopping_cart_bundle_group(store_id,bundle_group_id),
    CONSTRAINT fk_cart_bundle_component_product FOREIGN KEY (store_id,product_id)
        REFERENCES product(store_id,product_id),
    CONSTRAINT ck_cart_bundle_component_required CHECK (required_quantity BETWEEN 1 AND 99),
    CONSTRAINT ck_cart_bundle_component_added CHECK (added_quantity BETWEEN 0 AND required_quantity)
);
