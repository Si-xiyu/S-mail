package com.smartmail.common.storage;

import org.apache.ibatis.mapping.DatabaseIdProvider;
import org.apache.ibatis.mapping.VendorDatabaseIdProvider;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.util.Properties;

/**
 * 让同一份 Mapper 在 MySQL 兼容方言与 SQLite 方言下选择不同 SQL。
 *
 * <p>数据库差异只写在 {@code resources/mapper/*.xml} 的 {@code databaseId} 分支里，
 * 业务代码保持共享。H2 开发档以 {@code MODE=MySQL} 运行，因此与 MySQL 共用同一分支。</p>
 */
@Configuration
public class StorageDatabaseConfig {

    @Bean
    public DatabaseIdProvider databaseIdProvider() {
        VendorDatabaseIdProvider provider = new VendorDatabaseIdProvider();
        Properties properties = new Properties();
        properties.setProperty("MySQL", "mysql");
        properties.setProperty("MariaDB", "mysql");
        // H2 只在开发档以 MODE=MySQL 出现，复用 MySQL 方言的 SQL 分支。
        properties.setProperty("H2", "mysql");
        properties.setProperty("SQLite", "sqlite");
        provider.setProperties(properties);
        return provider;
    }
}
