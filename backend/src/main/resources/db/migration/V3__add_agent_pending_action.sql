CREATE TABLE agent_pending_action (
    action_id VARCHAR(128) PRIMARY KEY,
    user_id BIGINT NOT NULL,
    account_id BIGINT NULL,
    mail_item_id BIGINT NULL,
    action_type VARCHAR(40) NOT NULL,
    risk_level VARCHAR(20) NOT NULL DEFAULT 'MEDIUM',
    payload_json TEXT NOT NULL,
    payload_hash VARCHAR(64) NOT NULL,
    status VARCHAR(20) NOT NULL DEFAULT 'PENDING',
    expires_at TIMESTAMP NOT NULL,
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    executed_at TIMESTAMP NULL
);

CREATE INDEX idx_agent_pending_action_user_status
    ON agent_pending_action(user_id, status, expires_at);
