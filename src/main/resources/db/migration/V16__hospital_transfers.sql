CREATE TABLE hospital_transfers (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    sender_id BIGINT NOT NULL,
    receiver_id BIGINT NOT NULL,
    blood_type VARCHAR(20) NOT NULL,
    units INT NOT NULL,
    state VARCHAR(24) NOT NULL,
    sender_choice BIGINT,
    receiver_choice BIGINT,
    revision BIGINT NOT NULL DEFAULT 0,
    created_at DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    FOREIGN KEY (sender_id) REFERENCES hospitals(id),
    FOREIGN KEY (receiver_id) REFERENCES hospitals(id),
    CHECK (sender_id <> receiver_id AND units > 0),
    CHECK (sender_choice IN (sender_id, receiver_id)),
    CHECK (receiver_choice IN (sender_id, receiver_id))
);

CREATE TABLE transfer_events (
    transfer_id BIGINT NOT NULL,
    revision BIGINT NOT NULL,
    actor_id BIGINT NOT NULL,
    hospital_id BIGINT NOT NULL,
    operation VARCHAR(24) NOT NULL,
    note VARCHAR(500),
    quantity INT,
    choice BIGINT,
    stock_delta INT NOT NULL,
    created_at DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    PRIMARY KEY (transfer_id, revision),
    FOREIGN KEY (transfer_id) REFERENCES hospital_transfers(id),
    FOREIGN KEY (actor_id) REFERENCES users(id),
    FOREIGN KEY (hospital_id) REFERENCES hospitals(id)
);
