-- Apply after the core schema on new and existing installations.
-- Safe to re-run; new databases already get this table from 01_schema.sql.
-- Keep this file dialect-neutral: the SQLite client migration (v3) and the H2
-- dev profile can execute the same script. Select the target database in the
-- MySQL command instead of switching inside the script, e.g.
-- `mysql -u root -p smartmail < 12_agent_key_bot_binding.sql`.
CREATE TABLE IF NOT EXISTS agent_key_bot_binding (
    key_id BIGINT NOT NULL PRIMARY KEY,
    bot_id VARCHAR(64) NOT NULL,
    bound_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    FOREIGN KEY (key_id) REFERENCES agent_api_key(id) ON DELETE CASCADE
);
