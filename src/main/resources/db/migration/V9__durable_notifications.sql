-- Transactional website notifications and email outbox. No clinical text or tokens.
CREATE TABLE notification_preferences (
  user_id BIGINT NOT NULL PRIMARY KEY,
  urgent_opt_in BOOLEAN NOT NULL DEFAULT FALSE,
  reminder_opt_in BOOLEAN NOT NULL DEFAULT FALSE,
  language VARCHAR(2) NOT NULL DEFAULT 'en',
  updated_at DATETIME(6) NOT NULL,
  CONSTRAINT fk_notification_preferences_user FOREIGN KEY (user_id) REFERENCES users(id),
  CONSTRAINT ck_notification_language CHECK (language IN ('en','my'))
) ENGINE=InnoDB;

CREATE TABLE notifications (
  id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
  recipient_id BIGINT NOT NULL,
  event_key VARCHAR(160) NOT NULL,
  kind VARCHAR(20) NOT NULL,
  source_id BIGINT NOT NULL,
  status_code VARCHAR(64) NOT NULL,
  contact_phone VARCHAR(20) NULL,
  language VARCHAR(2) NOT NULL,
  created_at DATETIME(6) NOT NULL,
  read_at DATETIME(6) NULL,
  delivery_state VARCHAR(20) NOT NULL DEFAULT 'PENDING',
  attempts INT NOT NULL DEFAULT 0,
  claimed_at DATETIME(6) NULL,
  claim_token VARCHAR(36) NULL,
  sent_at DATETIME(6) NULL,
  failure_code VARCHAR(40) NULL,
  CONSTRAINT fk_notification_recipient FOREIGN KEY (recipient_id) REFERENCES users(id),
  CONSTRAINT uq_notification_event UNIQUE (recipient_id, event_key),
  CONSTRAINT ck_notification_kind CHECK (kind IN ('REQUEST','DONATION','URGENT','REMINDER','SUPPORT')),
  CONSTRAINT ck_notification_delivery CHECK (delivery_state IN ('PENDING','SENDING','SENT','FAILED','UNKNOWN','SUPPRESSED')),
  CONSTRAINT ck_notification_attempts CHECK (attempts >= 0),
  INDEX ix_notification_inbox (recipient_id, id),
  INDEX ix_notification_queue (delivery_state, id)
) ENGINE=InnoDB;

CREATE TABLE notification_delivery_audit (
  id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
  notification_id BIGINT NOT NULL,
  actor_id BIGINT NOT NULL,
  action VARCHAR(30) NOT NULL,
  reason VARCHAR(500) NOT NULL,
  created_at DATETIME(6) NOT NULL,
  CONSTRAINT fk_notification_audit_notification FOREIGN KEY (notification_id) REFERENCES notifications(id),
  CONSTRAINT fk_notification_audit_actor FOREIGN KEY (actor_id) REFERENCES users(id)
) ENGINE=InnoDB;
