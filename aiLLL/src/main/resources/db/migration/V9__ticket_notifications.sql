CREATE TABLE support_ticket_notification (
    id BIGINT PRIMARY KEY AUTO_INCREMENT,
    event_id BIGINT NOT NULL,
    recipient_user_id BIGINT NOT NULL,
    read_at DATETIME NULL,
    UNIQUE KEY uk_ticket_notice_event_recipient (event_id, recipient_user_id),
    KEY idx_ticket_notice_recipient (recipient_user_id, id),
    KEY idx_ticket_notice_unread (recipient_user_id, read_at, id),
    CONSTRAINT fk_ticket_notice_event FOREIGN KEY (event_id) REFERENCES support_ticket_event(id) ON DELETE CASCADE,
    CONSTRAINT fk_ticket_notice_recipient FOREIGN KEY (recipient_user_id) REFERENCES `user`(id) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='工单事件站内通知';
