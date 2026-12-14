-- Additive: historical referral values and existing requests remain intact.
ALTER TABLE blood_requests
    ADD COLUMN department_organization_name VARCHAR(150) NULL,
    ADD COLUMN department_contact_phone VARCHAR(30) NULL;
