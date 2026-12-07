-- 原生邮箱 Core 侧增量升级：在已执行 03_mail_accounts.sql 的旧库上执行一次。
-- 全新安装直接使用 01_schema.sql，无需执行本文件。
USE smartmail;

-- Core 邮箱 ID = mail_account.id；墓碑行在删除后保留，active_address 置 NULL 以允许同址重建。
CREATE TABLE IF NOT EXISTS native_mailbox (
    id BIGINT NOT NULL PRIMARY KEY,
    user_id BIGINT NOT NULL,
    address VARCHAR(190) NOT NULL,
    local_part VARCHAR(64) NOT NULL,
    display_name VARCHAR(128) NULL,
    server_mailbox_id VARCHAR(64) NULL,
    server_generation INT NOT NULL DEFAULT 0,
    status VARCHAR(16) NOT NULL DEFAULT 'PENDING',
    active_address VARCHAR(190) NULL,
    closed_keys INT NOT NULL DEFAULT 0,
    closed_approvals INT NOT NULL DEFAULT 0,
    purged_mails INT NOT NULL DEFAULT 0,
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    deleted_at TIMESTAMP NULL,
    UNIQUE KEY uk_native_active_address (active_address),
    INDEX idx_native_user (user_id, status),
    INDEX idx_native_server (server_mailbox_id),
    CONSTRAINT fk_native_mailbox_user FOREIGN KEY (user_id) REFERENCES sys_user(id) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

-- 发信意图与实际 Server submission 的映射。先落库再提交，网络超时后用同一 Idempotency-Key 重试。
CREATE TABLE IF NOT EXISTS native_submission (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    mailbox_id BIGINT NOT NULL,
    mail_id BIGINT NULL,
    idempotency_key VARCHAR(64) NOT NULL,
    server_submission_id VARCHAR(64) NULL,
    rfc_message_id VARCHAR(512) NULL,
    payload_hash VARCHAR(64) NULL,
    subject VARCHAR(255) NULL,
    status VARCHAR(16) NOT NULL DEFAULT 'QUEUED',
    recipients TEXT NULL,
    recipient_results TEXT NULL,
    last_error VARCHAR(500) NULL,
    submitted_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    UNIQUE KEY uk_native_submission_idem (mailbox_id, idempotency_key),
    INDEX idx_native_submission_mail (mailbox_id, mail_id),
    INDEX idx_native_submission_server (server_submission_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;
