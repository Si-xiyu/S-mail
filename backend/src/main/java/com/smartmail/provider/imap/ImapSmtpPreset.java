package com.smartmail.provider.imap;

import com.smartmail.common.exception.BusinessException;

import java.util.Locale;

public final class ImapSmtpPreset {

    private ImapSmtpPreset() {
    }

    public static ImapSmtpCredentials resolve(
            String emailAddress,
            String authCode,
            String preset,
            String imapHost,
            Integer imapPort,
            String imapSecurity,
            String smtpHost,
            Integer smtpPort,
            String smtpSecurity
    ) {
        if (emailAddress == null || emailAddress.isBlank() || !emailAddress.contains("@")) {
            throw new BusinessException(400, "请输入有效的邮箱地址");
        }
        if (authCode == null || authCode.isBlank()) {
            throw new BusinessException(400, "请输入邮箱授权码或应用专用密码");
        }
        String normalizedEmail = emailAddress.trim().toLowerCase(Locale.ROOT);
        String cleanAuthCode = authCode.trim();
        String normalizedPreset = preset == null ? "" : preset.trim().toUpperCase(Locale.ROOT);
        boolean isQqDomain = normalizedEmail.endsWith("@qq.com") || normalizedEmail.endsWith("@foxmail.com");
        if (normalizedPreset.isEmpty()) {
            normalizedPreset = isQqDomain ? "QQ" : "CUSTOM";
        }

        if ("QQ".equals(normalizedPreset)) {
            return new ImapSmtpCredentials(
                    normalizedEmail,
                    normalizedEmail,
                    cleanAuthCode,
                    "QQ",
                    firstNonBlank(imapHost, "imap.qq.com"),
                    imapPort != null && imapPort > 0 ? imapPort : 993,
                    normalizeSecurity(imapSecurity, "SSL"),
                    firstNonBlank(smtpHost, "smtp.qq.com"),
                    smtpPort != null && smtpPort > 0 ? smtpPort : 465,
                    normalizeSecurity(smtpSecurity, "SSL"),
                    true
            );
        }

        if (imapHost == null || imapHost.isBlank() || smtpHost == null || smtpHost.isBlank()) {
            throw new BusinessException(400, "自定义邮箱必须填写 IMAP 和 SMTP 服务器地址");
        }
        int resolvedImapPort = imapPort != null && imapPort > 0 ? imapPort : 993;
        int resolvedSmtpPort = smtpPort != null && smtpPort > 0 ? smtpPort : 465;
        return new ImapSmtpCredentials(
                normalizedEmail,
                normalizedEmail,
                cleanAuthCode,
                "CUSTOM",
                imapHost.trim(),
                resolvedImapPort,
                normalizeSecurity(imapSecurity, resolvedImapPort == 993 ? "SSL" : "STARTTLS"),
                smtpHost.trim(),
                resolvedSmtpPort,
                normalizeSecurity(smtpSecurity, resolvedSmtpPort == 465 ? "SSL" : "STARTTLS"),
                false
        );
    }

    private static String normalizeSecurity(String value, String fallback) {
        if (value == null || value.isBlank()) {
            return fallback;
        }
        String upper = value.trim().toUpperCase(Locale.ROOT);
        return switch (upper) {
            case "SSL", "TLS", "SSL_TLS" -> "SSL";
            case "STARTTLS" -> "STARTTLS";
            case "PLAIN", "NONE" -> "NONE";
            default -> fallback;
        };
    }

    private static String firstNonBlank(String value, String fallback) {
        return value != null && !value.isBlank() ? value.trim() : fallback;
    }
}
