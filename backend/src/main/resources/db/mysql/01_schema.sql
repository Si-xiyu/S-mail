-- SmartMail MySQL 8 生产环境建表脚本 (InnoDB / utf8mb4)
CREATE DATABASE IF NOT EXISTS smartmail
    DEFAULT CHARACTER SET utf8mb4
    DEFAULT COLLATE utf8mb4_unicode_ci;

USE smartmail;

CREATE TABLE IF NOT EXISTS sys_user (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    email VARCHAR(128) NOT NULL UNIQUE,
    username VARCHAR(64) NOT NULL,
    password_hash VARCHAR(128) NOT NULL,
    status VARCHAR(20) NOT NULL DEFAULT 'ACTIVE',
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE IF NOT EXISTS mail_account (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    user_id BIGINT NOT NULL,
    provider VARCHAR(24) NOT NULL,
    email VARCHAR(190) NOT NULL,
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

CREATE TABLE IF NOT EXISTS user_setting (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    user_id BIGINT NOT NULL UNIQUE,
    ai_enabled TINYINT(1) NOT NULL DEFAULT 1,
    agent_auto_write_enabled TINYINT(1) NOT NULL DEFAULT 0,
    pre_send_check_enabled TINYINT(1) NOT NULL DEFAULT 1,
    llm_provider VARCHAR(40) NULL,
    llm_base_url VARCHAR(255) NULL,
    llm_model VARCHAR(128) NULL,
    llm_api_key_encrypted VARCHAR(1024) NULL,
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    CONSTRAINT fk_user_setting_user FOREIGN KEY (user_id) REFERENCES sys_user(id) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE IF NOT EXISTS mail_message (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    message_no VARCHAR(64) NOT NULL UNIQUE,
    sender_id BIGINT NOT NULL,
    sender_email VARCHAR(190) NOT NULL,
    reply_to VARCHAR(190),
    subject VARCHAR(255) NOT NULL,
    content_text MEDIUMTEXT,
    content_html MEDIUMTEXT,
    has_attachment TINYINT(1) NOT NULL DEFAULT 0,
    thread_id BIGINT NULL,
    parent_mail_id BIGINT NULL,
    sent_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    INDEX idx_mail_sender (sender_id),
    INDEX idx_mail_thread (thread_id),
    INDEX idx_mail_parent (parent_mail_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE IF NOT EXISTS mail_recipient (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    mail_id BIGINT NOT NULL,
    recipient_id BIGINT NULL,
    recipient_email VARCHAR(190) NOT NULL,
    recipient_type VARCHAR(10) NOT NULL,
    delivery_status VARCHAR(20) NOT NULL,
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    INDEX idx_recipient_mail (mail_id),
    CONSTRAINT fk_recipient_mail FOREIGN KEY (mail_id) REFERENCES mail_message(id) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE IF NOT EXISTS mailbox_item (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    user_id BIGINT NOT NULL,
    mail_id BIGINT NOT NULL,
    folder VARCHAR(20) NOT NULL,
    account_id BIGINT,
    account_email VARCHAR(190),
    original_folder VARCHAR(20) NULL,
    read_flag TINYINT(1) NOT NULL DEFAULT 0,
    star_flag TINYINT(1) NOT NULL DEFAULT 0,
    deleted_flag TINYINT(1) NOT NULL DEFAULT 0,
    priority VARCHAR(20) NOT NULL DEFAULT 'NORMAL',
    received_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    INDEX idx_mailbox_account (user_id, account_id, folder, deleted_flag),
    INDEX idx_mailbox_user_folder (user_id, folder, deleted_flag),
    INDEX idx_mailbox_user_received (user_id, received_at, deleted_flag),
    CONSTRAINT fk_mailbox_user FOREIGN KEY (user_id) REFERENCES sys_user(id) ON DELETE CASCADE,
    CONSTRAINT fk_mailbox_mail FOREIGN KEY (mail_id) REFERENCES mail_message(id) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE IF NOT EXISTS pending_attachment (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    uploader_id BIGINT NOT NULL,
    original_name VARCHAR(255) NOT NULL,
    storage_path VARCHAR(500) NOT NULL,
    mime_type VARCHAR(128),
    file_size BIGINT NOT NULL DEFAULT 0,
    sha256 VARCHAR(128),
    status VARCHAR(20) NOT NULL DEFAULT 'UPLOADED',
    bound_mail_id BIGINT NULL,
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    INDEX idx_pending_uploader (uploader_id, status)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE IF NOT EXISTS mail_attachment (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    mail_id BIGINT NULL,
    uploader_id BIGINT NOT NULL,
    original_name VARCHAR(255) NOT NULL,
    storage_path VARCHAR(500) NOT NULL,
    mime_type VARCHAR(128),
    file_size BIGINT NOT NULL DEFAULT 0,
    sha256 VARCHAR(128),
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    INDEX idx_attachment_mail (mail_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE IF NOT EXISTS mail_category (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    user_id BIGINT NOT NULL,
    name VARCHAR(64) NOT NULL,
    color VARCHAR(20) NOT NULL DEFAULT '#64748b',
    sort_order INT NOT NULL DEFAULT 0,
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    INDEX idx_category_user (user_id),
    INDEX idx_category_user_name (user_id, name)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE IF NOT EXISTS mail_category_assignment (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    user_id BIGINT NOT NULL,
    category_id BIGINT NOT NULL,
    mail_id BIGINT NOT NULL,
    assignment_source VARCHAR(20) NOT NULL DEFAULT 'MANUAL',
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    INDEX idx_assignment_user_mail (user_id, mail_id),
    INDEX idx_assignment_category (category_id),
    UNIQUE INDEX idx_assignment_unique (user_id, mail_id, category_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE IF NOT EXISTS mail_ai_result (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    mail_id BIGINT NOT NULL,
    user_id BIGINT NOT NULL,
    result_type VARCHAR(40) NOT NULL,
    result_json MEDIUMTEXT NOT NULL,
    status VARCHAR(20) NOT NULL,
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    INDEX idx_ai_mail_user_type (mail_id, user_id, result_type)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE IF NOT EXISTS ai_analysis_task (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    item_id BIGINT NOT NULL,
    mail_id BIGINT NOT NULL,
    user_id BIGINT NOT NULL,
    task_type VARCHAR(40) NOT NULL DEFAULT 'FULL_ANALYSIS',
    status VARCHAR(20) NOT NULL DEFAULT 'PENDING',
    retry_count INT NOT NULL DEFAULT 0,
    error_message VARCHAR(500),
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    INDEX idx_analysis_task_pending (status, created_at),
    INDEX idx_analysis_task_item (item_id, user_id, status),
    INDEX idx_analysis_task_mail_user (mail_id, user_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE IF NOT EXISTS mail_provider_message (
    account_id BIGINT NOT NULL,
    remote_key VARCHAR(191) COLLATE utf8mb4_bin NOT NULL,
    mail_id BIGINT NOT NULL,
    internet_message_id VARCHAR(512),
    thread_key VARCHAR(255),
    needs_body TINYINT(1) NOT NULL DEFAULT 0,
    FOREIGN KEY (account_id) REFERENCES mail_account(id) ON DELETE CASCADE,
    FOREIGN KEY (mail_id) REFERENCES mail_message(id) ON DELETE CASCADE,
    PRIMARY KEY (account_id, remote_key),
    INDEX idx_provider_mail (account_id, mail_id),
    INDEX idx_provider_thread (account_id, thread_key)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

-- 原生邮箱 Core 侧身份与发信 submission 映射。详见 07_native_mail.sql。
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
    UNIQUE KEY uk_native_server (server_mailbox_id),
    CONSTRAINT fk_native_mailbox_user FOREIGN KEY (user_id) REFERENCES sys_user(id) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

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
    UNIQUE KEY uk_native_submission_server (server_submission_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;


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

-- 可选的 Key → 内置 Bot 绑定。仅用于归因展示，不改变权限；旧库由
-- 12_agent_key_bot_binding.sql 补建，二者保持同一表结构。
CREATE TABLE IF NOT EXISTS agent_key_bot_binding (
    key_id BIGINT NOT NULL PRIMARY KEY,
    bot_id VARCHAR(64) NOT NULL,
    bound_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT fk_agent_key_bot_key FOREIGN KEY (key_id) REFERENCES agent_api_key(id) ON DELETE CASCADE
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

CREATE TABLE IF NOT EXISTS agent_send_request (
    request_id VARCHAR(64) PRIMARY KEY,
    user_id BIGINT NOT NULL,
    mailbox_id BIGINT NOT NULL,
    mailbox_kind VARCHAR(16) NOT NULL DEFAULT 'CONNECTED',
    mailbox_email VARCHAR(190) NOT NULL,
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

-- 内置 Bot 的会话与消息记录。kind=run 本轮只保留字段，不产生数据。
CREATE TABLE IF NOT EXISTS bot_session (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    user_id BIGINT NOT NULL,
    bot_id VARCHAR(64) NOT NULL,
    title VARCHAR(200) NULL,
    kind VARCHAR(16) NOT NULL DEFAULT 'chat',
    created_at TIMESTAMP(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    updated_at TIMESTAMP(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6) ON UPDATE CURRENT_TIMESTAMP(6),
    last_message_at TIMESTAMP(6) NULL,
    INDEX idx_bot_session_user_bot (user_id, bot_id, last_message_at),
    CONSTRAINT fk_bot_session_user FOREIGN KEY (user_id) REFERENCES sys_user(id) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE IF NOT EXISTS bot_message (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    session_id BIGINT NOT NULL,
    role VARCHAR(16) NOT NULL,
    content TEXT NULL,
    tool_calls TEXT NULL,
    created_at TIMESTAMP(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    INDEX idx_bot_message_session (session_id, created_at),
    CONSTRAINT fk_bot_message_session FOREIGN KEY (session_id) REFERENCES bot_session(id) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

-- 通知已读/已处理状态。旧库增量升级见 11_notification_state.sql。
CREATE TABLE IF NOT EXISTS notification_state (
    user_id BIGINT NOT NULL,
    kind VARCHAR(24) NOT NULL,
    source_id BIGINT NOT NULL,
    group_key VARCHAR(48) NOT NULL,
    progress SMALLINT NOT NULL,
    PRIMARY KEY (user_id, kind, source_id, group_key),
    FOREIGN KEY (user_id) REFERENCES sys_user(id) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

-- 触发引擎：收信/定时事件 → 内置 Bot 自动运行或本地外部 Agent Webhook。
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
