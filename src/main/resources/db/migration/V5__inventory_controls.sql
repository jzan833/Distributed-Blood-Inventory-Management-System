ALTER TABLE blood_inventory
  ADD COLUMN units_reserved INT NOT NULL DEFAULT 0,
  ADD COLUMN confirmed_at DATETIME(6) NULL,
  ADD CONSTRAINT ck_inventory_reserved CHECK (units_reserved >= 0);

CREATE TABLE inventory_adjustments (
  id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
  created_at DATETIME(6) NOT NULL, updated_at DATETIME(6) NOT NULL, version BIGINT NOT NULL,
  hospital_id BIGINT NOT NULL, actor_id BIGINT NOT NULL, blood_type VARCHAR(20) NOT NULL,
  previous_units INT NOT NULL, new_units INT NOT NULL, reason VARCHAR(500) NOT NULL,
  CONSTRAINT fk_inventory_adjustment_hospital FOREIGN KEY (hospital_id) REFERENCES hospitals(id),
  CONSTRAINT fk_inventory_adjustment_actor FOREIGN KEY (actor_id) REFERENCES users(id)
) ENGINE=InnoDB;

INSERT INTO blood_inventory (created_at, updated_at, version, hospital_id, blood_type, units_available, units_reserved, low_stock_threshold, last_updated)
SELECT CURRENT_TIMESTAMP(6), CURRENT_TIMESTAMP(6), 0, h.id, types.blood_type, 0, 0, 5, CURRENT_TIMESTAMP(6)
FROM hospitals h CROSS JOIN (
  SELECT 'A_POSITIVE' AS blood_type UNION ALL SELECT 'A_NEGATIVE' UNION ALL
  SELECT 'B_POSITIVE' UNION ALL SELECT 'B_NEGATIVE' UNION ALL
  SELECT 'AB_POSITIVE' UNION ALL SELECT 'AB_NEGATIVE' UNION ALL
  SELECT 'O_POSITIVE' UNION ALL SELECT 'O_NEGATIVE'
) types
WHERE NOT EXISTS (SELECT 1 FROM blood_inventory i WHERE i.hospital_id=h.id AND i.blood_type=types.blood_type);
