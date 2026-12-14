-- Empty V2 target only. No V1 records are read or copied.
CREATE TABLE hospitals (
  id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
  created_at DATETIME(6) NOT NULL, updated_at DATETIME(6) NOT NULL, version BIGINT NOT NULL,
  name VARCHAR(255) NOT NULL, city VARCHAR(100) NOT NULL, address VARCHAR(500) NOT NULL,
  contact_email VARCHAR(255) NOT NULL, contact_phone VARCHAR(20) NOT NULL,
  status VARCHAR(20) NOT NULL, description VARCHAR(1000)
) ENGINE=InnoDB;

CREATE TABLE users (
  id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
  created_at DATETIME(6) NOT NULL, updated_at DATETIME(6) NOT NULL, version BIGINT NOT NULL,
  email VARCHAR(255) NOT NULL, password VARCHAR(255) NOT NULL, full_name VARCHAR(100) NOT NULL,
  phone VARCHAR(20) NOT NULL, blood_type VARCHAR(20) NOT NULL, city VARCHAR(100) NOT NULL,
  last_donation_date DATE, role_id VARCHAR(255) NOT NULL, status VARCHAR(20) NOT NULL,
  email_verified BOOLEAN NOT NULL, hospital_id BIGINT,
  CONSTRAINT uq_users_email UNIQUE (email),
  CONSTRAINT fk_users_hospital FOREIGN KEY (hospital_id) REFERENCES hospitals(id)
) ENGINE=InnoDB;

CREATE TABLE blood_inventory (
  id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
  created_at DATETIME(6) NOT NULL, updated_at DATETIME(6) NOT NULL, version BIGINT NOT NULL,
  hospital_id BIGINT NOT NULL, blood_type VARCHAR(20) NOT NULL,
  units_available INT NOT NULL, low_stock_threshold INT NOT NULL, last_updated DATETIME(6) NOT NULL,
  CONSTRAINT fk_inventory_hospital FOREIGN KEY (hospital_id) REFERENCES hospitals(id),
  CONSTRAINT uq_inventory_hospital_type UNIQUE (hospital_id, blood_type),
  CONSTRAINT ck_inventory_units CHECK (units_available >= 0),
  CONSTRAINT ck_inventory_threshold CHECK (low_stock_threshold >= 0)
) ENGINE=InnoDB;

CREATE TABLE blood_requests (
  id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
  created_at DATETIME(6) NOT NULL, updated_at DATETIME(6) NOT NULL, version BIGINT NOT NULL,
  requester_id BIGINT NOT NULL, hospital_id BIGINT NOT NULL, blood_type VARCHAR(20) NOT NULL,
  urgency VARCHAR(20) NOT NULL, status VARCHAR(20) NOT NULL, medical_reason VARCHAR(2000) NOT NULL,
  doctor_referral_number VARCHAR(100), rejection_reason VARCHAR(1000), requested_at DATETIME(6) NOT NULL,
  CONSTRAINT fk_requests_user FOREIGN KEY (requester_id) REFERENCES users(id),
  CONSTRAINT fk_requests_hospital FOREIGN KEY (hospital_id) REFERENCES hospitals(id)
) ENGINE=InnoDB;

CREATE TABLE blood_donations (
  id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
  created_at DATETIME(6) NOT NULL, updated_at DATETIME(6) NOT NULL, version BIGINT NOT NULL,
  donor_id BIGINT NOT NULL, hospital_id BIGINT NOT NULL, preferred_date DATE NOT NULL,
  status VARCHAR(20) NOT NULL, rejection_reason VARCHAR(1000), health_checklist_passed BOOLEAN NOT NULL,
  requested_at DATETIME(6) NOT NULL,
  CONSTRAINT fk_donations_user FOREIGN KEY (donor_id) REFERENCES users(id),
  CONSTRAINT fk_donations_hospital FOREIGN KEY (hospital_id) REFERENCES hospitals(id)
) ENGINE=InnoDB;
