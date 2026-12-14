-- Imported public records have a source and review date, but no fictitious admin actor.
ALTER TABLE public_facilities
  ADD COLUMN catalogue_id BIGINT NULL UNIQUE,
  MODIFY verified_by BIGINT NULL,
  MODIFY created_by BIGINT NULL,
  MODIFY updated_by BIGINT NULL,
  ADD CONSTRAINT ck_facility_provenance CHECK (
    (catalogue_id IS NOT NULL AND catalogue_id < 0 AND (verification_method = 'OFFICIAL_SOURCE' OR verified_by IS NOT NULL))
    OR (verified_by IS NOT NULL AND created_by IS NOT NULL AND updated_by IS NOT NULL)
  );

-- A pending destination can own an application without an account or signed partnership.
ALTER TABLE hospitals
  ADD COLUMN directory_facility_id BIGINT NULL UNIQUE,
  ADD CONSTRAINT fk_directory_destination FOREIGN KEY (directory_facility_id) REFERENCES public_facilities(id),
  MODIFY contact_email VARCHAR(255) NULL,
  MODIFY contact_phone VARCHAR(30) NOT NULL;

-- Inherit the actual column collations, even on a restored database with different defaults.
CREATE TEMPORARY TABLE reviewed_facilities (PRIMARY KEY (catalogue_id)) AS
SELECT catalogue_id, name, city, region, township, address, phone, latitude, longitude,
       source_name, source_url, verification_note
FROM public_facilities WHERE 1 = 0;
INSERT INTO reviewed_facilities VALUES
  (-1, 'Yangon General Hospital', 'Yangon', 'Yangon', 'Lanmadaw', 'Bogyoke Aung San Road, Lanmadaw Township, Yangon', '01-256112', 16.77889, 96.14806, 'FCDO (2020) · Myanmar Red Cross', 'https://www.gov.uk/government/publications/myanmar-list-of-medical-facilitiespractitioners/list-of-medical-facilitiespractitioners-in-myanmar', 'Historical hospital contact. Confirm the number and blood services before visiting.'),
  (-2, 'Mandalay General Hospital', 'Mandalay', 'Mandalay', 'Chan Aye Tharsan', '30th Street, between 74th and 77th Streets, Chan Aye Tharsan Township, Mandalay', '02-21041', 21.9775, 96.09056, 'FCDO (2020) · Ministry of Information (2026)', 'https://www.gov.uk/government/publications/myanmar-list-of-medical-facilitiespractitioners/list-of-medical-facilitiespractitioners-in-myanmar', 'Historical hospital contact. Confirm the number and blood services before visiting.'),
  (-3, 'Nay Pyi Taw General Hospital', 'Nay Pyi Taw', 'Nay Pyi Taw', 'Nay Pyi Taw', '1000 Bedded General Hospital, Nay Pyi Taw, Myanmar', '067-420096', NULL, NULL, 'FCDO (2020) · Ministry of Information (2026)', 'https://www.gov.uk/government/publications/myanmar-list-of-medical-facilitiespractitioners/list-of-medical-facilitiespractitioners-in-myanmar', 'Historical hospital contact. Confirm the number and blood services before visiting.'),
  (-4, 'West Yangon General Hospital', 'Yangon', 'Yangon', 'Kyimyindine', '477 Lower Kyee Myin Daing Road, corner of Thida Street, Kyimyindine Township, Yangon', '01-222861', NULL, NULL, 'YCDC · JICA (2019)', 'https://ycdc.gov.mm/frontend_about_yangon/12', 'Historical hospital contact. Confirm the number and blood services before visiting.'),
  (-5, 'Yangon Children''s Hospital', 'Yangon', 'Yangon', 'Ahlone', 'No. 2 Pyidaungsu Yeiktha Road, Yangon', '01-222807', NULL, NULL, 'FCDO (2020) · JICA (2019)', 'https://www.gov.uk/government/publications/myanmar-list-of-medical-facilitiespractitioners/list-of-medical-facilitiespractitioners-in-myanmar', 'FCDO lists Ahlone and YCDC lists Dagon. Confirm the location before visiting.'),
  (-6, 'Pyin Oo Lwin General Hospital', 'Pyin Oo Lwin', 'Mandalay', 'Pyin Oo Lwin', 'Pyin Oo Lwin Township, Mandalay Region', '085-22525', NULL, NULL, 'Department of Medical Research · Embassy hospital directory', 'https://dmr.gov.mm/publication/Congress/Previous%20Issues/49MHRC%20Program%20and%20Abstracts%20Book.pdf#page=114', 'DMR donor study (2019), printed page 114. Street address pending confirmation. Hospital phone from the Israeli Embassy directory.'),
  (-7, 'Sao San Tun General Hospital', 'Taunggyi', 'Shan', 'Taunggyi', 'Bogyoke Aung San Road, Sao San Tun Ward, Taunggyi, Shan State', '081-2121511', NULL, NULL, 'Ministry of Information (2026) · MPT · Cybo', 'https://www.moi.gov.mm/moi%3Aeng/index.php/article/21260', 'MPT lists the donation venue. Hospital phone from Cybo, pending confirmation.'),
  (-8, 'Magway General Hospital', 'Magway', 'Magway', 'Magway', 'Hospital Street, Pyi Taw Thar, Hospital Ward, Magway', '063-25511', NULL, NULL, 'Ministry of Information (2026) · MPT · BizSouthAsia', 'https://www.moi.gov.mm/moi%3Aeng/index.php/article/21260', 'MPT lists the donation venue. Hospital phone from BizSouthAsia, pending confirmation.'),
  (-9, 'Bago General Hospital', 'Bago', 'Bago', 'Bago', 'Yone Gyi Ward, Bago', '052-21511', NULL, NULL, 'JICA · MPT · ECD-hosted contact list (2022)', 'https://openjicareport.jica.go.jp/pdf/1000042171.pdf#page=60', 'JICA lists a blood bank. General hospital phone from the 2022 Bago contact table 6-6.'),
  (-10, 'Myitkyina General Hospital', 'Myitkyina', 'Kachin', 'Myitkyina', 'Sum Para Bom Road and Yone Gyi Road, Duu Ka Htuang Ward, Myitkyina, Kachin State', '074-22501', NULL, NULL, 'Ministry of Information (2026) · MPT · Waze', 'https://www.moi.gov.mm/moi%3Aeng/index.php/article/21260', 'MPT lists the 500-bed site. Waze lists this general hospital phone. Other directories differ. Contact pending confirmation.'),
  (-11, 'Hpa-An General Hospital', 'Hpa-An', 'Kayin', 'Hpa-An', 'Hospital Street, Ward 1, Hpa-An, Kayin State', '058-21511', NULL, NULL, 'JICA · MPT · Embassy hospital directory', 'https://openjicareport.jica.go.jp/pdf/1000042171.pdf#page=72', 'JICA lists a blood bank. General hospital phone from the Israeli Embassy directory, pending confirmation.'),
  (-12, 'Sittwe General Hospital', 'Sittwe', 'Rakhine', 'Sittwe', 'Lan Ma Gyi, Kyay Pin Gyi Ward, Sittwe, Rakhine State', '043-21511', NULL, NULL, 'Rakhine Advisory Commission (2017) · MPT · Myanmar Yellow Pages', 'https://www.kofiannanfoundation.org/wp-content/uploads/2024/04/Advisory-Commission-on-Rakhine-State-Report.pdf#page=42', 'Historical blood bank reference. General hospital phone listed under Sittway. Current service and access pending confirmation.');

-- Preserve administrator edits, including archived records and existing confirmed links.
INSERT INTO public_facilities (catalogue_id, name, city, region, township, address, phone, latitude,
  longitude, verification_method, source_name, source_url, verification_note, verified_at, created_at, updated_at)
SELECT r.catalogue_id, r.name, r.city, r.region, r.township, r.address, r.phone, r.latitude,
  r.longitude, 'OFFICIAL_SOURCE', r.source_name, r.source_url, r.verification_note,
  '2026-12-13', CURRENT_TIMESTAMP(6), CURRENT_TIMESTAMP(6)
FROM reviewed_facilities r
WHERE NOT EXISTS (SELECT 1 FROM public_facilities f
  WHERE LOWER(TRIM(f.name)) = LOWER(r.name) AND LOWER(TRIM(f.region)) = LOWER(r.region));

INSERT INTO hospitals (directory_facility_id, name, city, region, township, address, contact_phone,
  status, created_at, updated_at, version)
SELECT f.id, f.name, COALESCE(NULLIF(f.city,''), f.township), f.region, f.township, f.address, f.phone,
  'PENDING', CURRENT_TIMESTAMP(6), CURRENT_TIMESTAMP(6), 0
FROM public_facilities f
WHERE f.partner_hospital_id IS NULL AND f.directory_state = 'PUBLISHED'
  AND LOWER(CONCAT_WS(' ', f.name, f.city, f.region, f.township, f.address, f.verification_note))
      NOT REGEXP '(^|[^a-z0-9])(synthetic|fixture|t[0-9]{2})([^a-z0-9]|$)'
  AND NOT EXISTS (SELECT 1 FROM hospitals h
    WHERE LOWER(TRIM(h.name)) = LOWER(TRIM(f.name)) AND LOWER(TRIM(h.city)) = LOWER(COALESCE(NULLIF(f.city,''), f.township)));

DROP TEMPORARY TABLE reviewed_facilities;
