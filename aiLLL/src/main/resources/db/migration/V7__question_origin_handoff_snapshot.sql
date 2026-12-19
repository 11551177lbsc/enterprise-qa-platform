ALTER TABLE support_ticket_question_origin
    ADD COLUMN ai_advice TEXT NULL,
    ADD COLUMN unresolved_points VARCHAR(1000) NULL;
