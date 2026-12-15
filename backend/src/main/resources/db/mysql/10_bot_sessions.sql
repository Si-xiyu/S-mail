-- C2 Bot 会话与消息表的旧库增量升级。在已执行 01_schema.sql 的库上执行；
-- 全新安装直接使用 01_schema.sql。脚本不改动既有数据，可重复执行。
USE smartmail;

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

-- 已部署的库可能由早期脚本建出秒级时间列，重复执行本脚本时用 MODIFY 收敛到微秒精度。
-- MySQL 的 MODIFY COLUMN 可重复执行；数据内容与索引保持不变。
ALTER TABLE bot_session
    MODIFY COLUMN created_at TIMESTAMP(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    MODIFY COLUMN updated_at TIMESTAMP(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6) ON UPDATE CURRENT_TIMESTAMP(6),
    MODIFY COLUMN last_message_at TIMESTAMP(6) NULL;

ALTER TABLE bot_message
    MODIFY COLUMN created_at TIMESTAMP(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6);
