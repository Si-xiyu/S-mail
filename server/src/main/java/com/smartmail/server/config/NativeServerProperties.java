package com.smartmail.server.config;

import jakarta.validation.constraints.NotBlank;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

@ConfigurationProperties(prefix = "smartmail.server")
@Validated
public class NativeServerProperties {
    /**
     * Shared secret expected in X-SMail-Server-Token for every internal API call.
     */
    @NotBlank
    private String token = "smartmail-server-dev-token";

    /**
     * Domain used for every native mailbox address.
     */
    @NotBlank
    private String domain = "smail.local";

    /**
     * Absolute or working-directory-relative root for raw mail and attachments.
     */
    @NotBlank
    private String storagePath = "./storage/native";

    /**
     * Maximum accepted message size in bytes, including DATA and submitted attachments.
     */
    private long maxMessageBytes = 25L * 1024 * 1024;

    /**
     * Maximum number of attachments accepted from one message.
     */
    private int maxAttachments = 50;

    /**
     * Opt-in sweep of storage directories that do not correspond to an active/deleting mailbox.
     * Disabled by default so a wrong database cannot erase retained mail at startup.
     */
    private boolean cleanupOrphans = false;

    private final Smtp smtp = new Smtp();
    private final Delivery delivery = new Delivery();

    public String getToken() { return token; }
    public void setToken(String token) { this.token = token; }
    public String getDomain() { return domain; }
    public void setDomain(String domain) { this.domain = domain; }
    public String getStoragePath() { return storagePath; }
    public void setStoragePath(String storagePath) { this.storagePath = storagePath; }
    public long getMaxMessageBytes() { return maxMessageBytes; }
    public void setMaxMessageBytes(long maxMessageBytes) { this.maxMessageBytes = maxMessageBytes; }
    public int getMaxAttachments() { return maxAttachments; }
    public void setMaxAttachments(int maxAttachments) { this.maxAttachments = maxAttachments; }
    public boolean isCleanupOrphans() { return cleanupOrphans; }
    public void setCleanupOrphans(boolean cleanupOrphans) { this.cleanupOrphans = cleanupOrphans; }
    public Smtp getSmtp() { return smtp; }
    public Delivery getDelivery() { return delivery; }

    public static class Smtp {
        private boolean enabled = true;
        private String host = "0.0.0.0";
        private int port = 2525;
        private String hostname = "mx.smail.local";
        private int maxConnections = 50;
        private int timeoutMs = 300_000;
        private int maxRecipients = 100;
        private int maxCommandLineBytes = 4096;
        private final Tls tls = new Tls();

        public boolean isEnabled() { return enabled; }
        public void setEnabled(boolean enabled) { this.enabled = enabled; }
        public String getHost() { return host; }
        public void setHost(String host) { this.host = host; }
        public int getPort() { return port; }
        public void setPort(int port) { this.port = port; }
        public String getHostname() { return hostname; }
        public void setHostname(String hostname) { this.hostname = hostname; }
        public int getMaxConnections() { return maxConnections; }
        public void setMaxConnections(int maxConnections) { this.maxConnections = maxConnections; }
        public int getTimeoutMs() { return timeoutMs; }
        public void setTimeoutMs(int timeoutMs) { this.timeoutMs = timeoutMs; }
        public int getMaxRecipients() { return maxRecipients; }
        public void setMaxRecipients(int maxRecipients) { this.maxRecipients = maxRecipients; }
        public int getMaxCommandLineBytes() { return maxCommandLineBytes; }
        public void setMaxCommandLineBytes(int maxCommandLineBytes) { this.maxCommandLineBytes = maxCommandLineBytes; }
        public Tls getTls() { return tls; }
    }

    public static class Tls {
        private boolean enabled = false;
        private String keystore = "";
        private String keystorePassword = "";
        private String keystoreType = "PKCS12";

        public boolean isEnabled() { return enabled; }
        public void setEnabled(boolean enabled) { this.enabled = enabled; }
        public String getKeystore() { return keystore; }
        public void setKeystore(String keystore) { this.keystore = keystore; }
        public String getKeystorePassword() { return keystorePassword; }
        public void setKeystorePassword(String keystorePassword) { this.keystorePassword = keystorePassword; }
        public String getKeystoreType() { return keystoreType; }
        public void setKeystoreType(String keystoreType) { this.keystoreType = keystoreType; }
    }

    public static class Delivery {
        /**
         * direct: resolve MX and connect to port 25; relay: authenticated/plain upstream SMTP;
         * disabled: accept submissions but leave them queued (useful for API-only environments).
         */
        private String mode = "direct";
        private long pollMs = 3000;
        private int maxAttempts = 5;
        private long leaseMs = 1_800_000;
        private long retryDelayMs = 15_000;
        private String relayHost = "";
        private int relayPort = 587;
        private String relayUsername = "";
        private String relayPassword = "";
        private boolean relayStarttls = true;
        private boolean relayStarttlsRequired = true;
        private boolean relaySsl = false;
        private int connectionTimeoutMs = 10_000;
        private int timeoutMs = 30_000;

        public String getMode() { return mode; }
        public void setMode(String mode) { this.mode = mode; }
        public long getPollMs() { return pollMs; }
        public void setPollMs(long pollMs) { this.pollMs = pollMs; }
        public int getMaxAttempts() { return maxAttempts; }
        public void setMaxAttempts(int maxAttempts) { this.maxAttempts = maxAttempts; }
        public long getLeaseMs() { return leaseMs; }
        public void setLeaseMs(long leaseMs) { this.leaseMs = leaseMs; }
        public long getRetryDelayMs() { return retryDelayMs; }
        public void setRetryDelayMs(long retryDelayMs) { this.retryDelayMs = retryDelayMs; }
        public String getRelayHost() { return relayHost; }
        public void setRelayHost(String relayHost) { this.relayHost = relayHost; }
        public int getRelayPort() { return relayPort; }
        public void setRelayPort(int relayPort) { this.relayPort = relayPort; }
        public String getRelayUsername() { return relayUsername; }
        public void setRelayUsername(String relayUsername) { this.relayUsername = relayUsername; }
        public String getRelayPassword() { return relayPassword; }
        public void setRelayPassword(String relayPassword) { this.relayPassword = relayPassword; }
        public boolean isRelayStarttls() { return relayStarttls; }
        public void setRelayStarttls(boolean relayStarttls) { this.relayStarttls = relayStarttls; }
        public boolean isRelayStarttlsRequired() { return relayStarttlsRequired; }
        public void setRelayStarttlsRequired(boolean relayStarttlsRequired) { this.relayStarttlsRequired = relayStarttlsRequired; }
        public boolean isRelaySsl() { return relaySsl; }
        public void setRelaySsl(boolean relaySsl) { this.relaySsl = relaySsl; }
        public int getConnectionTimeoutMs() { return connectionTimeoutMs; }
        public void setConnectionTimeoutMs(int connectionTimeoutMs) { this.connectionTimeoutMs = connectionTimeoutMs; }
        public int getTimeoutMs() { return timeoutMs; }
        public void setTimeoutMs(int timeoutMs) { this.timeoutMs = timeoutMs; }
    }
}
