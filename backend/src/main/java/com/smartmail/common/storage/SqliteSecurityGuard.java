package com.smartmail.common.storage;

import org.springframework.beans.factory.InitializingBean;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;

import java.util.Set;

/**
 * 客户端 SQLite 配置档的启动安全校验。
 *
 * <p>本地库不需要也不应该复用开发/固定默认签名密钥：令牌签名密钥必须由运行时提供，
 * 且具备足够熵。这里只校验配置，不持久化任何令牌正文；登录令牌仍由客户端自行保管。</p>
 */
@Component
@Profile("sqlite")
public class SqliteSecurityGuard implements InitializingBean {

    static final int MIN_SECRET_LENGTH = 16;

    private static final Set<String> KNOWN_DEFAULTS = Set.of(
            "smartmail-dev-secret-change-me",
            "smartmail-sqlite-secret-change-me",
            "smartmail-prod-secret-change-me");

    private final String tokenSecret;

    public SqliteSecurityGuard(@Value("${smartmail.auth.token-secret:}") String tokenSecret) {
        this.tokenSecret = tokenSecret == null ? "" : tokenSecret.trim();
    }

    @Override
    public void afterPropertiesSet() {
        if (tokenSecret.isEmpty()) {
            throw new IllegalStateException(
                    "SQLite 配置档必须通过 SMARTMAIL_TOKEN_SECRET 提供签名密钥，不能使用空值或固定默认值");
        }
        if (KNOWN_DEFAULTS.contains(tokenSecret)) {
            throw new IllegalStateException("SQLite 配置档不允许使用已知的开发/固定默认签名密钥");
        }
        if (tokenSecret.length() < MIN_SECRET_LENGTH) {
            throw new IllegalStateException(
                    "SQLite 配置档签名密钥长度至少 " + MIN_SECRET_LENGTH + " 个字符");
        }
    }
}
