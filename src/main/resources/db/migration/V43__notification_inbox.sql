CREATE TABLE notification_inbox (
 notification_id BIGINT AUTO_INCREMENT PRIMARY KEY,
 recipient_id INT NOT NULL,
 recipient_role VARCHAR(32) NOT NULL,
 scope_id INT NOT NULL,
 event_key VARCHAR(160) NOT NULL,
 event_type VARCHAR(64) NOT NULL,
 title VARCHAR(160) NOT NULL,
 message VARCHAR(512) NOT NULL,
 entity_type VARCHAR(48) NOT NULL,
 entity_id BIGINT,
 store_id INT,
 is_read BOOLEAN NOT NULL DEFAULT FALSE,
 created_at TIMESTAMP(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
 UNIQUE(recipient_id,recipient_role,scope_id,event_type,event_key)
);
CREATE INDEX ix_notification_page ON notification_inbox(recipient_id,recipient_role,scope_id,created_at,notification_id);
CREATE INDEX ix_notification_read ON notification_inbox(recipient_id,recipient_role,scope_id,is_read,created_at,notification_id);
