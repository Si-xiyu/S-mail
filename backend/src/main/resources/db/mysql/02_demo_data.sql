-- SmartMail MySQL 8 演示数据脚本（所有演示账号统一密码: Password123!）
-- BCrypt 哈希对应明文: Password123!
USE smartmail;

INSERT IGNORE INTO sys_user (id, email, username, password_hash, status) VALUES
(1, 'demo@smartmail.local', '李明轩', '$2a$10$8SvkE15M8jdmBdix8dd79ujhORqICrHsNIPIV/mHEpY64i13Purgy', 'ACTIVE'),
(2, 'teacher@smartmail.local', '张教授', '$2a$10$8SvkE15M8jdmBdix8dd79ujhORqICrHsNIPIV/mHEpY64i13Purgy', 'ACTIVE'),
(3, 'alice@smartmail.local', 'Alice', '$2a$10$8SvkE15M8jdmBdix8dd79ujhORqICrHsNIPIV/mHEpY64i13Purgy', 'ACTIVE');

INSERT IGNORE INTO user_setting (user_id, ai_enabled, agent_auto_write_enabled) VALUES
(1, 1, 0),
(2, 1, 0),
(3, 1, 0);

INSERT IGNORE INTO mail_category (id, user_id, name, color, sort_order) VALUES
(1, 1, 'Other', '#64748b', 0),
(2, 1, 'Junk Mail', '#ef4444', 1),
(3, 1, '课程', '#4f46e5', 2),
(4, 1, '项目', '#0ea5e9', 3),
(5, 1, '会议', '#10b981', 4);
