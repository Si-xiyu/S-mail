-- Apply once to databases that already ran 03_mail_accounts.sql before
-- per-account IMAP/SMTP connection settings were added. Safe to re-run: each
-- column is added only when it is missing. For new databases use 01_schema.sql
-- alone; for older databases that never ran 03, use 03_mail_accounts.sql.
USE smartmail;

SET @ddl = (SELECT IF(COUNT(*) = 0,
    'ALTER TABLE mail_account ADD COLUMN preset VARCHAR(24) NULL',
    'SELECT 1') FROM information_schema.COLUMNS
    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'mail_account' AND COLUMN_NAME = 'preset');
PREPARE stmt FROM @ddl; EXECUTE stmt; DEALLOCATE PREPARE stmt;

SET @ddl = (SELECT IF(COUNT(*) = 0,
    'ALTER TABLE mail_account ADD COLUMN imap_host VARCHAR(255) NULL',
    'SELECT 1') FROM information_schema.COLUMNS
    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'mail_account' AND COLUMN_NAME = 'imap_host');
PREPARE stmt FROM @ddl; EXECUTE stmt; DEALLOCATE PREPARE stmt;

SET @ddl = (SELECT IF(COUNT(*) = 0,
    'ALTER TABLE mail_account ADD COLUMN imap_port INT NULL',
    'SELECT 1') FROM information_schema.COLUMNS
    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'mail_account' AND COLUMN_NAME = 'imap_port');
PREPARE stmt FROM @ddl; EXECUTE stmt; DEALLOCATE PREPARE stmt;

SET @ddl = (SELECT IF(COUNT(*) = 0,
    'ALTER TABLE mail_account ADD COLUMN imap_security VARCHAR(16) NULL',
    'SELECT 1') FROM information_schema.COLUMNS
    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'mail_account' AND COLUMN_NAME = 'imap_security');
PREPARE stmt FROM @ddl; EXECUTE stmt; DEALLOCATE PREPARE stmt;

SET @ddl = (SELECT IF(COUNT(*) = 0,
    'ALTER TABLE mail_account ADD COLUMN smtp_host VARCHAR(255) NULL',
    'SELECT 1') FROM information_schema.COLUMNS
    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'mail_account' AND COLUMN_NAME = 'smtp_host');
PREPARE stmt FROM @ddl; EXECUTE stmt; DEALLOCATE PREPARE stmt;

SET @ddl = (SELECT IF(COUNT(*) = 0,
    'ALTER TABLE mail_account ADD COLUMN smtp_port INT NULL',
    'SELECT 1') FROM information_schema.COLUMNS
    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'mail_account' AND COLUMN_NAME = 'smtp_port');
PREPARE stmt FROM @ddl; EXECUTE stmt; DEALLOCATE PREPARE stmt;

SET @ddl = (SELECT IF(COUNT(*) = 0,
    'ALTER TABLE mail_account ADD COLUMN smtp_security VARCHAR(16) NULL',
    'SELECT 1') FROM information_schema.COLUMNS
    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'mail_account' AND COLUMN_NAME = 'smtp_security');
PREPARE stmt FROM @ddl; EXECUTE stmt; DEALLOCATE PREPARE stmt;
