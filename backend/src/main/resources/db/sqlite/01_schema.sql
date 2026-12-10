-- SmartMail 客户端 SQLite 建表脚本（存储配置档：sqlite）
--
-- 与 db/mysql/01_schema.sql 保持同一套业务表，但按 SQLite 方言改写：
--   * 自增主键使用 INTEGER PRIMARY KEY AUTOINCREMENT；
--   * 不使用 ENGINE / CHARSET / ON UPDATE CURRENT_TIMESTAMP；
--   * 布尔值落为 INTEGER 0/1；
--   * 时间统一写 UTC 文本，格式 ISO-8601（strftime('%Y-%m-%dT%H:%M:%f','now')），
--     便于 JDBC 与 LocalDateTime 互转及按字符串比较；
--   * 索引从建表语句拆成独立的 CREATE INDEX。
--
-- 客户端业务逻辑不按存储分支；本脚本只由 SqliteSchemaInitializer 在
-- PRAGMA user_version 不足时执行，重复执行安全（IF NOT EXISTS）。
-- 凭证边界见 docs/design/sqlite-profile.md：上游 Gmail/IMAP/SMTP 凭证不得写入本库。

CREATE TABLE IF NOT EXISTS sys_user (
    id INTEGER PRIMARY KEY AUTOINCREMENT,
    email VARCHAR(128) NOT NULL UNIQUE,
    username VARCHAR(64) NOT NULL,
    password_hash VARCHAR(128) NOT NULL,
    status VARCHAR(20) NOT NULL DEFAULT 'ACTIVE',
    created_at TIMESTAMP NOT NULL DEFAULT (strftime('%Y-%m-%dT%H:%M:%f', 'now')),
    updated_at TIMESTAMP NOT NULL DEFAULT (strftime('%Y-%m-%dT%H:%M:%f', 'now'))
);

CREATE TABLE IF NOT EXISTS mail_account (
    id INTEGER PRIMARY KEY AUTOINCREMENT,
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
);

CREATE TABLE IF NOT EXISTS user_setting (
    id INTEGER PRIMARY KEY AUTOINCREMENT,
    user_id BIGINT NOT NULL UNIQUE,
    ai_enabled INTEGER NOT NULL DEFAULT 1,
    agent_auto_write_enabled INTEGER NOT NULL DEFAULT 0,
    pre_send_check_enabled INTEGER NOT NULL DEFAULT 1,
    llm_provider VARCHAR(40) NULL,
    llm_base_url VARCHAR(255) NULL,
    llm_model VARCHAR(128) NULL,
    llm_api_key_encrypted VARCHAR(1024) NULL,
    created_at TIMESTAMP NOT NULL DEFAULT (strftime('%Y-%m-%dT%H:%M:%f', 'now')),
    updated_at TIMESTAMP NOT NULL DEFAULT (strftime('%Y-%m-%dT%H:%M:%f', 'now')),
    FOREIGN KEY (user_id) REFERENCES sys_user(id) ON DELETE CASCADE
);

CREATE TABLE IF NOT EXISTS mail_message (
    id INTEGER PRIMARY KEY AUTOINCREMENT,
    message_no VARCHAR(64) NOT NULL UNIQUE,
    sender_id BIGINT NOT NULL,
    sender_email VARCHAR(190) NOT NULL,
    reply_to VARCHAR(190),
    subject VARCHAR(255) NOT NULL,
    content_text TEXT,
    content_html TEXT,
    has_attachment INTEGER NOT NULL DEFAULT 0,
    thread_id BIGINT NULL,
    parent_mail_id BIGINT NULL,
    sent_at TIMESTAMP NOT NULL DEFAULT (strftime('%Y-%m-%dT%H:%M:%f', 'now')),
    created_at TIMESTAMP NOT NULL DEFAULT (strftime('%Y-%m-%dT%H:%M:%f', 'now'))
);

CREATE TABLE IF NOT EXISTS mail_recipient (
    id INTEGER PRIMARY KEY AUTOINCREMENT,
    mail_id BIGINT NOT NULL,
    recipient_id BIGINT NULL,
    recipient_email VARCHAR(190) NOT NULL,
    recipient_type VARCHAR(10) NOT NULL,
    delivery_status VARCHAR(20) NOT NULL,
    created_at TIMESTAMP NOT NULL DEFAULT (strftime('%Y-%m-%dT%H:%M:%f', 'now')),
    FOREIGN KEY (mail_id) REFERENCES mail_message(id) ON DELETE CASCADE
);

CREATE TABLE IF NOT EXISTS mailbox_item (
    id INTEGER PRIMARY KEY AUTOINCREMENT,
    user_id BIGINT NOT NULL,
    mail_id BIGINT NOT NULL,
    folder VARCHAR(20) NOT NULL,
    account_id BIGINT,
    account_email VARCHAR(190),
    original_folder VARCHAR(20) NULL,
    read_flag INTEGER NOT NULL DEFAULT 0,
    star_flag INTEGER NOT NULL DEFAULT 0,
    deleted_flag INTEGER NOT NULL DEFAULT 0,
    priority VARCHAR(20) NOT NULL DEFAULT 'NORMAL',
    received_at TIMESTAMP NOT NULL DEFAULT (strftime('%Y-%m-%dT%H:%M:%f', 'now')),
    updated_at TIMESTAMP NOT NULL DEFAULT (strftime('%Y-%m-%dT%H:%M:%f', 'now')),
    FOREIGN KEY (user_id) REFERENCES sys_user(id) ON DELETE CASCADE,
    FOREIGN KEY (mail_id) REFERENCES mail_message(id) ON DELETE CASCADE
);

CREATE TABLE IF NOT EXISTS pending_attachment (
    id INTEGER PRIMARY KEY AUTOINCREMENT,
    uploader_id BIGINT NOT NULL,
    original_name VARCHAR(255) NOT NULL,
    storage_path VARCHAR(500) NOT NULL,
    mime_type VARCHAR(128),
    file_size BIGINT NOT NULL DEFAULT 0,
    sha256 VARCHAR(128),
    status VARCHAR(20) NOT NULL DEFAULT 'UPLOADED',
    bound_mail_id BIGINT NULL,
    created_at TIMESTAMP NOT NULL DEFAULT (strftime('%Y-%m-%dT%H:%M:%f', 'now')),
    updated_at TIMESTAMP NOT NULL DEFAULT (strftime('%Y-%m-%dT%H:%M:%f', 'now'))
);

CREATE TABLE IF NOT EXISTS mail_attachment (
    id INTEGER PRIMARY KEY AUTOINCREMENT,
    mail_id BIGINT NULL,
    uploader_id BIGINT NOT NULL,
    original_name VARCHAR(255) NOT NULL,
    storage_path VARCHAR(500) NOT NULL,
    mime_type VARCHAR(128),
    file_size BIGINT NOT NULL DEFAULT 0,
    sha256 VARCHAR(128),
    created_at TIMESTAMP NOT NULL DEFAULT (strftime('%Y-%m-%dT%H:%M:%f', 'now'))
);

CREATE TABLE IF NOT EXISTS mail_category (
    id INTEGER PRIMARY KEY AUTOINCREMENT,
    user_id BIGINT NOT NULL,
    name VARCHAR(64) NOT NULL,
    color VARCHAR(20) NOT NULL DEFAULT '#64748b',
    sort_order INT NOT NULL DEFAULT 0,
    created_at TIMESTAMP NOT NULL DEFAULT (strftime('%Y-%m-%dT%H:%M:%f', 'now')),
    updated_at TIMESTAMP NOT NULL DEFAULT (strftime('%Y-%m-%dT%H:%M:%f', 'now'))
);

CREATE TABLE IF NOT EXISTS mail_category_assignment (
    id INTEGER PRIMARY KEY AUTOINCREMENT,
    user_id BIGINT NOT NULL,
    category_id BIGINT NOT NULL,
    mail_id BIGINT NOT NULL,
    assignment_source VARCHAR(20) NOT NULL DEFAULT 'MANUAL',
    created_at TIMESTAMP NOT NULL DEFAULT (strftime('%Y-%m-%dT%H:%M:%f', 'now')),
    UNIQUE (user_id, mail_id, category_id)
);

CREATE TABLE IF NOT EXISTS mail_ai_result (
    id INTEGER PRIMARY KEY AUTOINCREMENT,
    mail_id BIGINT NOT NULL,
    user_id BIGINT NOT NULL,
    result_type VARCHAR(40) NOT NULL,
    result_json TEXT NOT NULL,
    status VARCHAR(20) NOT NULL,
    created_at TIMESTAMP NOT NULL DEFAULT (strftime('%Y-%m-%dT%H:%M:%f', 'now')),
    updated_at TIMESTAMP NOT NULL DEFAULT (strftime('%Y-%m-%dT%H:%M:%f', 'now'))
);

CREATE TABLE IF NOT EXISTS ai_analysis_task (
    id INTEGER PRIMARY KEY AUTOINCREMENT,
    item_id BIGINT NOT NULL,
    mail_id BIGINT NOT NULL,
    user_id BIGINT NOT NULL,
    task_type VARCHAR(40) NOT NULL DEFAULT 'FULL_ANALYSIS',
    status VARCHAR(20) NOT NULL DEFAULT 'PENDING',
    retry_count INT NOT NULL DEFAULT 0,
    error_message VARCHAR(500),
    created_at TIMESTAMP NOT NULL DEFAULT (strftime('%Y-%m-%dT%H:%M:%f', 'now')),
    updated_at TIMESTAMP NOT NULL DEFAULT (strftime('%Y-%m-%dT%H:%M:%f', 'now'))
);

-- remote_key 在 MySQL 使用 utf8mb4_bin 区分大小写；SQLite 文本默认 BINARY 比较，语义一致。
CREATE TABLE IF NOT EXISTS mail_provider_message (
    account_id BIGINT NOT NULL,
    remote_key VARCHAR(191) NOT NULL COLLATE BINARY,
    mail_id BIGINT NOT NULL,
    internet_message_id VARCHAR(512),
    thread_key VARCHAR(255),
    needs_body INTEGER NOT NULL DEFAULT 0,
    PRIMARY KEY (account_id, remote_key),
    FOREIGN KEY (account_id) REFERENCES mail_account(id) ON DELETE CASCADE,
    FOREIGN KEY (mail_id) REFERENCES mail_message(id) ON DELETE CASCADE
);

CREATE TABLE IF NOT EXISTS native_mailbox (
    id INTEGER NOT NULL PRIMARY KEY,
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
    created_at TIMESTAMP NOT NULL DEFAULT (strftime('%Y-%m-%dT%H:%M:%f', 'now')),
    updated_at TIMESTAMP NOT NULL DEFAULT (strftime('%Y-%m-%dT%H:%M:%f', 'now')),
    deleted_at TIMESTAMP NULL,
    UNIQUE (active_address),
    UNIQUE (server_mailbox_id),
    FOREIGN KEY (user_id) REFERENCES sys_user(id) ON DELETE CASCADE
);

CREATE TABLE IF NOT EXISTS native_submission (
    id INTEGER PRIMARY KEY AUTOINCREMENT,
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
    submitted_at TIMESTAMP NOT NULL DEFAULT (strftime('%Y-%m-%dT%H:%M:%f', 'now')),
    updated_at TIMESTAMP NOT NULL DEFAULT (strftime('%Y-%m-%dT%H:%M:%f', 'now')),
    UNIQUE (mailbox_id, idempotency_key),
    UNIQUE (server_submission_id)
);

CREATE TABLE IF NOT EXISTS agent_api_key (
    id INTEGER PRIMARY KEY AUTOINCREMENT,
    user_id BIGINT NOT NULL,
    mailbox_type VARCHAR(20) NOT NULL DEFAULT 'ACCOUNT',
    mailbox_id BIGINT NOT NULL,
    name VARCHAR(80) NOT NULL,
    key_prefix VARCHAR(24) NOT NULL,
    key_hash VARCHAR(64) NOT NULL UNIQUE,
    read_allowed INTEGER NOT NULL DEFAULT 1,
    send_policy VARCHAR(24) NOT NULL DEFAULT 'FORBIDDEN',
    status VARCHAR(16) NOT NULL DEFAULT 'ACTIVE',
    created_at TIMESTAMP NOT NULL DEFAULT (strftime('%Y-%m-%dT%H:%M:%f', 'now')),
    last_used_at TIMESTAMP NULL,
    revoked_at TIMESTAMP NULL,
    revoked_reason VARCHAR(255),
    FOREIGN KEY (user_id) REFERENCES sys_user(id) ON DELETE CASCADE
);

CREATE TABLE IF NOT EXISTS agent_access_audit (
    id INTEGER PRIMARY KEY AUTOINCREMENT,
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
    created_at TIMESTAMP NOT NULL DEFAULT (strftime('%Y-%m-%dT%H:%M:%f', 'now'))
);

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
    recipients_json TEXT NOT NULL,
    subject VARCHAR(255) NOT NULL,
    content_text TEXT NULL,
    content_html TEXT NULL,
    attachment_count INT NOT NULL DEFAULT 0,
    status VARCHAR(20) NOT NULL DEFAULT 'PENDING',
    reject_reason VARCHAR(500) NULL,
    cancel_reason VARCHAR(500) NULL,
    error_message VARCHAR(500) NULL,
    result_json TEXT NULL,
    attempts INT NOT NULL DEFAULT 0,
    version BIGINT NOT NULL DEFAULT 0,
    created_at TIMESTAMP NOT NULL DEFAULT (strftime('%Y-%m-%dT%H:%M:%f', 'now')),
    updated_at TIMESTAMP NOT NULL DEFAULT (strftime('%Y-%m-%dT%H:%M:%f', 'now')),
    approved_at TIMESTAMP NULL,
    rejected_at TIMESTAMP NULL,
    cancelled_at TIMESTAMP NULL,
    submitting_at TIMESTAMP NULL,
    submitted_at TIMESTAMP NULL,
    completed_at TIMESTAMP NULL,
    UNIQUE (user_id, key_id, client_request_id)
);

CREATE TABLE IF NOT EXISTS agent_send_attachment (
    id INTEGER PRIMARY KEY AUTOINCREMENT,
    request_id VARCHAR(64) NOT NULL,
    pending_attachment_id BIGINT NULL,
    original_name VARCHAR(255) NOT NULL,
    mime_type VARCHAR(128) NULL,
    file_size BIGINT NOT NULL DEFAULT 0,
    sha256 VARCHAR(64) NULL,
    storage_path VARCHAR(500) NOT NULL,
    created_at TIMESTAMP NOT NULL DEFAULT (strftime('%Y-%m-%dT%H:%M:%f', 'now')),
    FOREIGN KEY (request_id) REFERENCES agent_send_request(request_id) ON DELETE CASCADE
);

-- 内置 Bot 的会话与消息记录。kind=run 本轮只保留字段，不产生数据。
CREATE TABLE IF NOT EXISTS bot_session (
    id INTEGER PRIMARY KEY AUTOINCREMENT,
    user_id BIGINT NOT NULL,
    bot_id VARCHAR(64) NOT NULL,
    title VARCHAR(200) NULL,
    kind VARCHAR(16) NOT NULL DEFAULT 'chat',
    created_at TIMESTAMP(6) NOT NULL DEFAULT (strftime('%Y-%m-%dT%H:%M:%f', 'now')),
    updated_at TIMESTAMP(6) NOT NULL DEFAULT (strftime('%Y-%m-%dT%H:%M:%f', 'now')),
    last_message_at TIMESTAMP(6) NULL,
    FOREIGN KEY (user_id) REFERENCES sys_user(id) ON DELETE CASCADE
);

CREATE TABLE IF NOT EXISTS bot_message (
    id INTEGER PRIMARY KEY AUTOINCREMENT,
    session_id BIGINT NOT NULL,
    role VARCHAR(16) NOT NULL,
    content TEXT NULL,
    tool_calls TEXT NULL,
    created_at TIMESTAMP(6) NOT NULL DEFAULT (strftime('%Y-%m-%dT%H:%M:%f', 'now')),
    FOREIGN KEY (session_id) REFERENCES bot_session(id) ON DELETE CASCADE
);

CREATE INDEX IF NOT EXISTS idx_mail_sender ON mail_message(sender_id);
CREATE INDEX IF NOT EXISTS idx_mail_thread ON mail_message(thread_id);
CREATE INDEX IF NOT EXISTS idx_mail_parent ON mail_message(parent_mail_id);
CREATE INDEX IF NOT EXISTS idx_recipient_mail ON mail_recipient(mail_id);
CREATE INDEX IF NOT EXISTS idx_mailbox_account ON mailbox_item(user_id, account_id, folder, deleted_flag);
CREATE INDEX IF NOT EXISTS idx_mailbox_user_folder ON mailbox_item(user_id, folder, deleted_flag);
CREATE INDEX IF NOT EXISTS idx_mailbox_user_received ON mailbox_item(user_id, received_at, deleted_flag);
CREATE INDEX IF NOT EXISTS idx_pending_uploader ON pending_attachment(uploader_id, status);
CREATE INDEX IF NOT EXISTS idx_attachment_mail ON mail_attachment(mail_id);
CREATE INDEX IF NOT EXISTS idx_category_user ON mail_category(user_id);
CREATE INDEX IF NOT EXISTS idx_category_user_name ON mail_category(user_id, name);
CREATE INDEX IF NOT EXISTS idx_assignment_user_mail ON mail_category_assignment(user_id, mail_id);
CREATE INDEX IF NOT EXISTS idx_assignment_category ON mail_category_assignment(category_id);
CREATE INDEX IF NOT EXISTS idx_ai_mail_user_type ON mail_ai_result(mail_id, user_id, result_type);
CREATE INDEX IF NOT EXISTS idx_analysis_task_pending ON ai_analysis_task(status, created_at);
CREATE INDEX IF NOT EXISTS idx_analysis_task_item ON ai_analysis_task(item_id, user_id, status);
CREATE INDEX IF NOT EXISTS idx_analysis_task_mail_user ON ai_analysis_task(mail_id, user_id);
CREATE INDEX IF NOT EXISTS idx_provider_mail ON mail_provider_message(account_id, mail_id);
CREATE INDEX IF NOT EXISTS idx_provider_thread ON mail_provider_message(account_id, thread_key);
CREATE INDEX IF NOT EXISTS idx_native_user ON native_mailbox(user_id, status);
CREATE INDEX IF NOT EXISTS idx_native_server ON native_mailbox(server_mailbox_id);
CREATE INDEX IF NOT EXISTS idx_native_submission_mail ON native_submission(mailbox_id, mail_id);
CREATE INDEX IF NOT EXISTS idx_native_submission_server ON native_submission(server_submission_id);
CREATE INDEX IF NOT EXISTS idx_agent_key_mailbox ON agent_api_key(user_id, mailbox_type, mailbox_id, status);
CREATE INDEX IF NOT EXISTS idx_agent_key_mailbox_id ON agent_api_key(mailbox_type, mailbox_id, status);
CREATE INDEX IF NOT EXISTS idx_agent_key_status ON agent_api_key(status);
CREATE INDEX IF NOT EXISTS idx_agent_audit_key ON agent_access_audit(key_id, created_at);
CREATE INDEX IF NOT EXISTS idx_agent_audit_mailbox ON agent_access_audit(mailbox_type, mailbox_id, created_at);
CREATE INDEX IF NOT EXISTS idx_agent_audit_decision ON agent_access_audit(decision, created_at);
CREATE INDEX IF NOT EXISTS idx_agent_send_request_user_status ON agent_send_request(user_id, status, created_at);
CREATE INDEX IF NOT EXISTS idx_agent_send_request_mailbox ON agent_send_request(user_id, mailbox_id, status);
CREATE INDEX IF NOT EXISTS idx_agent_send_attachment_request ON agent_send_attachment(request_id);
CREATE INDEX IF NOT EXISTS idx_bot_session_user_bot ON bot_session(user_id, bot_id, last_message_at);
CREATE INDEX IF NOT EXISTS idx_bot_message_session ON bot_message(session_id, created_at);

CREATE TABLE IF NOT EXISTS agent_trigger (
    id INTEGER PRIMARY KEY AUTOINCREMENT,
    user_id BIGINT NOT NULL,
    name VARCHAR(80) NOT NULL,
    trigger_type VARCHAR(24) NOT NULL,
    target_type VARCHAR(16) NOT NULL,
    bot_id VARCHAR(64),
    webhook_url VARCHAR(512),
    webhook_secret VARCHAR(128),
    cron_expression VARCHAR(64),
    mailbox_id BIGINT,
    enabled BOOLEAN NOT NULL DEFAULT 1,
    last_fired_at TIMESTAMP,
    last_status VARCHAR(24),
    last_detail VARCHAR(512),
    last_session_id BIGINT,
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    FOREIGN KEY (user_id) REFERENCES sys_user(id) ON DELETE CASCADE
);
CREATE INDEX IF NOT EXISTS idx_agent_trigger_user ON agent_trigger(user_id, enabled);
CREATE INDEX IF NOT EXISTS idx_agent_trigger_schedule ON agent_trigger(trigger_type, enabled);
