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
 * {@code IF NOT EXISTS}，因此半途失败后可以安全重跑。跨工作包迁移资源暂缺时只告警并
 * 停在当前版本，不阻塞独立分支启动。设计约定「缓存可重建」，但草稿与 Bot 会话是本地
 * 唯一数据，所以这里不自动删库，失败时向上抛出由启动日志暴露。</p>
 */
@Component
@Profile("sqlite")
public class SqliteSchemaInitializer implements InitializingBean {

    private static final Logger log = LoggerFactory.getLogger(SqliteSchemaInitializer.class);

    private record Migration(int version, String location) {
    }

    private static final Migration[] MIGRATIONS = {
            new Migration(1, "classpath:db/sqlite/01_schema.sql"),
            // 通知状态表由通知分支提供，脚本为跨方言 DDL（MySQL 与 SQLite 共用）。
            // 独立存储分支上该资源可能尚未合入，缺失时停在上一版本，集成后自动补跑。
            new Migration(2, "classpath:db/mysql/11_notification_state.sql"),
            // 可选的 Key → 内置 Bot 绑定；与 MySQL 路径共用同一个迁移文件。
            new Migration(3, "classpath:db/mysql/12_agent_key_bot_binding.sql"),
            // 触发引擎：收信/定时 → 内置 Bot 或本地外部 Agent Webhook。
            new Migration(4, "classpath:db/sqlite/04_agent_trigger.sql")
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
                if (!script.exists()) {
                    // 独立分支可能暂时没有其它工作包的迁移资源；不要越过它继续升版本，
                    // 否则资源合入后该版本会被永久跳过。集成树中资源存在时正常执行。
                    log.warn("SQLite migration {} resource {} is missing; staying at version {}",
                            migration.version(), migration.location(), current);
                    break;
                }
                // SQLite 的 DDL 可事务化：脚本与 user_version 一起提交，失败整版回滚，
                // 不会留下半套表结构；IF NOT EXISTS 仍允许安全重跑。
                boolean autoCommit = connection.getAutoCommit();
                connection.setAutoCommit(false);
                try {
                    ScriptUtils.executeSqlScript(connection, new EncodedResource(script, StandardCharsets.UTF_8));
                    setUserVersion(connection, migration.version());
                    connection.commit();
                } catch (Exception ex) {
                    connection.rollback();
                    throw ex;
                } finally {
                    connection.setAutoCommit(autoCommit);
                }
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
