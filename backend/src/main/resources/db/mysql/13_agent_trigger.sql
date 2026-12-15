-- Apply after the core schema on new and existing MySQL installations.
-- Safe to re-run; new databases already get this table from 01_schema.sql.
-- Select the target database in the MySQL command instead of switching inside this
-- script, e.g. `mysql -u root -p smartmail < 13_agent_trigger.sql`.
CREATE TABLE IF NOT EXISTS agent_trigger (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    user_id BIGINT NOT NULL,
    name VARCHAR(80) NOT NULL,
    trigger_type VARCHAR(24) NOT NULL,
    target_type VARCHAR(16) NOT NULL,
    bot_id VARCHAR(64) NULL,
    webhook_url VARCHAR(512) NULL,
    webhook_secret VARCHAR(128) NULL,
    cron_expression VARCHAR(64) NULL,
    mailbox_id BIGINT NULL,
    enabled TINYINT(1) NOT NULL DEFAULT 1,
    last_fired_at TIMESTAMP NULL,
    last_status VARCHAR(24) NULL,
    last_detail VARCHAR(512) NULL,
    last_session_id BIGINT NULL,
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    INDEX idx_agent_trigger_user (user_id, enabled),
    INDEX idx_agent_trigger_schedule (trigger_type, enabled),
    CONSTRAINT fk_agent_trigger_user FOREIGN KEY (user_id) REFERENCES sys_user(id) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;
