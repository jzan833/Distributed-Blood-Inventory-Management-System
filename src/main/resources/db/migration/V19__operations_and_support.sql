CREATE TABLE admin_activity (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    actor_id BIGINT NOT NULL,
    operation VARCHAR(48) NOT NULL,
    target_id BIGINT NOT NULL,
    reason VARCHAR(300) NOT NULL,
    created_at DATETIME(6) NOT NULL,
    FOREIGN KEY (actor_id) REFERENCES users(id)
) ENGINE=InnoDB;

CREATE TABLE support_tickets (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    owner_id BIGINT NOT NULL,
    topic ENUM('ACCOUNT','DELIVERY','REQUEST_DELAY','DONATION_DELAY','WEBSITE') NOT NULL,
    answered BOOLEAN NOT NULL DEFAULT FALSE,
    updated_at DATETIME(6) NOT NULL,
    INDEX (owner_id, updated_at),
    INDEX (answered, updated_at),
    FOREIGN KEY (owner_id) REFERENCES users(id)
) ENGINE=InnoDB;

CREATE TABLE support_messages (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    ticket_id BIGINT NOT NULL,
    actor_id BIGINT NOT NULL,
    action ENUM('OPEN','STILL_WAITING','NEED_HELP','REPLY') NOT NULL,
    response VARCHAR(1500),
    created_at DATETIME(6) NOT NULL,
    INDEX (ticket_id,id),
    FOREIGN KEY (ticket_id) REFERENCES support_tickets(id),
    FOREIGN KEY (actor_id) REFERENCES users(id),
    CHECK ((action='REPLY' AND response IS NOT NULL) OR (action<>'REPLY' AND response IS NULL))
) ENGINE=InnoDB;
