-- Development schema for the in-memory H2 profile. Persistent MySQL deployments
-- must manage schema changes separately and keep spring.sql.init.mode=never.
DROP TABLE IF EXISTS agent_trigger;
DROP TABLE IF EXISTS notification_state;
DROP TABLE IF EXISTS bot_message;
DROP TABLE IF EXISTS bot_session;
DROP TABLE IF EXISTS agent_send_attachment;
DROP TABLE IF EXISTS agent_send_request;
DROP TABLE IF EXISTS agent_access_audit;
DROP TABLE IF EXISTS agent_key_bot_binding;
DROP TABLE IF EXISTS agent_api_key;
DROP TABLE IF EXISTS native_submission;
DROP TABLE IF EXISTS native_mailbox;
DROP TABLE IF EXISTS mail_provider_message;
DROP TABLE IF EXISTS ai_analysis_task;
DROP TABLE IF EXISTS mail_ai_result;
DROP TABLE IF EXISTS mail_category_assignment;
DROP TABLE IF EXISTS mail_category;
DROP TABLE IF EXISTS mail_attachment;
DROP TABLE IF EXISTS pending_attachment;
DROP TABLE IF EXISTS mailbox_item;
DROP TABLE IF EXISTS mail_recipient;
DROP TABLE IF EXISTS mail_message;
DROP TABLE IF EXISTS user_setting;
DROP TABLE IF EXISTS mail_account;
DROP TABLE IF EXISTS sys_user;

CREATE TABLE sys_user (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    email VARCHAR(128) NOT NULL UNIQUE,
    username VARCHAR(64) NOT NULL,
    password_hash VARCHAR(128) NOT NULL,
    status VARCHAR(20) NOT NULL DEFAULT 'ACTIVE',
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP
);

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
    preset VARCHAR(24),
    imap_host VARCHAR(255),
    imap_port INT,
    imap_security VARCHAR(16),
    smtp_host VARCHAR(255),
    smtp_port INT,
    smtp_security VARCHAR(16),
    UNIQUE (user_id, provider, email),
    FOREIGN KEY (user_id) REFERENCES sys_user(id) ON DELETE CASCADE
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

CREATE TABLE mail_message (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    message_no VARCHAR(64) NOT NULL UNIQUE,
    sender_id BIGINT NOT NULL,
    sender_email VARCHAR(190) NOT NULL,
    reply_to VARCHAR(190),
    subject VARCHAR(255) NOT NULL,
    content_text TEXT,
    content_html TEXT,
    has_attachment BOOLEAN NOT NULL DEFAULT FALSE,
    thread_id BIGINT,
    parent_mail_id BIGINT,
    sent_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE TABLE mail_recipient (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    mail_id BIGINT NOT NULL,
    recipient_id BIGINT,
    recipient_email VARCHAR(190) NOT NULL,
    recipient_type VARCHAR(10) NOT NULL,
    delivery_status VARCHAR(20) NOT NULL,
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE TABLE mailbox_item (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    user_id BIGINT NOT NULL,
    mail_id BIGINT NOT NULL,
    folder VARCHAR(20) NOT NULL,
    account_id BIGINT,
    account_email VARCHAR(190),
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
    task_type VARCHAR(40) NOT NULL DEFAULT 'FULL_ANALYSIS',
    status VARCHAR(20) NOT NULL DEFAULT 'PENDING',
    retry_count INT NOT NULL DEFAULT 0,
    error_message VARCHAR(500),
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE INDEX idx_mailbox_user_folder ON mailbox_item(user_id, folder, deleted_flag);
CREATE INDEX idx_mailbox_user_received ON mailbox_item(user_id, received_at, deleted_flag);
CREATE INDEX idx_recipient_mail ON mail_recipient(mail_id);
CREATE INDEX idx_mail_thread ON mail_message(thread_id);
CREATE INDEX idx_mail_parent ON mail_message(parent_mail_id);
CREATE INDEX idx_ai_mail_user_type ON mail_ai_result(mail_id, user_id, result_type);
CREATE INDEX idx_pending_uploader ON pending_attachment(uploader_id, status);
CREATE INDEX idx_attachment_mail ON mail_attachment(mail_id);
CREATE INDEX idx_category_user ON mail_category(user_id);
CREATE INDEX idx_category_user_name ON mail_category(user_id, name);
CREATE INDEX idx_assignment_user_mail ON mail_category_assignment(user_id, mail_id);
CREATE INDEX idx_assignment_category ON mail_category_assignment(category_id);
CREATE UNIQUE INDEX idx_assignment_unique ON mail_category_assignment(user_id, mail_id, category_id);
CREATE INDEX idx_analysis_task_pending ON ai_analysis_task(status, created_at);
CREATE INDEX idx_analysis_task_item ON ai_analysis_task(item_id, user_id, status);
CREATE INDEX idx_analysis_task_mail_user ON ai_analysis_task(mail_id, user_id);

CREATE INDEX idx_mailbox_account ON mailbox_item(user_id, account_id, folder, deleted_flag);

CREATE TABLE IF NOT EXISTS mail_provider_message (
    account_id BIGINT NOT NULL,
    remote_key VARCHAR(191) NOT NULL,
    mail_id BIGINT NOT NULL,
    internet_message_id VARCHAR(512),
    thread_key VARCHAR(255),
    needs_body BOOLEAN NOT NULL DEFAULT FALSE,
    FOREIGN KEY (account_id) REFERENCES mail_account(id) ON DELETE CASCADE,
    FOREIGN KEY (mail_id) REFERENCES mail_message(id) ON DELETE CASCADE,
    PRIMARY KEY (account_id, remote_key)
);
CREATE INDEX idx_provider_mail ON mail_provider_message(account_id, mail_id);
CREATE INDEX idx_provider_thread ON mail_provider_message(account_id, thread_key);

CREATE TABLE native_mailbox (
    id BIGINT NOT NULL PRIMARY KEY,
    user_id BIGINT NOT NULL,
    address VARCHAR(190) NOT NULL,
    local_part VARCHAR(64) NOT NULL,
    display_name VARCHAR(128),
    server_mailbox_id VARCHAR(64),
    server_generation INT NOT NULL DEFAULT 0,
    status VARCHAR(16) NOT NULL DEFAULT 'PENDING',
    active_address VARCHAR(190),
    closed_keys INT NOT NULL DEFAULT 0,
    closed_approvals INT NOT NULL DEFAULT 0,
    purged_mails INT NOT NULL DEFAULT 0,
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    deleted_at TIMESTAMP,
    CONSTRAINT uk_native_active_address UNIQUE (active_address),
    CONSTRAINT uk_native_server UNIQUE (server_mailbox_id),
    CONSTRAINT fk_native_mailbox_user FOREIGN KEY (user_id) REFERENCES sys_user(id) ON DELETE CASCADE
);
CREATE INDEX idx_native_user ON native_mailbox(user_id, status);
CREATE INDEX idx_native_server ON native_mailbox(server_mailbox_id);

CREATE TABLE native_submission (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    mailbox_id BIGINT NOT NULL,
    mail_id BIGINT,
    idempotency_key VARCHAR(64) NOT NULL,
    server_submission_id VARCHAR(64),
    rfc_message_id VARCHAR(512),
    payload_hash VARCHAR(64),
    subject VARCHAR(255),
    status VARCHAR(16) NOT NULL DEFAULT 'QUEUED',
    recipients TEXT,
    recipient_results TEXT,
    last_error VARCHAR(500),
    submitted_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT uk_native_submission_idem UNIQUE (mailbox_id, idempotency_key),
    CONSTRAINT uk_native_submission_server UNIQUE (server_submission_id)
);
CREATE INDEX idx_native_submission_mail ON native_submission(mailbox_id, mail_id);
CREATE INDEX idx_native_submission_server ON native_submission(server_submission_id);

CREATE TABLE agent_api_key (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    user_id BIGINT NOT NULL,
    mailbox_type VARCHAR(20) NOT NULL DEFAULT 'ACCOUNT',
    mailbox_id BIGINT NOT NULL,
    name VARCHAR(80) NOT NULL,
    key_prefix VARCHAR(24) NOT NULL,
    key_hash VARCHAR(64) NOT NULL UNIQUE,
    read_allowed BOOLEAN NOT NULL DEFAULT TRUE,
    send_policy VARCHAR(24) NOT NULL DEFAULT 'FORBIDDEN',
    status VARCHAR(16) NOT NULL DEFAULT 'ACTIVE',
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    last_used_at TIMESTAMP NULL,
    revoked_at TIMESTAMP NULL,
    revoked_reason VARCHAR(255),
    FOREIGN KEY (user_id) REFERENCES sys_user(id) ON DELETE CASCADE
);
CREATE INDEX idx_agent_key_mailbox ON agent_api_key(user_id, mailbox_type, mailbox_id, status);
CREATE INDEX idx_agent_key_mailbox_id ON agent_api_key(mailbox_type, mailbox_id, status);
CREATE INDEX idx_agent_key_status ON agent_api_key(status);

-- 可选的 Key → 内置 Bot 绑定。仅用于归因展示，不改变权限；没有行即外部使用。
CREATE TABLE agent_key_bot_binding (
    key_id BIGINT PRIMARY KEY,
    bot_id VARCHAR(64) NOT NULL,
    bound_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    FOREIGN KEY (key_id) REFERENCES agent_api_key(id) ON DELETE CASCADE
);

CREATE TABLE agent_access_audit (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    key_id BIGINT,
    user_id BIGINT,
    mailbox_type VARCHAR(20),
    mailbox_id BIGINT,
    principal VARCHAR(120),
    action VARCHAR(48) NOT NULL,
    resource VARCHAR(255),
    decision VARCHAR(10) NOT NULL,
    reason VARCHAR(255),
    client_ip VARCHAR(64),
    user_agent VARCHAR(255),
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP
);
CREATE INDEX idx_agent_audit_key ON agent_access_audit(key_id, created_at);
CREATE INDEX idx_agent_audit_mailbox ON agent_access_audit(mailbox_type, mailbox_id, created_at);
CREATE INDEX idx_agent_audit_decision ON agent_access_audit(decision, created_at);


-- Agent 发信审批：一张请求对应一封具体邮件，附件与正文在批准前固定下来。
CREATE TABLE IF NOT EXISTS agent_send_request (
    request_id VARCHAR(64) PRIMARY KEY,
    user_id BIGINT NOT NULL,
    mailbox_id BIGINT NOT NULL,
    mailbox_kind VARCHAR(16) NOT NULL DEFAULT 'CONNECTED',
    mailbox_email VARCHAR(190) NOT NULL,
    key_id VARCHAR(64) NOT NULL,
    send_policy VARCHAR(24) NOT NULL,
    client_request_id VARCHAR(128),
    payload_hash VARCHAR(64) NOT NULL,
    recipients_json TEXT NOT NULL,
    subject VARCHAR(255) NOT NULL,
    content_text TEXT,
    content_html TEXT,
    attachment_count INT NOT NULL DEFAULT 0,
    status VARCHAR(20) NOT NULL DEFAULT 'PENDING',
    reject_reason VARCHAR(500),
    cancel_reason VARCHAR(500),
    error_message VARCHAR(500),
    result_json TEXT,
    attempts INT NOT NULL DEFAULT 0,
    version BIGINT NOT NULL DEFAULT 0,
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    approved_at TIMESTAMP NULL,
    rejected_at TIMESTAMP NULL,
    cancelled_at TIMESTAMP NULL,
    submitting_at TIMESTAMP NULL,
    submitted_at TIMESTAMP NULL,
    completed_at TIMESTAMP NULL
);
CREATE UNIQUE INDEX uq_agent_send_request_client ON agent_send_request(user_id, key_id, client_request_id);
CREATE INDEX idx_agent_send_request_user_status ON agent_send_request(user_id, status, created_at);
CREATE INDEX idx_agent_send_request_mailbox ON agent_send_request(user_id, mailbox_id, status);

CREATE TABLE IF NOT EXISTS agent_send_attachment (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    request_id VARCHAR(64) NOT NULL,
    pending_attachment_id BIGINT,
    original_name VARCHAR(255) NOT NULL,
    mime_type VARCHAR(128),
    file_size BIGINT NOT NULL DEFAULT 0,
    sha256 VARCHAR(64),
    storage_path VARCHAR(500) NOT NULL,
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    FOREIGN KEY (request_id) REFERENCES agent_send_request(request_id) ON DELETE CASCADE
);
CREATE INDEX idx_agent_send_attachment_request ON agent_send_attachment(request_id);

-- 内置 Bot 的会话与消息记录。kind=run 本轮只保留字段，不产生数据。
CREATE TABLE IF NOT EXISTS bot_session (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    user_id BIGINT NOT NULL,
    bot_id VARCHAR(64) NOT NULL,
    title VARCHAR(200),
    kind VARCHAR(16) NOT NULL DEFAULT 'chat',
    created_at TIMESTAMP(6) NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMP(6) NOT NULL DEFAULT CURRENT_TIMESTAMP,
    last_message_at TIMESTAMP(6) NULL,
    FOREIGN KEY (user_id) REFERENCES sys_user(id) ON DELETE CASCADE
);
CREATE INDEX idx_bot_session_user_bot ON bot_session(user_id, bot_id, last_message_at);

CREATE TABLE IF NOT EXISTS bot_message (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    session_id BIGINT NOT NULL,
    role VARCHAR(16) NOT NULL,
    content TEXT,
    tool_calls TEXT,
    created_at TIMESTAMP(6) NOT NULL DEFAULT CURRENT_TIMESTAMP,
    FOREIGN KEY (session_id) REFERENCES bot_session(id) ON DELETE CASCADE
);
CREATE INDEX idx_bot_message_session ON bot_message(session_id, created_at);

-- 触发引擎：收信/定时事件 → 内置 Bot 自动运行或本地外部 Agent Webhook。
CREATE TABLE IF NOT EXISTS agent_trigger (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    user_id BIGINT NOT NULL,
    name VARCHAR(80) NOT NULL,
    trigger_type VARCHAR(24) NOT NULL,
    target_type VARCHAR(16) NOT NULL,
    bot_id VARCHAR(64),
    webhook_url VARCHAR(512),
    webhook_secret VARCHAR(128),
    cron_expression VARCHAR(64),
    mailbox_id BIGINT,
    enabled BOOLEAN NOT NULL DEFAULT TRUE,
    last_fired_at TIMESTAMP NULL,
    last_status VARCHAR(24),
    last_detail VARCHAR(512),
    last_session_id BIGINT,
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    FOREIGN KEY (user_id) REFERENCES sys_user(id) ON DELETE CASCADE
);
CREATE INDEX idx_agent_trigger_user ON agent_trigger(user_id, enabled);
CREATE INDEX idx_agent_trigger_schedule ON agent_trigger(trigger_type, enabled);
