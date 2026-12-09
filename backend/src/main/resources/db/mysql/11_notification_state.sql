-- Apply after the core schema on new and existing MySQL installations.
-- Safe to re-run; new databases already get this table from 01_schema.sql.
USE smartmail;

CREATE TABLE IF NOT EXISTS notification_state (
    user_id BIGINT NOT NULL,
    kind VARCHAR(24) NOT NULL,
    source_id BIGINT NOT NULL,
    group_key VARCHAR(48) NOT NULL,
    progress SMALLINT NOT NULL,
    PRIMARY KEY (user_id, kind, source_id, group_key),
    FOREIGN KEY (user_id) REFERENCES sys_user(id) ON DELETE CASCADE
);
