-- SMail Server native mailbox schema (H2; MySQL variant in db/mysql/01_native_mail.sql).
CREATE TABLE IF NOT EXISTS native_mailbox (
    id VARCHAR(36) PRIMARY KEY,
    address VARCHAR(254) NOT NULL,
    local_part VARCHAR(64) NOT NULL,
    display_name VARCHAR(128),
    status VARCHAR(16) NOT NULL,
    generation INT NOT NULL,
    created_at BIGINT NOT NULL,
    deleted_at BIGINT,
    CONSTRAINT ux_native_mailbox_address_generation UNIQUE (address, generation)
);

CREATE INDEX IF NOT EXISTS ix_native_mailbox_address_status ON native_mailbox (address, status);

-- The claim table is the single source of truth for "this address is active".
-- Deleting a claim never touches a newer mailbox with the same address.
CREATE TABLE IF NOT EXISTS native_mailbox_claim (
    address VARCHAR(254) PRIMARY KEY,
    mailbox_id VARCHAR(36) NOT NULL,
    generation INT NOT NULL,
    created_at BIGINT NOT NULL
);

CREATE INDEX IF NOT EXISTS ix_native_claim_mailbox ON native_mailbox_claim (mailbox_id);

CREATE TABLE IF NOT EXISTS native_message (
    id VARCHAR(36) PRIMARY KEY,
    mailbox_id VARCHAR(36) NOT NULL,
    dedupe_key VARCHAR(64) NOT NULL,
    rfc_message_id VARCHAR(998),
    from_address VARCHAR(512),
    from_name VARCHAR(255),
    to_json CLOB,
    cc_json CLOB,
    subject VARCHAR(998),
    received_at BIGINT NOT NULL,
    size_bytes BIGINT NOT NULL,
    raw_path VARCHAR(512) NOT NULL,
    text_body CLOB,
    html_body CLOB,
    has_attachment BOOLEAN NOT NULL,
    created_at BIGINT NOT NULL,
    CONSTRAINT ux_native_message_dedupe UNIQUE (mailbox_id, dedupe_key)
);

CREATE INDEX IF NOT EXISTS ix_native_message_mailbox_received ON native_message (mailbox_id, received_at);

CREATE TABLE IF NOT EXISTS native_attachment (
    id VARCHAR(36) PRIMARY KEY,
    message_id VARCHAR(36) NOT NULL,
    mailbox_id VARCHAR(36) NOT NULL,
    filename VARCHAR(255),
    content_type VARCHAR(255),
    size_bytes BIGINT NOT NULL,
    storage_path VARCHAR(512) NOT NULL,
    inline_flag BOOLEAN NOT NULL,
    content_id VARCHAR(255)
);

CREATE INDEX IF NOT EXISTS ix_native_attachment_message ON native_attachment (message_id);
CREATE INDEX IF NOT EXISTS ix_native_attachment_mailbox ON native_attachment (mailbox_id);

CREATE TABLE IF NOT EXISTS native_submission_recipient (
    submission_id VARCHAR(36) NOT NULL,
    address VARCHAR(512) NOT NULL,
    status VARCHAR(16) NOT NULL,
    attempts INT NOT NULL,
    last_error CLOB,
    PRIMARY KEY (submission_id, address)
);

CREATE TABLE IF NOT EXISTS native_submission (
    id VARCHAR(36) PRIMARY KEY,
    mailbox_id VARCHAR(36) NOT NULL,
    idempotency_key VARCHAR(128),
    rfc_message_id VARCHAR(998),
    envelope_from VARCHAR(254) NOT NULL,
    recipients_json CLOB NOT NULL,
    subject VARCHAR(998),
    raw_path VARCHAR(512) NOT NULL,
    status VARCHAR(16) NOT NULL,
    lease_token VARCHAR(36),
    attempts INT NOT NULL,
    last_error CLOB,
    next_attempt_at BIGINT NOT NULL,
    created_at BIGINT NOT NULL,
    updated_at BIGINT NOT NULL,
    delivered_at BIGINT
);

CREATE UNIQUE INDEX IF NOT EXISTS ux_native_submission_idempotency
    ON native_submission (mailbox_id, idempotency_key);
CREATE INDEX IF NOT EXISTS ix_native_submission_due
    ON native_submission (status, next_attempt_at);
CREATE INDEX IF NOT EXISTS ix_native_submission_mailbox
    ON native_submission (mailbox_id, created_at);
