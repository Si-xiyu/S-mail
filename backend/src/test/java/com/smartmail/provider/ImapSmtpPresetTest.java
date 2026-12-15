package com.smartmail.provider;

import com.smartmail.common.exception.BusinessException;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ImapSmtpPresetTest {
    private static final ImapSmtpPreset CONFIGURED = new ImapSmtpPreset(
            "smail.example", "imap.mail.example", 993, "SSL",
            "smtp.mail.example", 465, "SSL");

    @Test
    void qqPresetKeepsExistingDefaultsForLegacyPayload() {
        var settings = CONFIGURED.resolve(AccountCredentials.legacy("QQ", "User@QQ.com", "auth-code"));

        assertThat(settings.preset()).isEqualTo("QQ");
        assertThat(settings.imapHost()).isEqualTo("imap.qq.com");
        assertThat(settings.imapPort()).isEqualTo(993);
        assertThat(settings.imapSecurity()).isEqualTo("SSL");
        assertThat(settings.smtpHost()).isEqualTo("smtp.qq.com");
        assertThat(settings.smtpPort()).isEqualTo(465);
        assertThat(settings.smtpSecurity()).isEqualTo("SSL");
    }

    @Test
    void foxmailAndExplicitQqPresetResolveToQqServers() {
        var foxmail = CONFIGURED.resolve(AccountCredentials.legacy("QQ", "user@foxmail.com", "code"));
        var explicit = CONFIGURED.resolve(new AccountCredentials("CUSTOM", "user@qq.com", "code",
                "qq", null, null, "TLS", null, null, null));

        assertThat(foxmail.preset()).isEqualTo("QQ");
        assertThat(foxmail.imapHost()).isEqualTo("imap.qq.com");
        assertThat(explicit.preset()).isEqualTo("QQ");
        assertThat(explicit.smtpSecurity()).isEqualTo("SSL");
    }

    @Test
    void customServerDefaultsTlsFromPortAndAcceptsOverrides() {
        var defaults = CONFIGURED.resolve(new AccountCredentials("CUSTOM", "me@example.net", "code",
                null, "imap.example.net", null, null, "smtp.example.net", null, null));
        assertThat(defaults.preset()).isEqualTo("CUSTOM");
        assertThat(defaults.imapPort()).isEqualTo(993);
        assertThat(defaults.imapSecurity()).isEqualTo("SSL");
        assertThat(defaults.smtpPort()).isEqualTo(465);
        assertThat(defaults.smtpSecurity()).isEqualTo("SSL");

        var starttls = CONFIGURED.resolve(new AccountCredentials("CUSTOM", "me@example.net", "code",
                null, "imap.example.net", 143, null, "smtp.example.net", 587, null));
        assertThat(starttls.imapSecurity()).isEqualTo("STARTTLS");
        assertThat(starttls.smtpSecurity()).isEqualTo("STARTTLS");

        var plain = CONFIGURED.resolve(new AccountCredentials("CUSTOM", "me@example.net", "code",
                null, "imap.example.net", 143, "none", "smtp.example.net", 25, "PLAIN"));
        assertThat(plain.imapSecurity()).isEqualTo("NONE");
        assertThat(plain.smtpSecurity()).isEqualTo("NONE");
    }

    @Test
    void projectMailUsesDeploymentConfigurationAndRejectsForeignDomain() {
        var settings = CONFIGURED.resolve(AccountCredentials.legacy("PROJECT", "agent@smail.example", "code"));
        assertThat(settings.preset()).isEqualTo("PROJECT");
        assertThat(settings.imapHost()).isEqualTo("imap.mail.example");
        assertThat(settings.smtpHost()).isEqualTo("smtp.mail.example");

        assertThatThrownBy(() -> CONFIGURED.resolve(
                AccountCredentials.legacy("PROJECT", "agent@other.example", "code")))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("smail.example");
        assertThatThrownBy(() -> new ImapSmtpPreset("", "", 993, "SSL", "", 465, "SSL").resolve(
                AccountCredentials.legacy("PROJECT", "agent@smail.example", "code")))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("尚未配置");
    }

    @Test
    void invalidRequestsAreRejectedWithoutLeakingTheSecret() {
        var request = new AccountCredentials("CUSTOM", "me@example.net", "super-secret",
                null, null, null, null, null, null, null);
        assertThat(request.toString()).doesNotContain("super-secret");

        assertThatThrownBy(() -> CONFIGURED.resolve(request))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("IMAP 和 SMTP");
        assertThatThrownBy(() -> CONFIGURED.resolve(AccountCredentials.legacy("GMAIL", "me@gmail.com", "token")))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("OAuth");
        assertThatThrownBy(() -> CONFIGURED.resolve(AccountCredentials.legacy("QQ", "me@example.net", "code")))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("@qq.com");
        assertThatThrownBy(() -> CONFIGURED.resolve(new AccountCredentials("CUSTOM", "me@example.net", "code",
                null, "imap.example.net", 70000, null, "smtp.example.net", 465, null)))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("端口");
        assertThatThrownBy(() -> CONFIGURED.resolve(new AccountCredentials("CUSTOM", "me@example.net", "code",
                null, "imap.example.net", 993, "TLS1.2", "smtp.example.net", 465, null)))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("SSL");
    }

    @Test
    void legacyProjectRowStillSyncsAfterTheDeploymentDomainChanges() {
        var moved = new ImapSmtpPreset("", "imap.mail.example", 993, "SSL",
                "smtp.mail.example", 465, "SSL");

        var settings = moved.legacy("PROJECT", "old@previous.example");

        assertThat(settings.imapHost()).isEqualTo("imap.mail.example");
        assertThat(settings.smtpHost()).isEqualTo("smtp.mail.example");
    }

    @Test
    void legacyUnknownProviderDoesNotSilentlyUseQqServers() {
        assertThatThrownBy(() -> CONFIGURED.legacy("PROJECT_OLD", "me@example.net"))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("配置缺失");
    }
}
