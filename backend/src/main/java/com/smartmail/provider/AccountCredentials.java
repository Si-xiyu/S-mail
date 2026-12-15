package com.smartmail.provider;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

/**
 * Request body shared by the connection test and bind endpoints. The
 * connection fields are optional so the previous {@code provider/email/secret}
 * payload keeps working unchanged.
 */
public record AccountCredentials(
        @NotBlank @Pattern(regexp = "GMAIL|QQ|PROJECT|CUSTOM", message = "不支持的邮箱服务") String provider,
        @NotBlank @Email @Size(max = 128) String email,
        @NotBlank @Size(max = 512) String secret,
        @Size(max = 24) String preset,
        @Size(max = 255) String imapHost,
        @Min(1) @Max(65535) Integer imapPort,
        @Size(max = 16) String imapSecurity,
        @Size(max = 255) String smtpHost,
        @Min(1) @Max(65535) Integer smtpPort,
        @Size(max = 16) String smtpSecurity) {

    static AccountCredentials legacy(String provider, String email, String secret) {
        return new AccountCredentials(provider, email, secret, null, null, null, null, null, null, null);
    }

    @Override
    public String toString() {
        return "AccountCredentials[provider=" + provider + ", email=" + email + "]";
    }
}
