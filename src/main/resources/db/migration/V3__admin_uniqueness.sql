-- Fails without changing accounts if duplicate admin assignments already exist.
ALTER TABLE users
  ADD COLUMN super_admin_singleton TINYINT GENERATED ALWAYS AS (CASE WHEN role_id = 'ROLE_SUPER_ADMIN' THEN 1 ELSE NULL END) STORED,
  ADD COLUMN hospital_admin_singleton BIGINT GENERATED ALWAYS AS (CASE WHEN role_id = 'ROLE_HOSPITAL_ADMIN' THEN hospital_id ELSE NULL END) STORED,
  ADD CONSTRAINT ck_hospital_admin_assignment CHECK (role_id <> 'ROLE_HOSPITAL_ADMIN' OR hospital_id IS NOT NULL),
  ADD CONSTRAINT uq_super_admin_singleton UNIQUE (super_admin_singleton),
  ADD CONSTRAINT uq_hospital_admin_singleton UNIQUE (hospital_admin_singleton);
