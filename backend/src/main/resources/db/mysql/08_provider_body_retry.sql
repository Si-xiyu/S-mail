-- Apply once to databases that already ran 03/04 before provider body retry
-- was introduced. Safe to re-run. New databases use 01_schema.sql alone.
USE smartmail;

SET @ddl = (SELECT IF(COUNT(*) = 0,
    'ALTER TABLE mail_provider_message ADD COLUMN needs_body TINYINT(1) NOT NULL DEFAULT 0',
    'SELECT 1') FROM information_schema.COLUMNS
    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'mail_provider_message' AND COLUMN_NAME = 'needs_body');
PREPARE stmt FROM @ddl; EXECUTE stmt; DEALLOCATE PREPARE stmt;

-- Existing placeholders created before the retry flag existed should be retried once.
UPDATE mail_provider_message m
JOIN mail_message mm ON mm.id = m.mail_id
SET m.needs_body = 1
WHERE mm.subject = '(正文过大或邮件格式无法读取)';
