package com.smartmail.common.storage;

import org.springframework.stereotype.Component;

import javax.sql.DataSource;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.Locale;

/**
 * 存储方言差异的唯一入口。
 *
 * <p>业务代码（Service）不按存储分支；只有 SQL 映射层与 JDBC 适配层查询本类。
 * 目前需要区分的只有几个 MySQL 专有语法：{@code FOR UPDATE}、{@code ON DUPLICATE KEY}、
 * 以及大小写敏感比较用的 {@code CAST(... AS BINARY)}。</p>
 */
@Component
public class StorageDialect {

    public enum Vendor {
        MYSQL, SQLITE, H2, OTHER
    }

    private final Vendor vendor;

    public StorageDialect(DataSource dataSource) {
        this.vendor = detect(dataSource);
    }

    public Vendor vendor() {
        return vendor;
    }

    public boolean isSqlite() {
        return vendor == Vendor.SQLITE;
    }

    /**
     * MySQL/H2 用行锁串行化「读-改-写」；SQLite 单写者模型下事务本身已串行化，
     * 追加 {@code FOR UPDATE} 反而会语法错误，因此这里返回空串。
     */
    public String forUpdateClause() {
        return isSqlite() ? "" : " FOR UPDATE";
    }

    /**
     * 上游凭证（Gmail OAuth、IMAP/SMTP 密码）只允许服务端保存。
     * 客户端 SQLite 配置档一律拒绝写入，参见 docs/design/storage-architecture.md 第 5 节。
     */
    public boolean allowsUpstreamCredentialStorage() {
        return !isSqlite();
    }

    private static Vendor detect(DataSource dataSource) {
        try (Connection connection = dataSource.getConnection()) {
            String name = connection.getMetaData().getDatabaseProductName();
            if (name == null) {
                return Vendor.OTHER;
            }
            String normalized = name.toLowerCase(Locale.ROOT);
            if (normalized.contains("sqlite")) {
                return Vendor.SQLITE;
            }
            if (normalized.contains("mysql") || normalized.contains("mariadb")) {
                return Vendor.MYSQL;
            }
            if (normalized.equals("h2")) {
                return Vendor.H2;
            }
            return Vendor.OTHER;
        } catch (SQLException ex) {
            throw new IllegalStateException("无法识别数据库方言", ex);
        }
    }
}
