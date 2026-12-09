package com.smartmail.common.storage;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.InitializingBean;
import org.springframework.context.annotation.Profile;
import org.springframework.core.io.Resource;
import org.springframework.core.io.ResourceLoader;
import org.springframework.core.io.support.EncodedResource;
import org.springframework.jdbc.datasource.init.ScriptUtils;
import org.springframework.stereotype.Component;

import javax.sql.DataSource;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;

/**
 * 客户端 SQLite 建表与版本迁移。
 *
 * <p>只执行一次版本号大于 {@code PRAGMA user_version} 的脚本；脚本本身也使用
 * {@code IF NOT EXISTS}，因此半途失败后可以安全重跑。设计约定「缓存可重建」，
 * 但草稿与 Bot 会话是本地唯一数据，所以这里不自动删库，失败时向上抛出由启动日志暴露。</p>
 */
@Component
@Profile("sqlite")
public class SqliteSchemaInitializer implements InitializingBean {

    private static final Logger log = LoggerFactory.getLogger(SqliteSchemaInitializer.class);

    private record Migration(int version, String location) {
    }

    private static final Migration[] MIGRATIONS = {
            new Migration(1, "classpath:db/sqlite/01_schema.sql")
    };

    private final DataSource dataSource;
    private final ResourceLoader resources;

    public SqliteSchemaInitializer(DataSource dataSource, ResourceLoader resources) {
        this.dataSource = dataSource;
        this.resources = resources;
    }

    @Override
    public void afterPropertiesSet() throws Exception {
        try (Connection connection = dataSource.getConnection()) {
            int current = userVersion(connection);
            int latest = MIGRATIONS[MIGRATIONS.length - 1].version();
            for (Migration migration : MIGRATIONS) {
                if (current >= migration.version()) {
                    continue;
                }
                Resource script = resources.getResource(migration.location());
                ScriptUtils.executeSqlScript(connection, new EncodedResource(script, StandardCharsets.UTF_8));
                setUserVersion(connection, migration.version());
                current = migration.version();
                log.info("SQLite schema migrated to version {} ({})", current, migration.location());
            }
            if (current > latest) {
                // 新版本客户端写过的库，旧客户端只应只读或提示升级；不阻塞本次启动。
                log.warn("SQLite schema version {} is newer than supported {}", current, latest);
            }
        }
    }

    private static int userVersion(Connection connection) throws SQLException {
        try (Statement statement = connection.createStatement();
             ResultSet result = statement.executeQuery("PRAGMA user_version")) {
            return result.next() ? result.getInt(1) : 0;
        }
    }

    private static void setUserVersion(Connection connection, int version) throws SQLException {
        try (Statement statement = connection.createStatement()) {
            statement.execute("PRAGMA user_version = " + version);
        }
    }
}
