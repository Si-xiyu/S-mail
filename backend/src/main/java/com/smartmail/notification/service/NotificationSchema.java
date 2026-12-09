package com.smartmail.notification.service;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.stream.Collectors;

import javax.sql.DataSource;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.sql.init.dependency.DependsOnDatabaseInitialization;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;
import org.springframework.stereotype.Component;

@Component
@DependsOnDatabaseInitialization
@ConditionalOnProperty(name = "spring.sql.init.mode", havingValue = "always")
class NotificationSchema {
    NotificationSchema(DataSource dataSource) {
        String ddl;
        try {
            ddl = new ClassPathResource("db/mysql/11_notification_state.sql")
                    .getContentAsString(StandardCharsets.UTF_8);
        } catch (IOException ex) {
            throw new IllegalStateException("无法读取 notification_state 建表脚本", ex);
        }
        // 该脚本面向 MySQL 命令行，带 USE smartmail；H2 开发态使用 PUBLIC schema，
        // 执行建表前去掉切换库语句，其余幂等建表内容保持不变。
        String portableDdl = ddl.lines()
                .filter(line -> !line.trim().toUpperCase(Locale.ROOT).startsWith("USE "))
                .collect(Collectors.joining("\n"));
        new ResourceDatabasePopulator(
                new ByteArrayResource(portableDdl.getBytes(StandardCharsets.UTF_8)))
                .execute(dataSource);
    }
}
