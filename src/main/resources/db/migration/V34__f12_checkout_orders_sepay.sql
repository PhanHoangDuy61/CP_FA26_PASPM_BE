CREATE TABLE store_payment_account (
    store_id INT PRIMARY KEY,
    bank_code VARCHAR(32) NOT NULL,
    account_number VARCHAR(64) NOT NULL,
    account_name VARCHAR(160) NOT NULL,
    version BIGINT NOT NULL DEFAULT 0,
    created_at TIMESTAMP(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    updated_at TIMESTAMP(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    CONSTRAINT uq_store_payment_account_bank UNIQUE (bank_code, account_number),
    CONSTRAINT fk_store_payment_account_store FOREIGN KEY (store_id) REFERENCES store(store_id),
    CONSTRAINT ck_store_payment_account_version CHECK (version >= 0)
);

CREATE TABLE checkout_quote (
    quote_id BIGINT AUTO_INCREMENT PRIMARY KEY,
    store_id INT NOT NULL,
    customer_user_id INT NOT NULL,
    cart_id BIGINT NOT NULL,
    cart_version BIGINT NOT NULL,
    currency CHAR(3) NOT NULL DEFAULT 'VND',
    subtotal DECIMAL(24,2) NOT NULL,
    savings DECIMAL(24,2) NOT NULL,
    total_amount DECIMAL(24,2) NOT NULL,
    status VARCHAR(16) NOT NULL DEFAULT 'ACTIVE',
    quoted_at TIMESTAMP(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    expires_at TIMESTAMP(6) NOT NULL,
    CONSTRAINT uq_checkout_quote_store_id UNIQUE (store_id, quote_id),
    CONSTRAINT fk_checkout_quote_store FOREIGN KEY (store_id) REFERENCES store(store_id),
    CONSTRAINT fk_checkout_quote_customer FOREIGN KEY (customer_user_id) REFERENCES app_user(user_id),
    CONSTRAINT fk_checkout_quote_cart FOREIGN KEY (store_id, cart_id) REFERENCES shopping_cart(store_id, cart_id),
    CONSTRAINT ck_checkout_quote_status CHECK (status IN ('ACTIVE','CONSUMED','EXPIRED')),
    CONSTRAINT ck_checkout_quote_amounts CHECK (
        subtotal >= 0 AND savings >= 0 AND total_amount >= 0 AND total_amount = subtotal
    ),
    CONSTRAINT ck_checkout_quote_version CHECK (cart_version >= 0)
);

CREATE INDEX ix_checkout_quote_owner_expiry
    ON checkout_quote(store_id, customer_user_id, expires_at, quote_id);

CREATE TABLE checkout_quote_item (
    quote_item_id BIGINT AUTO_INCREMENT PRIMARY KEY,
    store_id INT NOT NULL,
    quote_id BIGINT NOT NULL,
    product_id INT NOT NULL,
    product_name VARCHAR(255) NOT NULL,
    quantity INT NOT NULL,
    unit_price DECIMAL(12,2) NOT NULL,
    discount_amount DECIMAL(24,2) NOT NULL,
    line_total DECIMAL(24,2) NOT NULL,
    CONSTRAINT fk_checkout_quote_item_quote FOREIGN KEY (store_id, quote_id)
        REFERENCES checkout_quote(store_id, quote_id),
    CONSTRAINT fk_checkout_quote_item_product FOREIGN KEY (store_id, product_id)
        REFERENCES product(store_id, product_id),
    CONSTRAINT ck_checkout_quote_item_values CHECK (
        quantity > 0 AND unit_price >= 0 AND discount_amount >= 0 AND line_total >= 0
    )
);

CREATE INDEX ix_checkout_quote_item_quote ON checkout_quote_item(store_id, quote_id, quote_item_id);

ALTER TABLE inventory_batch ADD CONSTRAINT uq_inventory_batch_id_product UNIQUE (batch_id, product_id);

CREATE TABLE customer_order (
    order_id BIGINT AUTO_INCREMENT PRIMARY KEY,
    store_id INT NOT NULL,
    customer_user_id INT NOT NULL,
    quote_id BIGINT NOT NULL,
    idempotency_key VARCHAR(128) NOT NULL,
    fulfillment_status VARCHAR(24) NOT NULL DEFAULT 'PENDING_PAYMENT',
    payment_status VARCHAR(24) NOT NULL DEFAULT 'UNPAID',
    currency CHAR(3) NOT NULL DEFAULT 'VND',
    subtotal DECIMAL(24,2) NOT NULL,
    savings DECIMAL(24,2) NOT NULL,
    total_amount DECIMAL(24,2) NOT NULL,
    paid_amount DECIMAL(24,2) NOT NULL DEFAULT 0,
    version BIGINT NOT NULL DEFAULT 0,
    created_at TIMESTAMP(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    expires_at TIMESTAMP(6) NOT NULL,
    completed_at TIMESTAMP(6) NULL,
    sales_transaction_id INT NULL,
    CONSTRAINT uq_customer_order_store_id UNIQUE (store_id, order_id),
    CONSTRAINT uq_customer_order_quote UNIQUE (store_id, quote_id),
    CONSTRAINT uq_customer_order_idempotency UNIQUE (store_id, customer_user_id, idempotency_key),
    CONSTRAINT uq_customer_order_sale UNIQUE (sales_transaction_id),
    CONSTRAINT fk_customer_order_store FOREIGN KEY (store_id) REFERENCES store(store_id),
    CONSTRAINT fk_customer_order_customer FOREIGN KEY (customer_user_id) REFERENCES app_user(user_id),
    CONSTRAINT fk_customer_order_quote FOREIGN KEY (store_id, quote_id)
        REFERENCES checkout_quote(store_id, quote_id),
    CONSTRAINT fk_customer_order_sale FOREIGN KEY (store_id, sales_transaction_id)
        REFERENCES sales_transaction(store_id, transaction_id),
    CONSTRAINT ck_customer_order_fulfillment CHECK (fulfillment_status IN (
        'PENDING_PAYMENT','CONFIRMED','PREPARING','READY','COMPLETED','CANCELLED','EXPIRED'
    )),
    CONSTRAINT ck_customer_order_payment CHECK (payment_status IN (
        'UNPAID','PAID','REVIEW_REQUIRED','PARTIALLY_REFUNDED','REFUNDED'
    )),
    CONSTRAINT ck_customer_order_amounts CHECK (
        subtotal >= 0 AND savings >= 0 AND total_amount >= 0 AND total_amount = subtotal
        AND paid_amount >= 0 AND paid_amount <= total_amount
    ),
    CONSTRAINT ck_customer_order_version CHECK (version >= 0)
);

CREATE INDEX ix_customer_order_customer ON customer_order(store_id, customer_user_id, created_at, order_id);
CREATE INDEX ix_customer_order_fulfillment ON customer_order(store_id, fulfillment_status, created_at, order_id);

CREATE TABLE customer_order_item (
    order_item_id BIGINT AUTO_INCREMENT PRIMARY KEY,
    store_id INT NOT NULL,
    order_id BIGINT NOT NULL,
    product_id INT NOT NULL,
    product_name VARCHAR(255) NOT NULL,
    quantity INT NOT NULL,
    unit_price DECIMAL(12,2) NOT NULL,
    actual_unit_price DECIMAL(12,2) NOT NULL,
    unit_cost DECIMAL(12,2) NOT NULL,
    discount_amount DECIMAL(24,2) NOT NULL DEFAULT 0,
    line_total DECIMAL(24,2) NOT NULL,
    CONSTRAINT fk_customer_order_item_order FOREIGN KEY (store_id, order_id)
        REFERENCES customer_order(store_id, order_id),
    CONSTRAINT fk_customer_order_item_product FOREIGN KEY (store_id, product_id)
        REFERENCES product(store_id, product_id),
    CONSTRAINT ck_customer_order_item_values CHECK (
        quantity > 0 AND unit_price >= 0 AND unit_cost >= 0
        AND discount_amount >= 0 AND line_total >= 0
    )
);

CREATE INDEX ix_customer_order_item_order ON customer_order_item(store_id, order_id, order_item_id);

CREATE TABLE customer_order_status_history (
    history_id BIGINT AUTO_INCREMENT PRIMARY KEY,
    store_id INT NOT NULL,
    order_id BIGINT NOT NULL,
    actor_user_id INT NULL,
    actor_type VARCHAR(16) NOT NULL DEFAULT 'USER',
    from_status VARCHAR(24) NOT NULL,
    to_status VARCHAR(24) NOT NULL,
    idempotency_key VARCHAR(128) NOT NULL,
    created_at TIMESTAMP(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    CONSTRAINT uq_order_status_idempotency UNIQUE (store_id, order_id, idempotency_key),
    CONSTRAINT fk_order_status_order FOREIGN KEY (store_id, order_id)
        REFERENCES customer_order(store_id, order_id),
    CONSTRAINT fk_order_status_actor FOREIGN KEY (actor_user_id) REFERENCES app_user(user_id),
    CONSTRAINT ck_order_status_actor CHECK (
        (actor_type='USER' AND actor_user_id IS NOT NULL) OR (actor_type='SYSTEM' AND actor_user_id IS NULL)
    )
);

CREATE TABLE inventory_reservation (
    reservation_id BIGINT AUTO_INCREMENT PRIMARY KEY,
    store_id INT NOT NULL,
    order_id BIGINT NOT NULL,
    status VARCHAR(16) NOT NULL DEFAULT 'HELD',
    created_at TIMESTAMP(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    expires_at TIMESTAMP(6) NOT NULL,
    version BIGINT NOT NULL DEFAULT 0,
    CONSTRAINT uq_inventory_reservation_order UNIQUE (store_id, order_id),
    CONSTRAINT uq_inventory_reservation_store_id UNIQUE (store_id, reservation_id),
    CONSTRAINT fk_inventory_reservation_order FOREIGN KEY (store_id, order_id)
        REFERENCES customer_order(store_id, order_id),
    CONSTRAINT ck_inventory_reservation_status CHECK (status IN ('HELD','CONSUMED','RELEASED','EXPIRED')),
    CONSTRAINT ck_inventory_reservation_version CHECK (version >= 0)
);

CREATE INDEX ix_inventory_reservation_expiry ON inventory_reservation(status, expires_at, reservation_id);

CREATE TABLE inventory_reservation_batch (
    allocation_id BIGINT AUTO_INCREMENT PRIMARY KEY,
    store_id INT NOT NULL,
    reservation_id BIGINT NOT NULL,
    product_id INT NOT NULL,
    batch_id INT NOT NULL,
    quantity INT NOT NULL,
    CONSTRAINT uq_reservation_batch UNIQUE (store_id, reservation_id, batch_id),
    CONSTRAINT fk_reservation_batch_reservation FOREIGN KEY (store_id, reservation_id)
        REFERENCES inventory_reservation(store_id, reservation_id),
    CONSTRAINT fk_reservation_batch_product FOREIGN KEY (store_id, product_id)
        REFERENCES product(store_id, product_id),
    CONSTRAINT fk_reservation_batch_batch FOREIGN KEY (batch_id, product_id)
        REFERENCES inventory_batch(batch_id, product_id),
    CONSTRAINT ck_reservation_batch_quantity CHECK (quantity > 0)
);

CREATE INDEX ix_reservation_batch_batch ON inventory_reservation_batch(batch_id, reservation_id);

CREATE TABLE payment_attempt (
    payment_attempt_id BIGINT AUTO_INCREMENT PRIMARY KEY,
    store_id INT NOT NULL,
    order_id BIGINT NOT NULL,
    customer_user_id INT NOT NULL,
    idempotency_key VARCHAR(128) NOT NULL,
    transfer_reference VARCHAR(80) NOT NULL,
    status VARCHAR(20) NOT NULL DEFAULT 'PENDING',
    amount DECIMAL(24,2) NOT NULL,
    created_at TIMESTAMP(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    expires_at TIMESTAMP(6) NOT NULL,
    provider_transaction_id VARCHAR(128) NULL,
    CONSTRAINT uq_payment_attempt_idempotency UNIQUE (store_id, order_id, idempotency_key),
    CONSTRAINT uq_payment_attempt_reference UNIQUE (transfer_reference),
    CONSTRAINT uq_payment_attempt_provider UNIQUE (provider_transaction_id),
    CONSTRAINT uq_payment_attempt_store_id UNIQUE (store_id, payment_attempt_id),
    CONSTRAINT fk_payment_attempt_order FOREIGN KEY (store_id, order_id)
        REFERENCES customer_order(store_id, order_id),
    CONSTRAINT fk_payment_attempt_customer FOREIGN KEY (customer_user_id) REFERENCES app_user(user_id),
    CONSTRAINT ck_payment_attempt_status CHECK (status IN ('PENDING','PAID','SUPERSEDED','EXPIRED','MANUAL_REVIEW')),
    CONSTRAINT ck_payment_attempt_amount CHECK (amount > 0)
);

CREATE INDEX ix_payment_attempt_order ON payment_attempt(store_id, order_id, created_at, payment_attempt_id);

CREATE TABLE sepay_webhook_event (
    webhook_event_id BIGINT AUTO_INCREMENT PRIMARY KEY,
    store_id INT NULL,
    provider_transaction_id VARCHAR(128) NULL,
    received_at TIMESTAMP(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    direction VARCHAR(16) NOT NULL,
    account_number VARCHAR(64) NULL,
    transfer_reference VARCHAR(128) NULL,
    amount DECIMAL(24,2) NOT NULL,
    status VARCHAR(20) NOT NULL DEFAULT 'RECEIVED',
    payload_sha256 CHAR(64) NOT NULL,
    processed_at TIMESTAMP(6) NULL,
    CONSTRAINT uq_sepay_provider_transaction UNIQUE (provider_transaction_id),
    CONSTRAINT uq_sepay_webhook_store_id UNIQUE (store_id, webhook_event_id),
    CONSTRAINT fk_sepay_webhook_store FOREIGN KEY (store_id) REFERENCES store(store_id),
    CONSTRAINT ck_sepay_webhook_direction CHECK (direction IN ('INCOMING','OUTGOING','UNKNOWN')),
    CONSTRAINT ck_sepay_webhook_status CHECK (status IN ('RECEIVED','PROCESSED','MANUAL_REVIEW','RESOLVED','REJECTED')),
    CONSTRAINT ck_sepay_webhook_amount CHECK (amount >= 0)
);

CREATE INDEX ix_sepay_webhook_store_status ON sepay_webhook_event(store_id, status, received_at, webhook_event_id);

CREATE TABLE payment_reconciliation (
    reconciliation_id BIGINT AUTO_INCREMENT PRIMARY KEY,
    webhook_event_id BIGINT NOT NULL,
    actor_user_id INT NOT NULL,
    resolution VARCHAR(20) NOT NULL,
    reason VARCHAR(1000) NOT NULL,
    reference VARCHAR(128) NULL,
    created_at TIMESTAMP(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    idempotency_key VARCHAR(128) NOT NULL,
    CONSTRAINT uq_payment_reconciliation_idempotency UNIQUE (webhook_event_id, idempotency_key),
    CONSTRAINT fk_payment_reconciliation_event FOREIGN KEY (webhook_event_id)
        REFERENCES sepay_webhook_event(webhook_event_id),
    CONSTRAINT fk_payment_reconciliation_actor FOREIGN KEY (actor_user_id) REFERENCES app_user(user_id),
    CONSTRAINT ck_payment_reconciliation_resolution CHECK (resolution IN ('ACKNOWLEDGED','DISMISSED'))
);

CREATE TABLE manual_refund (
    refund_id BIGINT AUTO_INCREMENT PRIMARY KEY,
    store_id INT NOT NULL,
    order_id BIGINT NOT NULL,
    actor_user_id INT NOT NULL,
    amount DECIMAL(24,2) NOT NULL,
    reason VARCHAR(1000) NOT NULL,
    reference VARCHAR(128) NOT NULL,
    idempotency_key VARCHAR(128) NOT NULL,
    created_at TIMESTAMP(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    CONSTRAINT uq_manual_refund_reference UNIQUE (store_id, reference),
    CONSTRAINT uq_manual_refund_idempotency UNIQUE (store_id, order_id, idempotency_key),
    CONSTRAINT fk_manual_refund_order FOREIGN KEY (store_id, order_id)
        REFERENCES customer_order(store_id, order_id),
    CONSTRAINT fk_manual_refund_actor FOREIGN KEY (actor_user_id) REFERENCES app_user(user_id),
    CONSTRAINT ck_manual_refund_amount CHECK (amount > 0)
);

CREATE INDEX ix_manual_refund_order ON manual_refund(store_id, order_id, created_at, refund_id);

ALTER TABLE transaction_item DROP INDEX uq_transaction_item_transaction_product;
