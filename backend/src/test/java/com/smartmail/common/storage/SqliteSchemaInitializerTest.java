package com.smartmail.common.storage;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.core.io.ClassPathResource;
import org.springframework.core.io.DefaultResourceLoader;
import org.springframework.core.io.Resource;
import org.springframework.core.io.ResourceLoader;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

import java.nio.charset.StandardCharsets;
import java.nio.file.Path;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * 验证 SQLite 版本迁移在「通知迁移资源已存在」和「独立分支暂时缺失」两种状态下的行为。
 * 缺失时必须停在上一版本，避免资源合入后该版本被永久跳过。
 */
class SqliteSchemaInitializerTest {

    private static final String NOTIFICATION_RESOURCE = "classpath:db/mysql/11_notification_state.sql";

    // 与通知分支的跨方言脚本保持一致；测试用内存资源替代尚未合入的文件。
    private static final String NOTIFICATION_DDL = """
            CREATE TABLE IF NOT EXISTS notification_state (
                user_id BIGINT NOT NULL,
                kind VARCHAR(24) NOT NULL,
                source_id BIGINT NOT NULL,
                group_key VARCHAR(48) NOT NULL,
                progress SMALLINT NOT NULL,
                PRIMARY KEY (user_id, kind, source_id, group_key),
                FOREIGN KEY (user_id) REFERENCES sys_user(id) ON DELETE CASCADE
            );
            """;

    @TempDir
    Path temp;

    @Test
    void appliesPendingMigrationAndIsIdempotentWhenResourceExists() throws Exception {
        DriverManagerDataSource dataSource = dataSource("present.db");
        new SqliteSchemaInitializer(dataSource, loader(true)).afterPropertiesSet();
        JdbcTemplate jdbc = new JdbcTemplate(dataSource);

        assertThat(jdbc.queryForObject("PRAGMA user_version", Integer.class)).isEqualTo(2);
        assertThat(tableExists(jdbc, "sys_user")).isEqualTo(1);
        assertThat(tableExists(jdbc, "notification_state")).isEqualTo(1);

        // 已到 v2 后重跑不应重复执行或报错。
        new SqliteSchemaInitializer(dataSource, loader(true)).afterPropertiesSet();
        assertThat(jdbc.queryForObject("PRAGMA user_version", Integer.class)).isEqualTo(2);
    }

    @Test
    void staysOnPreviousVersionWhenMigrationResourceIsMissing() throws Exception {
        DriverManagerDataSource dataSource = dataSource("missing.db");
        new SqliteSchemaInitializer(dataSource, loader(false)).afterPropertiesSet();
        JdbcTemplate jdbc = new JdbcTemplate(dataSource);

        assertThat(jdbc.queryForObject("PRAGMA user_version", Integer.class)).isEqualTo(1);
        assertThat(tableExists(jdbc, "sys_user")).isEqualTo(1);
        assertThat(tableExists(jdbc, "notification_state")).isZero();
    }

    @Test
    void rollsBackWholeMigrationWhenAnyStatementFails() throws Exception {
        DriverManagerDataSource dataSource = dataSource("rollback.db");
        String broken = """
                CREATE TABLE IF NOT EXISTS notification_state (
                    user_id BIGINT NOT NULL,
                    kind VARCHAR(24) NOT NULL,
                    PRIMARY KEY (user_id, kind)
                );
                CREATE TABLE partial_probe (id INTEGER);
                THIS IS NOT VALID SQL;
                """;
        assertThatThrownBy(() -> new SqliteSchemaInitializer(dataSource, loader(broken)).afterPropertiesSet())
                .isInstanceOf(RuntimeException.class);
        JdbcTemplate jdbc = new JdbcTemplate(dataSource);

        // v1 已提交保留；失败版本整版回滚，user_version 不前进。
        assertThat(jdbc.queryForObject("PRAGMA user_version", Integer.class)).isEqualTo(1);
        assertThat(tableExists(jdbc, "sys_user")).isEqualTo(1);
        assertThat(tableExists(jdbc, "notification_state")).isZero();
        assertThat(tableExists(jdbc, "partial_probe")).isZero();
    }

    private DriverManagerDataSource dataSource(String file) {
        DriverManagerDataSource dataSource = new DriverManagerDataSource();
        dataSource.setDriverClassName("org.sqlite.JDBC");
        dataSource.setUrl("jdbc:sqlite:" + temp.resolve(file).toString().replace('\\', '/')
                + "?journal_mode=WAL&foreign_keys=on");
        return dataSource;
    }

    private static int tableExists(JdbcTemplate jdbc, String table) {
        Integer count = jdbc.queryForObject(
                "SELECT COUNT(*) FROM sqlite_master WHERE type='table' AND name=?", Integer.class, table);
        return count == null ? 0 : count;
    }

    private static ResourceLoader loader(boolean notificationPresent) {
        return loader(notificationPresent ? NOTIFICATION_DDL : null);
    }

    private static ResourceLoader loader(String notificationSql) {
        return new DefaultResourceLoader() {
            @Override
            public Resource getResource(String location) {
                if (NOTIFICATION_RESOURCE.equals(location)) {
                    return notificationSql == null
                            ? new ClassPathResource("db/mysql/__missing_notification_for_test__.sql")
                            : new ByteArrayResource(notificationSql.getBytes(StandardCharsets.UTF_8));
                }
                return super.getResource(location);
            }
        };
    }
}
