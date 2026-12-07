-- One-time upgrade from the earlier SMail Server schema. Run after 01_native_mail.sql
-- on an existing database; skip on a fresh install.
ALTER TABLE native_submission ADD COLUMN lease_token VARCHAR(36);
ALTER TABLE native_submission_recipient ADD COLUMN attempts INT NOT NULL DEFAULT 0;

ALTER TABLE native_message
    MODIFY COLUMN to_json LONGTEXT,
    MODIFY COLUMN cc_json LONGTEXT;

ALTER TABLE native_submission
    MODIFY COLUMN recipients_json LONGTEXT;

ALTER TABLE native_attachment ADD KEY ix_native_attachment_mailbox (mailbox_id);
