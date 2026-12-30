-- Existing orders have no pickup contact. Account data must never be substituted.
ALTER TABLE customer_order ADD COLUMN contact_full_name VARCHAR(150) NULL;
ALTER TABLE customer_order ADD COLUMN contact_phone VARCHAR(10) NULL;
ALTER TABLE customer_order ADD COLUMN contact_email VARCHAR(254) NULL;
ALTER TABLE customer_order ADD COLUMN contact_note VARCHAR(500) NULL;
