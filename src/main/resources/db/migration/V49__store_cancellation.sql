ALTER TABLE customer_order_status_history ADD COLUMN cancellation_reason VARCHAR(20) NULL;
ALTER TABLE customer_order_status_history ADD COLUMN cancellation_note VARCHAR(200) NULL;
ALTER TABLE customer_order_status_history ADD CONSTRAINT ck_store_cancellation CHECK (
    (cancellation_reason IS NULL AND cancellation_note IS NULL)
    OR (cancellation_reason IS NOT NULL AND to_status='CANCELLED' AND actor_type='USER'
        AND cancellation_reason IN ('OUT_OF_STOCK','CUSTOMER_REQUEST','NOT_COLLECTED','OTHER')
        AND (cancellation_reason <> 'OTHER' OR (cancellation_note IS NOT NULL AND LENGTH(TRIM(cancellation_note))>0)))
);
CREATE INDEX ix_order_pending_expiry ON customer_order(fulfillment_status,expires_at,order_id);
