-- Synthetic-only private storage. No real intake or retention period is authorized.
-- No ON DELETE CASCADE: evidence lifecycle must be deliberate.
CREATE TABLE request_evidence (
  id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
  created_at DATETIME(6) NOT NULL,
  updated_at DATETIME(6) NOT NULL,
  version BIGINT NOT NULL,
  request_id BIGINT NOT NULL,
  content BLOB NOT NULL,
  CONSTRAINT uq_evidence_request UNIQUE (request_id),
  CONSTRAINT fk_evidence_request FOREIGN KEY (request_id) REFERENCES blood_requests(id),
  CONSTRAINT ck_evidence_size CHECK (OCTET_LENGTH(content) BETWEEN 1 AND 4096)
) ENGINE=InnoDB;
