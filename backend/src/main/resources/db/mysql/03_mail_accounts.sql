-- Apply once to existing databases. For new databases use 01_schema.sql alone.
USE smartmail;

CREATE TABLE IF NOT EXISTS mail_account (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    user_id BIGINT NOT NULL,
    provider VARCHAR(24) NOT NULL,
    email VARCHAR(128) NOT NULL,
    credential VARCHAR(4096),
    revision BIGINT NOT NULL DEFAULT 0,
    sync_cursor VARCHAR(512),
    last_attempt_at TIMESTAMP NULL,
    last_synced_at TIMESTAMP NULL,
    sync_error VARCHAR(255),
    preset VARCHAR(24) NULL,
    imap_host VARCHAR(255) NULL,
    imap_port INT NULL,
    imap_security VARCHAR(16) NULL,
    smtp_host VARCHAR(255) NULL,
    smtp_port INT NULL,
    smtp_security VARCHAR(16) NULL,
    UNIQUE (user_id, provider, email),
    FOREIGN KEY (user_id) REFERENCES sys_user(id) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

ALTER TABLE mail_message ADD COLUMN reply_to VARCHAR(128);
ALTER TABLE mailbox_item ADD COLUMN account_id BIGINT, ADD COLUMN account_email VARCHAR(128);
CREATE INDEX idx_mailbox_account ON mailbox_item(user_id, account_id, folder, deleted_flag);

CREATE TABLE IF NOT EXISTS mail_provider_message (
    account_id BIGINT NOT NULL,
    remote_key VARCHAR(191) COLLATE utf8mb4_bin NOT NULL,
    mail_id BIGINT NOT NULL,
    internet_message_id VARCHAR(512),
    thread_key VARCHAR(255),
    FOREIGN KEY (account_id) REFERENCES mail_account(id) ON DELETE CASCADE,
    FOREIGN KEY (mail_id) REFERENCES mail_message(id) ON DELETE CASCADE,
    PRIMARY KEY (account_id, remote_key)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
CREATE INDEX idx_provider_mail ON mail_provider_message(account_id, mail_id);
CREATE INDEX idx_provider_thread ON mail_provider_message(account_id, thread_key);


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
