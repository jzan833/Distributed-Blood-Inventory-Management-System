-- Additive upgrade: existing requests retain their status and never gain invented reservations.
ALTER TABLE blood_requests
  MODIFY COLUMN status VARCHAR(32) NOT NULL,
  ADD COLUMN quantity INT NOT NULL DEFAULT 1,
  ADD COLUMN region VARCHAR(100) NULL,
  ADD COLUMN needed_date DATE NULL,
  ADD COLUMN contact_phone VARCHAR(30) NULL,
  ADD COLUMN for_self BOOLEAN NOT NULL DEFAULT TRUE,
  ADD COLUMN synthetic_evidence BOOLEAN NOT NULL DEFAULT FALSE,
  ADD COLUMN evidence_required BOOLEAN NOT NULL DEFAULT FALSE,
  ADD COLUMN reserved_quantity INT NOT NULL DEFAULT 0,
  ADD COLUMN cancellation_requested BOOLEAN NOT NULL DEFAULT FALSE,
  ADD CONSTRAINT ck_request_quantity CHECK (quantity > 0),
  ADD CONSTRAINT ck_request_reserved CHECK (reserved_quantity >= 0 AND reserved_quantity <= quantity);

CREATE TABLE request_events (
  id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
  created_at DATETIME(6) NOT NULL, updated_at DATETIME(6) NOT NULL, version BIGINT NOT NULL,
  request_id BIGINT NOT NULL, actor_id BIGINT NOT NULL,
  status VARCHAR(32) NOT NULL, action VARCHAR(40) NOT NULL, reason VARCHAR(2000) NOT NULL,
  CONSTRAINT fk_request_event_request FOREIGN KEY (request_id) REFERENCES blood_requests(id),
  CONSTRAINT fk_request_event_actor FOREIGN KEY (actor_id) REFERENCES users(id),
  INDEX ix_request_event_timeline (request_id, id)
) ENGINE=InnoDB;
