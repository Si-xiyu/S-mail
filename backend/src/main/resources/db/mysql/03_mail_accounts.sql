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
    needs_body TINYINT(1) NOT NULL DEFAULT 0,
    FOREIGN KEY (account_id) REFERENCES mail_account(id) ON DELETE CASCADE,
    FOREIGN KEY (mail_id) REFERENCES mail_message(id) ON DELETE CASCADE,
    PRIMARY KEY (account_id, remote_key)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
CREATE INDEX idx_provider_mail ON mail_provider_message(account_id, mail_id);
CREATE INDEX idx_provider_thread ON mail_provider_message(account_id, thread_key);
