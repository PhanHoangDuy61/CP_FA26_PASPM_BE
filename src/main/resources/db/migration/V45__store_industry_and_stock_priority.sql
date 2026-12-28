ALTER TABLE store ADD COLUMN industry VARCHAR(20) NOT NULL DEFAULT 'FOOD_BEVERAGE';
ALTER TABLE store ADD CONSTRAINT ck_store_industry CHECK
    (industry IN ('FOOD_BEVERAGE','COSMETICS','FASHION','ELECTRONICS','HOUSEHOLD','OTHER'));

ALTER TABLE product ADD COLUMN stock_priority DECIMAL(7,6) NOT NULL DEFAULT 0;
ALTER TABLE product ADD COLUMN stock_priority_version BIGINT NOT NULL DEFAULT 1;
ALTER TABLE product ADD COLUMN stock_priority_updated_by INT NULL;
ALTER TABLE product ADD COLUMN stock_priority_updated_at TIMESTAMP(6) NULL;
ALTER TABLE product ADD CONSTRAINT ck_stock_priority CHECK (stock_priority BETWEEN 0 AND 1);
ALTER TABLE product ADD CONSTRAINT fk_stock_priority_actor FOREIGN KEY (stock_priority_updated_by) REFERENCES app_user(user_id);

-- Null pairs belong to historical matrices. Never backfill from live products.
ALTER TABLE utility_matrix_item ADD COLUMN priority_source VARCHAR(6) NULL;
ALTER TABLE utility_matrix_item ADD COLUMN priority_value DECIMAL(19,18) NULL;
ALTER TABLE utility_matrix_item ADD CONSTRAINT ck_matrix_priority CHECK (
    (priority_source IS NULL AND priority_value IS NULL) OR
    (priority_source IS NOT NULL AND priority_source IN ('EXPIRY','STOCK')
        AND priority_value IS NOT NULL AND priority_value BETWEEN 0 AND 1));
