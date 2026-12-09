-- 可选的 Key → 内置 Bot 绑定。独立迁移：不修改 01_schema.sql 或通知分支的 11 迁移，
-- 在通知 11 迁移之后执行本文件即可。绑定只用于归因展示，不改变 Key 权限。
USE smartmail;

CREATE TABLE IF NOT EXISTS agent_key_bot_binding (
    key_id BIGINT NOT NULL PRIMARY KEY,
    bot_id VARCHAR(64) NOT NULL,
    bound_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    INDEX idx_agent_key_bot (bot_id),
    CONSTRAINT fk_agent_key_bot_key FOREIGN KEY (key_id) REFERENCES agent_api_key(id) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;
