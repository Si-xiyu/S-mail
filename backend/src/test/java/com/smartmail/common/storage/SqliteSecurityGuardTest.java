package com.smartmail.common.storage;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class SqliteSecurityGuardTest {

    @Test
    void rejectsMissingShortOrKnownDefaultSecret() {
        assertThatThrownBy(() -> new SqliteSecurityGuard(null).afterPropertiesSet())
                .isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> new SqliteSecurityGuard("  ").afterPropertiesSet())
                .isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> new SqliteSecurityGuard("short").afterPropertiesSet())
                .isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> new SqliteSecurityGuard("smartmail-dev-secret-change-me").afterPropertiesSet())
                .isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> new SqliteSecurityGuard("smartmail-prod-secret-change-me").afterPropertiesSet())
                .isInstanceOf(IllegalStateException.class);
    }

    @Test
    void acceptsRuntimeProvidedSecret() {
        assertThatCode(() -> new SqliteSecurityGuard("local-client-random-signing-key-42").afterPropertiesSet())
                .doesNotThrowAnyException();
    }
}
