ALTER TABLE agent_tool_execution
    ADD COLUMN request_digest CHAR(64) NULL,
    ADD COLUMN error_http_status SMALLINT NULL;
