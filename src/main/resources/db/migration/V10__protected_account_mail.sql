-- Additive durable account delivery. Action-token validation continues to use hashes only.
CREATE TABLE account_mail_outbox (
  id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
  user_id BIGINT NOT NULL,
  token_hash CHAR(64) NOT NULL,
  purpose VARCHAR(32) NOT NULL,
  sealed_payload TEXT NULL,
  delivery_state VARCHAR(20) NOT NULL DEFAULT 'PENDING',
  attempts INT NOT NULL DEFAULT 0,
  created_at DATETIME(6) NOT NULL,
  claimed_at DATETIME(6) NULL,
  claim_token VARCHAR(36) NULL,
  sent_at DATETIME(6) NULL,
  failure_code VARCHAR(40) NULL,
  CONSTRAINT fk_account_mail_user FOREIGN KEY (user_id) REFERENCES users(id),
  CONSTRAINT fk_account_mail_token FOREIGN KEY (token_hash) REFERENCES account_action_tokens(token_hash),
  CONSTRAINT uq_account_mail_token UNIQUE (token_hash),
  CONSTRAINT ck_account_mail_purpose CHECK (purpose IN ('PASSWORD_SETUP','PASSWORD_RESET','EMAIL_RECOVERY')),
  CONSTRAINT ck_account_mail_state CHECK (delivery_state IN ('PENDING','SENDING','SENT','FAILED','UNKNOWN','SUPPRESSED')),
  CONSTRAINT ck_account_mail_attempts CHECK (attempts >= 0),
  INDEX ix_account_mail_queue (delivery_state,id)
) ENGINE=InnoDB;

CREATE TABLE account_mail_delivery_audit (
  id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
  delivery_id BIGINT NOT NULL,
  actor_id BIGINT NOT NULL,
  action VARCHAR(30) NOT NULL,
  reason VARCHAR(500) NOT NULL,
  created_at DATETIME(6) NOT NULL,
  CONSTRAINT fk_account_mail_audit_delivery FOREIGN KEY (delivery_id) REFERENCES account_mail_outbox(id),
  CONSTRAINT fk_account_mail_audit_actor FOREIGN KEY (actor_id) REFERENCES users(id)
) ENGINE=InnoDB;
