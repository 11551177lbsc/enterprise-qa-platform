ALTER TABLE `user` ADD COLUMN disabled_at DATETIME NULL;

ALTER TABLE support_ticket
    ADD COLUMN deleted_at DATETIME NULL,
    ADD COLUMN deleted_by BIGINT NULL;
