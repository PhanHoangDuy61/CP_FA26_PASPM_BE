ALTER TABLE customer_order ADD COLUMN payment_method VARCHAR(20) NULL;
ALTER TABLE customer_order ADD CONSTRAINT ck_order_method
    CHECK (payment_method IN ('PAY_AT_PICKUP','SEPAY_TRANSFER'));
ALTER TABLE customer_order ADD COLUMN sepay_mode VARCHAR(4) NULL;
ALTER TABLE customer_order ADD CONSTRAINT ck_order_sepay_mode CHECK (
    (payment_method='SEPAY_TRANSFER' AND sepay_mode IS NOT NULL AND sepay_mode IN ('TEST','LIVE'))
    OR (COALESCE(payment_method,'PAY_AT_PICKUP')='PAY_AT_PICKUP' AND sepay_mode IS NULL)
);
