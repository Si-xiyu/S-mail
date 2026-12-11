-- SQLite v4 migration: agent trigger storage. Applied by SqliteSchemaInitializer.
CREATE TABLE IF NOT EXISTS agent_trigger (
    id INTEGER PRIMARY KEY AUTOINCREMENT,
    user_id BIGINT NOT NULL,
    name VARCHAR(80) NOT NULL,
    trigger_type VARCHAR(24) NOT NULL,
    target_type VARCHAR(16) NOT NULL,
    bot_id VARCHAR(64),
    webhook_url VARCHAR(512),
    webhook_secret VARCHAR(128),
    cron_expression VARCHAR(64),
    mailbox_id BIGINT,
    enabled BOOLEAN NOT NULL DEFAULT 1,
    last_fired_at TIMESTAMP,
    last_status VARCHAR(24),
    last_detail VARCHAR(512),
    last_session_id BIGINT,
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    FOREIGN KEY (user_id) REFERENCES sys_user(id) ON DELETE CASCADE
);
CREATE INDEX IF NOT EXISTS idx_agent_trigger_user ON agent_trigger(user_id, enabled);
CREATE INDEX IF NOT EXISTS idx_agent_trigger_schedule ON agent_trigger(trigger_type, enabled);
