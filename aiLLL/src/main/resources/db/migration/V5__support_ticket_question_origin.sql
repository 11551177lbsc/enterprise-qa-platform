CREATE TABLE support_ticket_question_origin (
    run_id CHAR(36) PRIMARY KEY,
    ticket_id BIGINT NOT NULL UNIQUE,
    question VARCHAR(4000) NOT NULL,
    attempted_steps VARCHAR(2000) NULL,
    references_json JSON NOT NULL,
    CONSTRAINT fk_question_origin_ticket
        FOREIGN KEY (ticket_id) REFERENCES support_ticket(id) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci
  COMMENT='工单转人工前的问答来源';
