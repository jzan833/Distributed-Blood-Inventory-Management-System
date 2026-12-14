-- Additive recovery audit. Stores token hash only, never the recovery token.
CREATE TABLE super_admin_recovery (
  token_hash CHAR(64) NOT NULL PRIMARY KEY,
  user_id BIGINT NOT NULL,
  replacement_email VARCHAR(255) NOT NULL,
  operator_id VARCHAR(100) NOT NULL,
  verification_method VARCHAR(20) NOT NULL,
  verification_note VARCHAR(500) NOT NULL,
  issued_at DATETIME(6) NOT NULL,
  completed_at DATETIME(6),
  CONSTRAINT fk_recovery_token FOREIGN KEY (token_hash) REFERENCES account_action_tokens(token_hash),
  CONSTRAINT fk_recovery_user FOREIGN KEY (user_id) REFERENCES users(id)
) ENGINE=InnoDB;
