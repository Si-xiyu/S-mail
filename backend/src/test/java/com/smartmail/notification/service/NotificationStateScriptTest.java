package com.smartmail.notification.service;

import java.nio.charset.StandardCharsets;
import java.util.Locale;

import org.junit.jupiter.api.Test;
import org.springframework.core.io.ClassPathResource;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 11_notification_state.sql 同时由 MySQL 命令行、H2 开发态和客户端 SQLite v2 迁移执行。
 * 脚本必须保持跨方言；MySQL 目标库由执行命令选择，不能在脚本内切换数据库。
 */
class NotificationStateScriptTest {
    @Test
    void keepsNotificationStateScriptDialectNeutral() throws Exception {
        String script = new ClassPathResource("db/mysql/11_notification_state.sql")
                .getContentAsString(StandardCharsets.UTF_8);

        assertThat(script.lines()
                .map(String::trim)
                .noneMatch(line -> line.toUpperCase(Locale.ROOT).matches("USE\\s+.*")))
                .isTrue();
        assertThat(script).contains("CREATE TABLE IF NOT EXISTS notification_state");
    }
}
