package com.smartmail.provider;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.smartmail.common.security.ApiKeyCryptoService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:provider-accounts;MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1",
        "smartmail.attachment.storage-root=${java.io.tmpdir}/smartmail-provider-accounts",
        "smartmail.provider-sync-delay-ms=3600000"
})
@AutoConfigureMockMvc
class AccountProviderApiTest {
    private static final ImapSmtpSettings SETTINGS = new ImapSmtpSettings(
            "CUSTOM", "imap.example.net", 143, "STARTTLS", "smtp.example.net", 587, "STARTTLS");
    private static final ImapSmtpSettings SETTINGS_V2 = new ImapSmtpSettings(
            "CUSTOM", "imap.other.example", 993, "SSL", "smtp.other.example", 465, "SSL");
    private static final byte[] VALID_MIME = """
            From: sender@example.net
            To: switch@example.net
            Subject: Same remote key
            Message-ID: <same@example.net>
            MIME-Version: 1.0
            Content-Type: text/plain; charset=UTF-8

            Body.
            """.getBytes(java.nio.charset.StandardCharsets.UTF_8);

    @Autowired MockMvc http;
    @Autowired ObjectMapper json;
    @Autowired JdbcTemplate jdbc;
    @Autowired ApiKeyCryptoService crypto;
    @MockBean GmailProvider gmail;
    @MockBean ImapSmtpProvider imap;

    @BeforeEach
    void setUp() {
        when(gmail.type()).thenReturn("GMAIL");
        when(imap.type()).thenReturn("QQ");
        when(imap.resolve(any())).thenReturn(SETTINGS);
    }

    @Test
    void testsThenBindsSyncsAndDisconnectsACustomServer() throws Exception {
        String owner = login("demo@smartmail.local");
        when(imap.test(any(), eq("me@example.net"), eq("app-password")))
                .thenReturn(new ProviderConnectionTest(true, true, "IMAP 连接成功", true, "SMTP 连接成功",
                        "CUSTOM", "imap.example.net", 143, "STARTTLS", "smtp.example.net", 587, "STARTTLS",
                        List.of(new ProviderConnectionTest.Folder("INBOX", "INBOX", 3, 1))));

        var credentials = customCredentials("me@example.net", "app-password");
        http.perform(post("/api/v1/mail-accounts/test").header("Authorization", owner)
                        .contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsBytes(credentials)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.ok").value(true))
                .andExpect(jsonPath("$.data.imapHost").value("imap.example.net"))
                .andExpect(jsonPath("$.data.imapSecurity").value("STARTTLS"))
                .andExpect(jsonPath("$.data.folders[0].remoteName").value("INBOX"));
        assertThat(count("SELECT COUNT(*) FROM mail_account WHERE email='me@example.net'")).isZero();

        var bind = http.perform(post("/api/v1/mail-accounts").header("Authorization", owner)
                        .contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsBytes(credentials)))
                .andExpect(status().isOk()).andReturn();
        long account = json.readTree(bind.getResponse().getContentAsString()).path("data").path("id").asLong();

        assertThat(jdbc.queryForObject("SELECT provider FROM mail_account WHERE id=?", String.class, account))
                .isEqualTo("CUSTOM");
        assertThat(jdbc.queryForObject("SELECT preset FROM mail_account WHERE id=?", String.class, account))
                .isEqualTo("CUSTOM");
        assertThat(jdbc.queryForObject("SELECT imap_host FROM mail_account WHERE id=?", String.class, account))
                .isEqualTo("imap.example.net");
        assertThat(jdbc.queryForObject("SELECT smtp_port FROM mail_account WHERE id=?", Integer.class, account))
                .isEqualTo(587);
        assertThat(jdbc.queryForObject("SELECT credential FROM mail_account WHERE id=?", String.class, account))
                .startsWith("enc:v1:").doesNotContain("app-password");

        http.perform(get("/api/v1/mail-accounts").header("Authorization", owner))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data[?(@.email=='me@example.net')].provider")
                        .value(org.hamcrest.Matchers.hasItem("CUSTOM")))
                .andExpect(jsonPath("$.data[?(@.email=='me@example.net')].imapHost")
                        .value(org.hamcrest.Matchers.hasItem("imap.example.net")))
                .andExpect(jsonPath("$.data[?(@.email=='me@example.net')].smtpSecurity")
                        .value(org.hamcrest.Matchers.hasItem("STARTTLS")))
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.content()
                        .string(org.hamcrest.Matchers.not(org.hamcrest.Matchers.containsString("app-password"))));

        when(imap.sync(any(), any(), any())).thenReturn(new MailProvider.Batch("INBOX=next", List.of()));
        http.perform(post("/api/v1/mail-accounts/" + account + "/sync").header("Authorization", owner))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.imported").value(0));
        assertThat(jdbc.queryForObject("SELECT sync_cursor FROM mail_account WHERE id=?", String.class, account))
                .isEqualTo("INBOX=next");

        http.perform(post("/api/v1/mail-accounts").header("Authorization", owner)
                        .contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsBytes(credentials)))
                .andExpect(status().isOk());
        assertThat(jdbc.queryForObject("SELECT sync_cursor FROM mail_account WHERE id=?", String.class, account))
                .isEqualTo("INBOX=next");

        http.perform(delete("/api/v1/mail-accounts/" + account).header("Authorization", owner))
                .andExpect(status().isOk());
        assertThat(jdbc.queryForObject("SELECT credential FROM mail_account WHERE id=?", String.class, account))
                .isNull();
        http.perform(post("/api/v1/mail-accounts/" + account + "/sync").header("Authorization", owner))
                .andExpect(status().isBadRequest());
    }

    @Test
    void failedConnectionTestDoesNotCreateAnAccount() throws Exception {
        String owner = login("teacher@smartmail.local");
        when(imap.test(any(), eq("fail@example.net"), anyString()))
                .thenReturn(new ProviderConnectionTest(false, false, "IMAP 认证失败", true, "SMTP 连接成功",
                        "CUSTOM", "imap.example.net", 143, "STARTTLS", "smtp.example.net", 587, "STARTTLS",
                        List.of()));

        http.perform(post("/api/v1/mail-accounts").header("Authorization", owner)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsBytes(customCredentials("fail@example.net", "wrong"))))
                .andExpect(status().isBadRequest());
        assertThat(count("SELECT COUNT(*) FROM mail_account WHERE email='fail@example.net'")).isZero();
    }

    @Test
    void previousQqPayloadStillWorksWithoutConnectionFields() throws Exception {
        String owner = login("alice@smartmail.local");
        when(imap.resolve(any())).thenReturn(new ImapSmtpSettings(
                "QQ", "imap.qq.com", 993, "SSL", "smtp.qq.com", 465, "SSL"));
        when(imap.test(any(), eq("qq@qq.com"), eq("auth-code")))
                .thenReturn(new ProviderConnectionTest(true, true, "IMAP 连接成功", true, "SMTP 连接成功",
                        "QQ", "imap.qq.com", 993, "SSL", "smtp.qq.com", 465, "SSL", List.of()));

        http.perform(post("/api/v1/mail-accounts").header("Authorization", owner)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"provider\":\"QQ\",\"email\":\"qq@qq.com\",\"secret\":\"auth-code\"}"))
                .andExpect(status().isOk());
        assertThat(jdbc.queryForObject("SELECT provider FROM mail_account WHERE email='qq@qq.com'", String.class))
                .isEqualTo("QQ");
        assertThat(jdbc.queryForObject("SELECT preset FROM mail_account WHERE email='qq@qq.com'", String.class))
                .isEqualTo("QQ");
        assertThat(jdbc.queryForObject("SELECT imap_host FROM mail_account WHERE email='qq@qq.com'", String.class))
                .isEqualTo("imap.qq.com");
    }

    @Test
    void switchingTheUpstreamServerDoesNotReuseTheOldUidNamespace() throws Exception {
        String owner = login("alice@smartmail.local");
        when(imap.resolve(any())).thenReturn(SETTINGS, SETTINGS_V2);
        when(imap.test(any(), any(), any())).thenReturn(new ProviderConnectionTest(
                true, true, "IMAP 连接成功", true, "SMTP 连接成功",
                "CUSTOM", "imap.example.net", 143, "STARTTLS", "smtp.example.net", 587, "STARTTLS", List.of()));
        var first = customCredentials("switch@example.net", "old-secret");
        var bind = http.perform(post("/api/v1/mail-accounts").header("Authorization", owner)
                        .contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsBytes(first)))
                .andExpect(status().isOk()).andReturn();
        long account = json.readTree(bind.getResponse().getContentAsString()).path("data").path("id").asLong();

        var change = new MailProvider.Change("INBOX/old-server:1", "thread", "INBOX", false, false,
                java.time.Instant.now(), VALID_MIME, false);
        when(imap.sync(any(), any(), any())).thenReturn(new MailProvider.Batch("old-cursor", List.of(change)));
        http.perform(post("/api/v1/mail-accounts/" + account + "/sync").header("Authorization", owner))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.imported").value(1));
        long oldMail = jdbc.queryForObject(
                "SELECT mail_id FROM mail_provider_message WHERE account_id=? AND remote_key=?",
                Long.class, account, "INBOX/old-server:1");

        // The same provider/email now points at a different server.
        var second = new AccountCredentials("CUSTOM", "switch@example.net", "new-secret", null,
                "imap.other.example", 993, "SSL", "smtp.other.example", 465, "SSL");
        http.perform(post("/api/v1/mail-accounts").header("Authorization", owner)
                        .contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsBytes(second)))
                .andExpect(status().isOk());
        assertThat(jdbc.queryForObject("SELECT imap_host FROM mail_account WHERE id=?", String.class, account))
                .isEqualTo("imap.other.example");
        assertThat(jdbc.queryForObject("SELECT sync_cursor FROM mail_account WHERE id=?", String.class, account))
                .isNull();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM mail_provider_message WHERE account_id=?",
                Integer.class, account)).isZero();
        assertThat(jdbc.queryForObject("SELECT deleted_flag FROM mailbox_item WHERE account_id=? AND mail_id=?",
                Boolean.class, account, oldMail)).isTrue();

        http.perform(post("/api/v1/mail-accounts/" + account + "/sync").header("Authorization", owner))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.imported").value(1));
        long newMail = jdbc.queryForObject(
                "SELECT mail_id FROM mail_provider_message WHERE account_id=? AND remote_key=?",
                Long.class, account, "INBOX/old-server:1");
        assertThat(newMail).isNotEqualTo(oldMail);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM mail_message WHERE id IN (?, ?)",
                Integer.class, oldMail, newMail)).isEqualTo(2);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM mailbox_item WHERE account_id=? AND deleted_flag=FALSE",
                Integer.class, account)).isEqualTo(1);
    }

    @Test
    void legacyRowWithoutSettingsIsPinnedToItsFirstSuccessfulEndpoints() throws Exception {
        String owner = login("demo@smartmail.local");
        long user = jdbc.queryForObject("SELECT id FROM sys_user WHERE email='demo@smartmail.local'", Long.class);
        jdbc.update("INSERT INTO mail_account(user_id, provider, email, credential) VALUES(?,?,?,?)",
                user, "QQ", "legacy@qq.com", crypto.encryptExact("legacy-code"));
        long account = jdbc.queryForObject("SELECT id FROM mail_account WHERE email='legacy@qq.com'", Long.class);
        ImapSmtpSettings pinned = new ImapSmtpSettings("QQ", "imap.qq.com", 993, "SSL",
                "smtp.qq.com", 465, "SSL");
        when(imap.settings(any())).thenReturn(pinned);
        when(imap.sync(any(), any(), any())).thenReturn(new MailProvider.Batch("legacy-cursor", List.of()));

        http.perform(post("/api/v1/mail-accounts/" + account + "/sync").header("Authorization", owner))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.imported").value(0));

        assertThat(jdbc.queryForObject("SELECT preset FROM mail_account WHERE id=?", String.class, account))
                .isEqualTo("QQ");
        assertThat(jdbc.queryForObject("SELECT imap_host FROM mail_account WHERE id=?", String.class, account))
                .isEqualTo("imap.qq.com");
        assertThat(jdbc.queryForObject("SELECT smtp_port FROM mail_account WHERE id=?", Integer.class, account))
                .isEqualTo(465);
    }

    @Test
    void connectionEndpointsRequireAuthentication() throws Exception {
        http.perform(post("/api/v1/mail-accounts/test").contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsBytes(customCredentials("auth@example.net", "secret"))))
                .andExpect(status().isUnauthorized());
        http.perform(post("/api/v1/mail-accounts").contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsBytes(customCredentials("auth@example.net", "secret"))))
                .andExpect(status().isUnauthorized());
    }

    private AccountCredentials customCredentials(String email, String secret) {
        return new AccountCredentials("CUSTOM", email, secret, null,
                "imap.example.net", 143, "STARTTLS", "smtp.example.net", 587, "STARTTLS");
    }

    private int count(String sql) {
        return jdbc.queryForObject(sql, Integer.class);
    }

    private String login(String email) throws Exception {
        var response = http.perform(post("/api/v1/auth/login").contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsBytes(Map.of("email", email, "password", "Password123!"))))
                .andExpect(status().isOk()).andReturn().getResponse();
        return "Bearer " + json.readTree(response.getContentAsString()).path("data").path("token").asText();
    }
}
