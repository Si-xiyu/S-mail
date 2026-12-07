-- Apply once to existing MySQL databases that already ran 01_schema.sql and
-- 03_mail_accounts.sql. New databases use 01_schema.sql alone.
USE smartmail;

CREATE TABLE IF NOT EXISTS agent_send_request (
    request_id VARCHAR(64) PRIMARY KEY,
    user_id BIGINT NOT NULL,
    mailbox_id BIGINT NOT NULL,
    mailbox_kind VARCHAR(16) NOT NULL DEFAULT 'CONNECTED',
    mailbox_email VARCHAR(128) NOT NULL,
    key_id VARCHAR(64) NOT NULL,
    send_policy VARCHAR(24) NOT NULL,
    client_request_id VARCHAR(128) NULL,
    payload_hash VARCHAR(64) NOT NULL,
    recipients_json MEDIUMTEXT NOT NULL,
    subject VARCHAR(255) NOT NULL,
    content_text MEDIUMTEXT NULL,
    content_html MEDIUMTEXT NULL,
    attachment_count INT NOT NULL DEFAULT 0,
    status VARCHAR(20) NOT NULL DEFAULT 'PENDING',
    reject_reason VARCHAR(500) NULL,
    cancel_reason VARCHAR(500) NULL,
    error_message VARCHAR(500) NULL,
    result_json MEDIUMTEXT NULL,
    attempts INT NOT NULL DEFAULT 0,
    version BIGINT NOT NULL DEFAULT 0,
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    approved_at TIMESTAMP NULL,
    rejected_at TIMESTAMP NULL,
    cancelled_at TIMESTAMP NULL,
    submitting_at TIMESTAMP NULL,
    submitted_at TIMESTAMP NULL,
    completed_at TIMESTAMP NULL,
    UNIQUE KEY uq_agent_send_request_client (user_id, key_id, client_request_id),
    INDEX idx_agent_send_request_user_status (user_id, status, created_at),
    INDEX idx_agent_send_request_mailbox (user_id, mailbox_id, status)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE IF NOT EXISTS agent_send_attachment (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    request_id VARCHAR(64) NOT NULL,
    pending_attachment_id BIGINT NULL,
    original_name VARCHAR(255) NOT NULL,
    mime_type VARCHAR(128) NULL,
    file_size BIGINT NOT NULL DEFAULT 0,
    sha256 VARCHAR(64) NULL,
    storage_path VARCHAR(500) NOT NULL,
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    INDEX idx_agent_send_attachment_request (request_id),
    CONSTRAINT fk_agent_send_attachment_request FOREIGN KEY (request_id)
        REFERENCES agent_send_request(request_id) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

-- Upgrade safety for databases that ran an earlier revision of this script
-- (recipients_json was TEXT and the unique key did not include user_id).
ALTER TABLE agent_send_request MODIFY recipients_json MEDIUMTEXT NOT NULL;
ALTER TABLE agent_send_request DROP INDEX uq_agent_send_request_client;
ALTER TABLE agent_send_request ADD UNIQUE KEY uq_agent_send_request_client
    (user_id, key_id, client_request_id);
