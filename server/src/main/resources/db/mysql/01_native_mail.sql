-- MySQL 8 schema for SMail Server. Run on a dedicated native-mail database.
-- The default H2 deployment uses src/main/resources/schema.sql.
CREATE TABLE IF NOT EXISTS native_mailbox (
    id VARCHAR(36) PRIMARY KEY,
    address VARCHAR(254) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL,
    local_part VARCHAR(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL,
    display_name VARCHAR(128),
    status VARCHAR(16) NOT NULL,
    generation INT NOT NULL,
    created_at BIGINT NOT NULL,
    deleted_at BIGINT,
    UNIQUE KEY ux_native_mailbox_address_generation (address, generation),
    KEY ix_native_mailbox_address_status (address, status)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE IF NOT EXISTS native_mailbox_claim (
    address VARCHAR(254) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin PRIMARY KEY,
    mailbox_id VARCHAR(36) NOT NULL,
    generation INT NOT NULL,
    created_at BIGINT NOT NULL,
    KEY ix_native_claim_mailbox (mailbox_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE IF NOT EXISTS native_message (
    id VARCHAR(36) PRIMARY KEY,
    mailbox_id VARCHAR(36) NOT NULL,
    dedupe_key VARCHAR(64) NOT NULL,
    rfc_message_id VARCHAR(998),
    from_address VARCHAR(512),
    from_name VARCHAR(255),
    to_json LONGTEXT,
    cc_json LONGTEXT,
    subject VARCHAR(998),
    received_at BIGINT NOT NULL,
    size_bytes BIGINT NOT NULL,
    raw_path VARCHAR(512) NOT NULL,
    text_body LONGTEXT,
    html_body LONGTEXT,
    has_attachment BOOLEAN NOT NULL,
    created_at BIGINT NOT NULL,
    UNIQUE KEY ux_native_message_dedupe (mailbox_id, dedupe_key),
    KEY ix_native_message_mailbox_received (mailbox_id, received_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE IF NOT EXISTS native_attachment (
    id VARCHAR(36) PRIMARY KEY,
    message_id VARCHAR(36) NOT NULL,
    mailbox_id VARCHAR(36) NOT NULL,
    filename VARCHAR(255),
    content_type VARCHAR(255),
    size_bytes BIGINT NOT NULL,
    storage_path VARCHAR(512) NOT NULL,
    inline_flag BOOLEAN NOT NULL,
    content_id VARCHAR(255),
    KEY ix_native_attachment_message (message_id),
    KEY ix_native_attachment_mailbox (mailbox_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE IF NOT EXISTS native_submission_recipient (
    submission_id VARCHAR(36) NOT NULL,
    address VARCHAR(512) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL,
    status VARCHAR(16) NOT NULL,
    attempts INT NOT NULL,
    last_error TEXT,
    PRIMARY KEY (submission_id, address)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE IF NOT EXISTS native_submission (
    id VARCHAR(36) PRIMARY KEY,
    mailbox_id VARCHAR(36) NOT NULL,
    idempotency_key VARCHAR(128) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin,
    rfc_message_id VARCHAR(998) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin,
    envelope_from VARCHAR(254) NOT NULL,
    recipients_json LONGTEXT NOT NULL,
    subject VARCHAR(998),
    raw_path VARCHAR(512) NOT NULL,
    status VARCHAR(16) NOT NULL,
    lease_token VARCHAR(36),
    attempts INT NOT NULL,
    last_error LONGTEXT,
    next_attempt_at BIGINT NOT NULL,
    created_at BIGINT NOT NULL,
    updated_at BIGINT NOT NULL,
    delivered_at BIGINT,
    UNIQUE KEY ux_native_submission_idempotency (mailbox_id, idempotency_key),
    KEY ix_native_submission_due (status, next_attempt_at),
    KEY ix_native_submission_mailbox (mailbox_id, created_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
