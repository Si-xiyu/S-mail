-- Unified SmartMail V1 schema baseline managed by Flyway (compatible with H2 MODE=MySQL and MySQL 8).

CREATE TABLE sys_user (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    email VARCHAR(128) NOT NULL UNIQUE,
    username VARCHAR(64) NOT NULL,
    password_hash VARCHAR(128) NOT NULL,
    default_account_id BIGINT NULL,
    status VARCHAR(20) NOT NULL DEFAULT 'ACTIVE',
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE TABLE user_setting (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    user_id BIGINT NOT NULL UNIQUE,
    ai_enabled BOOLEAN NOT NULL DEFAULT TRUE,
    agent_auto_write_enabled BOOLEAN NOT NULL DEFAULT FALSE,
    pre_send_check_enabled BOOLEAN NOT NULL DEFAULT TRUE,
    llm_provider VARCHAR(40),
    llm_base_url VARCHAR(255),
    llm_model VARCHAR(128),
    llm_api_key_encrypted VARCHAR(1024),
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE TABLE mail_account (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    user_id BIGINT NOT NULL,
    provider_type VARCHAR(32) NOT NULL,
    provider_account_id VARCHAR(191) NOT NULL,
    email_address VARCHAR(191) NOT NULL,
    display_name VARCHAR(128),
    status VARCHAR(32) NOT NULL DEFAULT 'ACTIVE',
    credentials_encrypted TEXT,
    sync_cursor VARCHAR(255),
    sync_status VARCHAR(32) NOT NULL DEFAULT 'IDLE',
    last_synced_at TIMESTAMP NULL,
    last_error VARCHAR(500),
    capabilities_json TEXT,
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE TABLE mail_message (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    message_no VARCHAR(64) NOT NULL UNIQUE,
    account_id BIGINT NULL,
    provider_type VARCHAR(32) NOT NULL DEFAULT 'SMARTMAIL',
    provider_message_id VARCHAR(191),
    provider_thread_id VARCHAR(191),
    rfc_message_id VARCHAR(255),
    sender_id BIGINT NULL,
    sender_email VARCHAR(191) NOT NULL,
    subject VARCHAR(255) NOT NULL,
    content_text TEXT,
    content_html TEXT,
    has_attachment BOOLEAN NOT NULL DEFAULT FALSE,
    thread_id BIGINT,
    parent_mail_id BIGINT,
    delivery_status VARCHAR(32) NOT NULL DEFAULT 'DELIVERED',
    cache_status VARCHAR(32) NOT NULL DEFAULT 'FULL',
    sent_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE TABLE mail_recipient (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    mail_id BIGINT NOT NULL,
    recipient_id BIGINT,
    recipient_email VARCHAR(191) NOT NULL,
    recipient_type VARCHAR(10) NOT NULL,
    delivery_status VARCHAR(32) NOT NULL,
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE TABLE mailbox_item (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    user_id BIGINT NOT NULL,
    account_id BIGINT NULL,
    mail_id BIGINT NOT NULL,
    provider_message_id VARCHAR(191),
    provider_folder_id VARCHAR(128),
    provider_label_ids TEXT,
    remote_version VARCHAR(128),
    sync_status VARCHAR(32) NOT NULL DEFAULT 'SYNCED',
    folder VARCHAR(20) NOT NULL,
    original_folder VARCHAR(20),
    read_flag BOOLEAN NOT NULL DEFAULT FALSE,
    star_flag BOOLEAN NOT NULL DEFAULT FALSE,
    deleted_flag BOOLEAN NOT NULL DEFAULT FALSE,
    priority VARCHAR(20) NOT NULL DEFAULT 'NORMAL',
    received_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE TABLE pending_attachment (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    uploader_id BIGINT NOT NULL,
    original_name VARCHAR(255) NOT NULL,
    storage_path VARCHAR(500) NOT NULL,
    mime_type VARCHAR(128),
    file_size BIGINT NOT NULL DEFAULT 0,
    sha256 VARCHAR(128),
    status VARCHAR(20) NOT NULL DEFAULT 'UPLOADED',
    bound_mail_id BIGINT,
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE TABLE mail_attachment (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    mail_id BIGINT,
    uploader_id BIGINT NOT NULL,
    original_name VARCHAR(255) NOT NULL,
    storage_path VARCHAR(500) NOT NULL,
    mime_type VARCHAR(128),
    file_size BIGINT NOT NULL DEFAULT 0,
    sha256 VARCHAR(128),
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE TABLE mail_category (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    user_id BIGINT NOT NULL,
    name VARCHAR(64) NOT NULL,
    color VARCHAR(20) NOT NULL DEFAULT '#64748b',
    sort_order INT NOT NULL DEFAULT 0,
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE TABLE mail_category_assignment (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    user_id BIGINT NOT NULL,
    category_id BIGINT NOT NULL,
    mail_id BIGINT NOT NULL,
    assignment_source VARCHAR(20) NOT NULL DEFAULT 'MANUAL',
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE TABLE mail_ai_result (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    mail_id BIGINT NOT NULL,
    user_id BIGINT NOT NULL,
    account_id BIGINT NULL,
    result_type VARCHAR(40) NOT NULL,
    result_json TEXT NOT NULL,
    status VARCHAR(20) NOT NULL,
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE TABLE ai_analysis_task (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    item_id BIGINT NOT NULL,
    mail_id BIGINT NOT NULL,
    user_id BIGINT NOT NULL,
    account_id BIGINT NULL,
    task_type VARCHAR(40) NOT NULL DEFAULT 'FULL_ANALYSIS',
    status VARCHAR(20) NOT NULL DEFAULT 'PENDING',
    retry_count INT NOT NULL DEFAULT 0,
    error_message VARCHAR(500),
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE UNIQUE INDEX uk_mail_account_user_provider_email
    ON mail_account(user_id, provider_type, email_address);
CREATE INDEX idx_mail_account_user
    ON mail_account(user_id, status);
CREATE INDEX idx_mail_account_email_provider
    ON mail_account(provider_type, email_address, status);

CREATE INDEX idx_mail_message_account ON mail_message(account_id);
CREATE INDEX idx_mail_thread ON mail_message(thread_id);
CREATE INDEX idx_mail_parent ON mail_message(parent_mail_id);
CREATE INDEX idx_recipient_mail ON mail_recipient(mail_id);

CREATE INDEX idx_mailbox_user_folder ON mailbox_item(user_id, folder, deleted_flag);
CREATE INDEX idx_mailbox_user_account_folder ON mailbox_item(user_id, account_id, folder, deleted_flag);
CREATE INDEX idx_mailbox_user_received ON mailbox_item(user_id, received_at, deleted_flag);
CREATE UNIQUE INDEX uk_mailbox_account_provider_msg ON mailbox_item(account_id, provider_message_id);

CREATE INDEX idx_pending_uploader ON pending_attachment(uploader_id, status);
CREATE INDEX idx_attachment_mail ON mail_attachment(mail_id);
CREATE INDEX idx_category_user ON mail_category(user_id);
CREATE INDEX idx_category_user_name ON mail_category(user_id, name);
CREATE INDEX idx_assignment_user_mail ON mail_category_assignment(user_id, mail_id);
CREATE INDEX idx_assignment_category ON mail_category_assignment(category_id);
CREATE UNIQUE INDEX idx_assignment_unique ON mail_category_assignment(user_id, mail_id, category_id);

CREATE INDEX idx_ai_mail_user_type ON mail_ai_result(mail_id, user_id, result_type);
CREATE INDEX idx_ai_user_account ON mail_ai_result(user_id, account_id);
CREATE INDEX idx_analysis_task_pending ON ai_analysis_task(status, created_at);
CREATE INDEX idx_analysis_task_item ON ai_analysis_task(item_id, user_id, status);
CREATE INDEX idx_analysis_task_mail_user ON ai_analysis_task(mail_id, user_id);
CREATE INDEX idx_analysis_task_user_account ON ai_analysis_task(user_id, account_id);
