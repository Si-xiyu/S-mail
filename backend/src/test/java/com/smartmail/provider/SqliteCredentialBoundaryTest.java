package com.smartmail.provider;

import com.smartmail.common.exception.BusinessException;
import com.smartmail.common.storage.StorageDialect;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * 客户端 SQLite 配置档的上游凭证边界：Gmail OAuth / IMAP / SMTP 密钥不得写入本地库。
 * 服务端委托与系统钥匙串目前没有契约，这里验证的是可独立验证的安全子集。
 */
@SpringBootTest
@ActiveProfiles("sqlite")
class SqliteCredentialBoundaryTest {

    private static final Path DATABASE;

    static {
        try {
            Path root = Files.createTempDirectory("smartmail-sqlite-credential");
            DATABASE = root.resolve("smartmail.db");
        } catch (Exception ex) {
            throw new IllegalStateException(ex);
        }
    }

    @DynamicPropertySource
    static void sqliteProperties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", () -> "jdbc:sqlite:" + DATABASE.toString().replace('\\', '/')
                + "?journal_mode=WAL&busy_timeout=5000&foreign_keys=on&synchronous=NORMAL");
        registry.add("smartmail.storage.attachment-path", () -> DATABASE.getParent().resolve("attachments").toString());
        registry.add("smartmail.provider-sync-delay-ms", () -> "3600000");
        registry.add("smartmail.ai.enabled", () -> "false");
        registry.add("smartmail.demo-seed.enabled", () -> "false");
    }

    @Autowired AccountRepository accounts;
    @Autowired JdbcTemplate jdbc;
    @Autowired StorageDialect dialect;

    @Test
    void refusesUpstreamSecretAndKeepsCredentialNullOnUpsert() {
        assertThat(dialect.isSqlite()).isTrue();
        assertThat(dialect.allowsUpstreamCredentialStorage()).isFalse();

        String email = "boundary-" + UUID.randomUUID() + "@example.test";
        jdbc.update("INSERT INTO sys_user(email, username, password_hash) VALUES(?, 'Boundary User', 'hash')", email);
        long userId = jdbc.queryForObject("SELECT id FROM sys_user WHERE email=?", Long.class, email);

        assertThatThrownBy(() -> accounts.bind(userId, "QQ", email, "qq-app-password", null))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("SQLite");
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM mail_account WHERE email=?", Integer.class, email))
                .isZero();

        long accountId = accounts.bind(userId, "QQ", email, null, null);
        assertThat(jdbc.queryForObject("SELECT credential FROM mail_account WHERE id=?", String.class, accountId))
                .isNull();

        // 第二次 bind 走 SQLite ON CONFLICT 分支：仍只有一行，revision 自增，credential 保持 NULL。
        assertThat(accounts.bind(userId, "QQ", email, null, null)).isEqualTo(accountId);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM mail_account WHERE email=?", Integer.class, email))
                .isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT revision FROM mail_account WHERE id=?", Long.class, accountId))
                .isEqualTo(1L);
        assertThat(jdbc.queryForObject("SELECT credential FROM mail_account WHERE id=?", String.class,
                accountId)).isNull();
    }
}
