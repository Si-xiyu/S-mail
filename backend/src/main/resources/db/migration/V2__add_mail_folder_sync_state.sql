-- Phase 3: per-folder IMAP UIDVALIDITY & UID sync state + RFC Message-ID lookup index.

CREATE TABLE mail_account_folder (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    account_id BIGINT NOT NULL,
    user_id BIGINT NOT NULL,
    remote_folder_name VARCHAR(191) NOT NULL,
    local_folder VARCHAR(32) NOT NULL,
    uid_validity BIGINT NULL,
    last_uid BIGINT NOT NULL DEFAULT 0,
    message_count INT NOT NULL DEFAULT 0,
    unread_count INT NOT NULL DEFAULT 0,
    sync_status VARCHAR(32) NOT NULL DEFAULT 'IDLE',
    last_synced_at TIMESTAMP NULL,
    last_error VARCHAR(500),
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE UNIQUE INDEX uk_account_folder_remote
    ON mail_account_folder(account_id, remote_folder_name);
CREATE INDEX idx_account_folder_user
    ON mail_account_folder(user_id, account_id);
CREATE INDEX idx_mail_message_account_rfc
    ON mail_message(account_id, rfc_message_id);
CREATE INDEX idx_mail_message_rfc
    ON mail_message(rfc_message_id);
