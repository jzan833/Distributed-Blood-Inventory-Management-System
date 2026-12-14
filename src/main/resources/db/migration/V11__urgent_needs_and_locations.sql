-- Additive T10 schema. Unknown locations are deliberately not inferred from legacy city.
ALTER TABLE hospitals ADD COLUMN region VARCHAR(100) NULL, ADD COLUMN township VARCHAR(100) NULL;
ALTER TABLE users ADD COLUMN region VARCHAR(100) NULL, ADD COLUMN township VARCHAR(100) NULL,
  MODIFY COLUMN blood_type VARCHAR(20) NULL;
CREATE INDEX ix_hospital_location ON hospitals(status, region, township);
CREATE INDEX ix_donor_location ON users(role_id, status, blood_type, region, township);

CREATE TABLE urgent_needs (
  id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
  hospital_id BIGINT NOT NULL,
  blood_type VARCHAR(20) NOT NULL,
  quantity INT NOT NULL,
  needed_date DATE NOT NULL,
  message VARCHAR(500) NOT NULL,
  target_scope VARCHAR(10) NOT NULL,
  target_region VARCHAR(100) NOT NULL,
  target_township VARCHAR(100) NULL,
  validity_hours INT NOT NULL DEFAULT 24,
  state VARCHAR(10) NOT NULL DEFAULT 'DRAFT',
  created_at DATETIME(6) NOT NULL,
  published_at DATETIME(6) NULL,
  expires_at DATETIME(6) NULL,
  closed_at DATETIME(6) NULL,
  last_sent_at DATETIME(6) NULL,
  send_sequence INT NOT NULL DEFAULT 0,
  CONSTRAINT fk_urgent_hospital FOREIGN KEY (hospital_id) REFERENCES hospitals(id),
  CONSTRAINT ck_urgent_quantity CHECK (quantity > 0),
  CONSTRAINT ck_urgent_validity CHECK (validity_hours > 0),
  CONSTRAINT ck_urgent_sequence CHECK (send_sequence >= 0),
  CONSTRAINT ck_urgent_state CHECK (state IN ('DRAFT','PUBLISHED','CLOSED')),
  CONSTRAINT ck_urgent_scope CHECK (target_scope IN ('REGION','TOWNSHIP')),
  INDEX ix_urgent_active (state, expires_at),
  INDEX ix_urgent_hospital (hospital_id, id)
) ENGINE=InnoDB;
