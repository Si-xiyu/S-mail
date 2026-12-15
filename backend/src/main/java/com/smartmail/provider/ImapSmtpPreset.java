package com.smartmail.provider;

import com.smartmail.common.exception.BusinessException;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.util.Locale;

/**
 * Resolves a provider request into concrete IMAP/SMTP endpoints. QQ and the
 * project domain keep their previous defaults so existing account rows and
 * payloads stay valid; a custom server can now override host, port and TLS.
 */
@Component
class ImapSmtpPreset {
    static final String QQ = "QQ";
    static final String PROJECT = "PROJECT";
    static final String CUSTOM = "CUSTOM";

    private final String projectDomain;
    private final String projectImapHost;
    private final int projectImapPort;
    private final String projectImapSecurity;
    private final String projectSmtpHost;
    private final int projectSmtpPort;
    private final String projectSmtpSecurity;

    ImapSmtpPreset(@Value("${smartmail.project-mail.domain:}") String projectDomain,
                   @Value("${smartmail.project-mail.imap-host:}") String projectImapHost,
                   @Value("${smartmail.project-mail.imap-port:993}") int projectImapPort,
                   @Value("${smartmail.project-mail.imap-security:SSL}") String projectImapSecurity,
                   @Value("${smartmail.project-mail.smtp-host:}") String projectSmtpHost,
                   @Value("${smartmail.project-mail.smtp-port:465}") int projectSmtpPort,
                   @Value("${smartmail.project-mail.smtp-security:SSL}") String projectSmtpSecurity) {
        this.projectDomain = normalizeDomain(projectDomain);
        this.projectImapHost = trim(projectImapHost);
        this.projectImapPort = projectImapPort;
        this.projectImapSecurity = normalizeSecurity(projectImapSecurity, "SSL");
        this.projectSmtpHost = trim(projectSmtpHost);
        this.projectSmtpPort = projectSmtpPort;
        this.projectSmtpSecurity = normalizeSecurity(projectSmtpSecurity, "SSL");
    }

    ImapSmtpSettings resolve(AccountCredentials request) {
        String email = normalizeEmail(request.email());
        String provider = request.provider().trim().toUpperCase(Locale.ROOT);
        if ("GMAIL".equals(provider)) {
            throw new BusinessException(400, "Gmail 请使用 OAuth 授权入口，不支持账号密码连接");
        }
        requireKnownSecurity(request.imapSecurity(), "imapSecurity");
        requireKnownSecurity(request.smtpSecurity(), "smtpSecurity");
        String preset = normalizePreset(request.preset(), provider, email);
        return switch (preset) {
            case QQ -> qq(email, request);
            case PROJECT -> project(email, request);
            case CUSTOM -> custom(email, request);
            default -> throw new BusinessException(400, "不支持的邮箱连接方式");
        };
    }

    /**
     * Settings for rows created before per-account connection configuration
     * existed. QQ and project mail keep working without a data migration.
     */
    ImapSmtpSettings legacy(String provider, String email) {
        String type = provider == null ? "" : provider.trim().toUpperCase(Locale.ROOT);
        return switch (type) {
            case QQ -> qqSettings(normalizeEmail(email), null, null, null, null, null, null);
            case PROJECT -> projectSettings(normalizeEmail(email), false);
            default -> throw new BusinessException(400, "邮箱连接配置缺失，请重新绑定邮箱");
        };
    }

    private ImapSmtpSettings qq(String email, AccountCredentials request) {
        if (!email.endsWith("@qq.com") && !email.endsWith("@foxmail.com")) {
            throw new BusinessException(400, "QQ 预设仅支持 @qq.com 或 @foxmail.com 邮箱地址");
        }
        return qqSettings(email, request.imapHost(), request.imapPort(), request.imapSecurity(),
                request.smtpHost(), request.smtpPort(), request.smtpSecurity());
    }

    private ImapSmtpSettings qqSettings(String email, String imapHost, Integer imapPort, String imapSecurity,
                                        String smtpHost, Integer smtpPort, String smtpSecurity) {
        return new ImapSmtpSettings(
                QQ,
                firstNonBlank(imapHost, "imap.qq.com"),
                port(imapPort, 993),
                normalizeSecurity(imapSecurity, "SSL"),
                firstNonBlank(smtpHost, "smtp.qq.com"),
                port(smtpPort, 465),
                normalizeSecurity(smtpSecurity, "SSL"));
    }

    private ImapSmtpSettings project(String email, AccountCredentials request) {
        return projectSettings(email, true);
    }

    private ImapSmtpSettings projectSettings(String email, boolean requireDomain) {
        if (projectImapHost.isBlank() || projectSmtpHost.isBlank()) {
            throw new BusinessException(400, "服务端尚未配置项目邮箱服务器");
        }
        if (requireDomain) requireProjectAddress(email);
        return new ImapSmtpSettings(PROJECT, projectImapHost, projectImapPort, projectImapSecurity,
                projectSmtpHost, projectSmtpPort, projectSmtpSecurity);
    }

    private void requireProjectAddress(String email) {
        if (projectDomain.isBlank() || projectImapHost.isBlank() || projectSmtpHost.isBlank()) {
            throw new BusinessException(400, "服务端尚未配置项目邮箱服务器");
        }
        if (!email.endsWith("@" + projectDomain)) {
            throw new BusinessException(400, "项目邮箱地址必须使用 @" + projectDomain + " 域名");
        }
    }

    private ImapSmtpSettings custom(String email, AccountCredentials request) {
        if (isBlank(request.imapHost()) || isBlank(request.smtpHost())) {
            throw new BusinessException(400, "自定义邮箱必须填写 IMAP 和 SMTP 服务器地址");
        }
        int imapPort = port(request.imapPort(), 993);
        int smtpPort = port(request.smtpPort(), 465);
        return new ImapSmtpSettings(
                CUSTOM,
                request.imapHost().trim(),
                imapPort,
                normalizeSecurity(request.imapSecurity(), imapPort == 993 ? "SSL" : "STARTTLS"),
                request.smtpHost().trim(),
                smtpPort,
                normalizeSecurity(request.smtpSecurity(), smtpPort == 465 ? "SSL" : "STARTTLS"));
    }

    private static String normalizePreset(String preset, String provider, String email) {
        if (!isBlank(preset)) {
            String value = preset.trim().toUpperCase(Locale.ROOT);
            if (!QQ.equals(value) && !PROJECT.equals(value) && !CUSTOM.equals(value)) {
                throw new BusinessException(400, "不支持的连接预设: " + preset);
            }
            return value;
        }
        return switch (provider) {
            case QQ -> QQ;
            case PROJECT -> PROJECT;
            case CUSTOM -> CUSTOM;
            default -> {
                boolean qqAddress = email.endsWith("@qq.com") || email.endsWith("@foxmail.com");
                yield qqAddress ? QQ : CUSTOM;
            }
        };
    }

    private static String normalizeEmail(String email) {
        if (isBlank(email) || !email.contains("@")) {
            throw new BusinessException(400, "请输入有效的邮箱地址");
        }
        return email.trim().toLowerCase(Locale.ROOT);
    }

    private static String normalizeDomain(String domain) {
        String value = trim(domain).toLowerCase(Locale.ROOT);
        return value.startsWith("@") ? value.substring(1) : value;
    }

    private static int port(Integer value, int fallback) {
        int port = value == null ? fallback : value;
        if (port < 1 || port > 65535) throw new BusinessException(400, "端口必须在 1-65535 之间");
        return port;
    }

    private static void requireKnownSecurity(String value, String field) {
        if (isBlank(value)) return;
        String normalized = value.trim().toUpperCase(Locale.ROOT);
        if (!"SSL".equals(normalized) && !"TLS".equals(normalized) && !"SSL_TLS".equals(normalized)
                && !"STARTTLS".equals(normalized) && !"PLAIN".equals(normalized) && !"NONE".equals(normalized)) {
            throw new BusinessException(400, field + " 必须是 SSL、STARTTLS 或 NONE");
        }
    }

    private static String normalizeSecurity(String value, String fallback) {
        if (isBlank(value)) return fallback;
        return switch (value.trim().toUpperCase(Locale.ROOT)) {
            case "SSL", "TLS", "SSL_TLS" -> "SSL";
            case "STARTTLS" -> "STARTTLS";
            case "PLAIN", "NONE" -> "NONE";
            default -> fallback;
        };
    }

    private static String firstNonBlank(String value, String fallback) {
        return isBlank(value) ? fallback : value.trim();
    }

    private static boolean isBlank(String value) {
        return value == null || value.isBlank();
    }

    private static String trim(String value) {
        return value == null ? "" : value.trim();
    }
}
