CREATE TABLE support_ticket_submission (
    actor_user_id BIGINT NOT NULL,
    request_id CHAR(36) NOT NULL,
    request_digest CHAR(64) NOT NULL,
    ticket_id BIGINT NOT NULL,
    PRIMARY KEY (actor_user_id, request_id),
    CONSTRAINT fk_submission_ticket
        FOREIGN KEY (ticket_id) REFERENCES support_ticket(id) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;
