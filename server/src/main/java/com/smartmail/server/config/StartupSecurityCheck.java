package com.smartmail.server.config;

import jakarta.annotation.PostConstruct;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.util.Locale;
import java.util.Set;

/**
 * Fails fast when the internal API is exposed beyond loopback with the repository's default
 * development token. Production deployments must set both a bind address and a real token.
 */
@Component
public class StartupSecurityCheck {
    private static final Set<String> LOOPBACK = Set.of("127.0.0.1", "localhost", "::1", "0:0:0:0:0:0:0:1");

    private final NativeServerProperties properties;
    private final String bindAddress;

    public StartupSecurityCheck(NativeServerProperties properties,
                                @Value("${server.address:127.0.0.1}") String bindAddress) {
        this.properties = properties;
        this.bindAddress = bindAddress;
    }

    @PostConstruct
    void validate() {
        String bind = bindAddress == null ? "127.0.0.1" : bindAddress.trim().toLowerCase(Locale.ROOT);
        if (!LOOPBACK.contains(bind) && "smartmail-server-dev-token".equals(properties.getToken())) {
            throw new IllegalStateException("refusing to expose the native mail API with the default "
                    + "SMARTMAIL_NATIVE_SERVER_TOKEN; set SMARTMAIL_SERVER_BIND=127.0.0.1 or a production token");
        }
    }
}
