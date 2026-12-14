-- Additive token storage; no accounts or existing records are modified.
CREATE TABLE account_action_tokens (
  token_hash CHAR(64) NOT NULL PRIMARY KEY,
  user_id BIGINT NOT NULL,
  purpose VARCHAR(32) NOT NULL,
  expires_at DATETIME(6) NOT NULL,
  consumed_at DATETIME(6),
  CONSTRAINT fk_action_token_user FOREIGN KEY (user_id) REFERENCES users(id),
  INDEX idx_action_token_user (user_id)
) ENGINE=InnoDB;
