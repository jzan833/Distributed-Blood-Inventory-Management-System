-- Additive only. Never invent a usability result or add stock for legacy completions.
ALTER TABLE blood_donations
  MODIFY COLUMN status VARCHAR(32) NOT NULL,
  MODIFY COLUMN rejection_reason VARCHAR(2000) NULL,
  ADD COLUMN preferred_time TIME NULL,
  ADD COLUMN proposed_date DATE NULL,
  ADD COLUMN proposed_time TIME NULL,
  ADD COLUMN completed_at DATETIME(6) NULL,
  ADD COLUMN collected_blood_type VARCHAR(20) NULL,
  ADD COLUMN check_result VARCHAR(20) NOT NULL DEFAULT 'NOT_RECORDED',
  ADD COLUMN checked_at DATETIME(6) NULL,
  ADD CONSTRAINT ck_donation_check CHECK (check_result IN ('NOT_RECORDED','AWAITING','PASSED','FAILED'));

CREATE TABLE donation_events (
  id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
  created_at DATETIME(6) NOT NULL, updated_at DATETIME(6) NOT NULL, version BIGINT NOT NULL,
  donation_id BIGINT NOT NULL, actor_id BIGINT NOT NULL,
  status VARCHAR(32) NOT NULL, action VARCHAR(40) NOT NULL, reason VARCHAR(2000) NOT NULL,
  CONSTRAINT fk_donation_event_donation FOREIGN KEY (donation_id) REFERENCES blood_donations(id),
  CONSTRAINT fk_donation_event_actor FOREIGN KEY (actor_id) REFERENCES users(id),
  INDEX ix_donation_timeline (donation_id, id)
) ENGINE=InnoDB;
