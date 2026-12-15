-- Apply after the core schema on new and existing MySQL installations.
-- Safe to re-run; new databases already get this table from 01_schema.sql.
-- Keep this file dialect-neutral: the SQLite client migration (v2) and the H2
-- dev profile execute the same script. Select the target database in the MySQL
-- command instead of switching inside the script, e.g.
-- `mysql -u root -p smartmail < 11_notification_state.sql`.
CREATE TABLE IF NOT EXISTS notification_state (
    user_id BIGINT NOT NULL,
    kind VARCHAR(24) NOT NULL,
    source_id BIGINT NOT NULL,
    group_key VARCHAR(48) NOT NULL,
    progress SMALLINT NOT NULL,
    PRIMARY KEY (user_id, kind, source_id, group_key),
    FOREIGN KEY (user_id) REFERENCES sys_user(id) ON DELETE CASCADE
);
