CREATE TABLE saved_facilities (
    user_id BIGINT NOT NULL,
    facility_id BIGINT NOT NULL,
    PRIMARY KEY (user_id, facility_id),
    FOREIGN KEY (user_id) REFERENCES users(id),
    FOREIGN KEY (facility_id) REFERENCES public_facilities(id)
);
