-- Apply once after 03_mail_accounts.sql on existing databases. Idempotent.
-- New databases get these tables from 01_schema.sql.
USE smartmail;

CREATE TABLE IF NOT EXISTS agent_api_key (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    user_id BIGINT NOT NULL,
    mailbox_type VARCHAR(20) NOT NULL DEFAULT 'ACCOUNT',
    mailbox_id BIGINT NOT NULL,
    name VARCHAR(80) NOT NULL,
    key_prefix VARCHAR(24) NOT NULL,
    key_hash VARCHAR(64) NOT NULL UNIQUE,
    read_allowed TINYINT(1) NOT NULL DEFAULT 1,
    send_policy VARCHAR(24) NOT NULL DEFAULT 'FORBIDDEN',
    status VARCHAR(16) NOT NULL DEFAULT 'ACTIVE',
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    last_used_at TIMESTAMP NULL,
    revoked_at TIMESTAMP NULL,
    revoked_reason VARCHAR(255),
    INDEX idx_agent_key_mailbox (user_id, mailbox_type, mailbox_id, status),
    INDEX idx_agent_key_mailbox_id (mailbox_type, mailbox_id, status),
    INDEX idx_agent_key_status (status),
    CONSTRAINT fk_agent_key_user FOREIGN KEY (user_id) REFERENCES sys_user(id) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE IF NOT EXISTS agent_access_audit (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    key_id BIGINT NULL,
    user_id BIGINT NULL,
    mailbox_type VARCHAR(20) NULL,
    mailbox_id BIGINT NULL,
    principal VARCHAR(120) NULL,
    action VARCHAR(48) NOT NULL,
    resource VARCHAR(255) NULL,
    decision VARCHAR(10) NOT NULL,
    reason VARCHAR(255) NULL,
    client_ip VARCHAR(64) NULL,
    user_agent VARCHAR(255) NULL,
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    INDEX idx_agent_audit_key (key_id, created_at),
    INDEX idx_agent_audit_mailbox (mailbox_type, mailbox_id, created_at),
    INDEX idx_agent_audit_decision (decision, created_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

-- Databases that created agent_api_key with an earlier script may lack this index.
SET @agent_key_mailbox_idx = (
    SELECT COUNT(*) FROM information_schema.statistics
    WHERE table_schema = DATABASE()
      AND table_name = 'agent_api_key'
      AND index_name = 'idx_agent_key_mailbox_id'
);
SET @agent_key_mailbox_sql = IF(
    @agent_key_mailbox_idx = 0,
    'ALTER TABLE agent_api_key ADD INDEX idx_agent_key_mailbox_id (mailbox_type, mailbox_id, status)',
    'SELECT 1'
);
PREPARE agent_key_mailbox_stmt FROM @agent_key_mailbox_sql;
EXECUTE agent_key_mailbox_stmt;
DEALLOCATE PREPARE agent_key_mailbox_stmt;
