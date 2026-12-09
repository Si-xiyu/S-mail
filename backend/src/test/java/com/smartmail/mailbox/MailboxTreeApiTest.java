package com.smartmail.mailbox;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Covers the account-level tree contract against real SQL: several accounts, a
 * non-standard folder, and unread aggregation. Folder counts are cross-checked
 * against the existing {@code GET /api/v1/mailbox} total so both views agree.
 */
@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:mailbox-tree;MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1",
        "smartmail.provider-sync-delay-ms=3600000"
})
@AutoConfigureMockMvc
class MailboxTreeApiTest {
    private static final List<String> STANDARD_KEYS =
            List.of("INBOX", "DRAFTS", "SENT", "TRASH", "JUNK", "ARCHIVE");
    private static final List<String> STANDARD_LABELS =
            List.of("收件箱", "草稿", "已发送", "已删除", "垃圾邮件", "存档");

    @Autowired MockMvc http;
    @Autowired ObjectMapper json;
    @Autowired JdbcTemplate jdbc;

    private long userId;

    @BeforeEach
    void setUp() {
        jdbc.update("DELETE FROM mailbox_item WHERE account_id IS NOT NULL");
        jdbc.update("DELETE FROM mail_provider_message");
        jdbc.update("DELETE FROM native_mailbox");
        jdbc.update("DELETE FROM mail_account");
        jdbc.update("DELETE FROM mail_message WHERE message_no LIKE 'TREE-%'");
        userId = jdbc.queryForObject("SELECT id FROM sys_user WHERE email='demo@smartmail.local'", Long.class);
    }

    @Test
    void returnsEveryAccountInCreationOrderWithProviderKindsAndSixStandardFolders() throws Exception {
        long qq = account("QQ", "tree-qq@qq.com", "QQ");
        long gmail = account("GMAIL", "tree-gmail@example.com", null);
        long nativeAccount = account("NATIVE", "review@smail.local", null);
        jdbc.update("INSERT INTO native_mailbox(id, user_id, address, local_part, display_name, status) " +
                        "VALUES(?, ?, 'review@smail.local', 'review', 'Review Agent', 'ACTIVE')",
                nativeAccount, userId);

        JsonNode accounts = tree(authorization()).path("accounts");

        assertThat(accounts).hasSize(3);
        assertThat(accountIds(accounts)).containsExactly(qq, gmail, nativeAccount);
        assertThat(accounts.get(0).path("provider").asText()).isEqualTo("IMAP");
        assertThat(accounts.get(0).path("displayName").asText()).isEqualTo("QQ 邮箱");
        assertThat(accounts.get(1).path("provider").asText()).isEqualTo("GMAIL");
        assertThat(accounts.get(1).path("displayName").asText()).isEqualTo("Gmail");
        assertThat(accounts.get(2).path("provider").asText()).isEqualTo("NATIVE");
        assertThat(accounts.get(2).path("displayName").asText()).isEqualTo("Review Agent");

        for (JsonNode account : accounts) {
            JsonNode folders = account.path("folders");
            assertThat(folderKeys(folders)).containsExactlyElementsOf(STANDARD_KEYS);
            assertThat(folderLabels(folders)).containsExactlyElementsOf(STANDARD_LABELS);
            for (JsonNode folder : folders) {
                assertThat(folder.path("kind").asText()).isEqualTo("standard");
                assertThat(folder.path("count").asLong()).isZero();
                assertThat(folder.path("unreadCount").asLong()).isZero();
            }
            assertThat(account.path("unreadCount").asLong()).isZero();
        }
    }

    @Test
    void keepsNonStandardFoldersWithMailAndOmitsEmptyOnes() throws Exception {
        long account = account("QQ", "tree-other@qq.com", "QQ");
        item(account, "tree-other@qq.com", "QQ邮件订阅", false);
        item(account, "tree-other@qq.com", "QQ邮件订阅", true);
        item(account, "tree-other@qq.com", "发件箱", true);
        long emptied = item(account, "tree-other@qq.com", "已清空项目", true);
        jdbc.update("UPDATE mailbox_item SET deleted_flag = TRUE WHERE id = ?", emptied);

        JsonNode folders = tree(authorization()).path("accounts").get(0).path("folders");

        assertThat(folderKeys(folders)).containsExactly(
                "INBOX", "DRAFTS", "SENT", "TRASH", "JUNK", "ARCHIVE",
                "QQ邮件订阅", "发件箱");
        assertThat(folderKeys(folders)).doesNotContain("已清空项目");
        assertThat(folders.get(6).path("label").asText()).isEqualTo("QQ邮件订阅");
        assertThat(folders.get(6).path("kind").asText()).isEqualTo("other");
        assertThat(folders.get(6).path("count").asLong()).isEqualTo(2L);
        assertThat(folders.get(6).path("unreadCount").asLong()).isEqualTo(1L);
        assertThat(folders.get(7).path("label").asText()).isEqualTo("发件箱");
        assertThat(folders.get(7).path("count").asLong()).isEqualTo(1L);
        assertThat(folders.get(7).path("unreadCount").asLong()).isZero();
    }

    @Test
    void sumsUnreadPerFolderAndAccountAndMatchesExistingListTotals() throws Exception {
        long account = account("QQ", "tree-count@qq.com", "QQ");
        item(account, "tree-count@qq.com", "INBOX", false);
        item(account, "tree-count@qq.com", "INBOX", true);
        item(account, "tree-count@qq.com", "JUNK", false);
        item(account, "tree-count@qq.com", "SENT", true);
        item(account, "tree-count@qq.com", "QQ邮件订阅", false);

        String auth = authorization();
        JsonNode treeAccount = tree(auth).path("accounts").get(0);

        assertThat(treeAccount.path("unreadCount").asLong()).isEqualTo(3L);
        assertThat(count(treeAccount, "INBOX")).isEqualTo(2L);
        assertThat(unread(treeAccount, "INBOX")).isEqualTo(1L);
        assertThat(count(treeAccount, "JUNK")).isEqualTo(1L);
        assertThat(unread(treeAccount, "JUNK")).isEqualTo(1L);
        assertThat(count(treeAccount, "DRAFTS")).isZero();

        for (JsonNode folder : treeAccount.path("folders")) {
            long listTotal = listTotal(auth, account, folder.path("key").asText());
            assertThat(listTotal)
                    .as("list total for folder %s", folder.path("key").asText())
                    .isEqualTo(folder.path("count").asLong());
        }
    }

    private long account(String provider, String email, String preset) {
        jdbc.update("INSERT INTO mail_account(user_id, provider, email, preset) VALUES(?, ?, ?, ?)",
                userId, provider, email, preset);
        return jdbc.queryForObject(
                "SELECT id FROM mail_account WHERE user_id=? AND provider=? AND email=?",
                Long.class, userId, provider, email);
    }

    private long item(long accountId, String accountEmail, String folder, boolean read) {
        String messageNo = "TREE-" + UUID.randomUUID();
        jdbc.update("INSERT INTO mail_message(message_no, sender_id, sender_email, subject, content_text, " +
                        "has_attachment) VALUES(?, 0, 'sender@example.net', ?, 'Body', FALSE)",
                messageNo, folder + " message");
        long mailId = jdbc.queryForObject("SELECT id FROM mail_message WHERE message_no=?", Long.class, messageNo);
        jdbc.update("INSERT INTO mailbox_item(user_id, mail_id, account_id, account_email, folder, read_flag, " +
                        "star_flag, deleted_flag, priority) VALUES(?, ?, ?, ?, ?, ?, FALSE, FALSE, 'NORMAL')",
                userId, mailId, accountId, accountEmail, folder, read);
        return jdbc.queryForObject("SELECT id FROM mailbox_item WHERE mail_id=?", Long.class, mailId);
    }

    private JsonNode tree(String authorization) throws Exception {
        var response = http.perform(get("/api/v1/mailbox/tree").header("Authorization", authorization))
                .andExpect(status().isOk()).andReturn().getResponse();
        return json.readTree(response.getContentAsString(StandardCharsets.UTF_8)).path("data");
    }

    private long listTotal(String authorization, long accountId, String folder) throws Exception {
        var response = http.perform(get("/api/v1/mailbox")
                        .param("accountId", String.valueOf(accountId))
                        .param("folder", folder)
                        .header("Authorization", authorization))
                .andExpect(status().isOk()).andReturn().getResponse();
        return json.readTree(response.getContentAsString(StandardCharsets.UTF_8))
                .path("data").path("total").asLong();
    }

    private String authorization() throws Exception {
        var response = http.perform(post("/api/v1/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsBytes(Map.of(
                                "email", "demo@smartmail.local",
                                "password", "Password123!"))))
                .andExpect(status().isOk()).andReturn().getResponse();
        return "Bearer " + json.readTree(response.getContentAsString(StandardCharsets.UTF_8))
                .path("data").path("token").asText();
    }

    private static long count(JsonNode account, String key) {
        return folder(account, key).path("count").asLong();
    }

    private static long unread(JsonNode account, String key) {
        return folder(account, key).path("unreadCount").asLong();
    }

    private static JsonNode folder(JsonNode account, String key) {
        for (JsonNode folder : account.path("folders")) {
            if (key.equals(folder.path("key").asText())) return folder;
        }
        throw new AssertionError("Missing folder " + key);
    }

    private static List<Long> accountIds(JsonNode accounts) {
        List<Long> ids = new ArrayList<>();
        for (JsonNode account : accounts) ids.add(account.path("accountId").asLong());
        return ids;
    }

    private static List<String> folderKeys(JsonNode folders) {
        List<String> keys = new ArrayList<>();
        for (JsonNode folder : folders) keys.add(folder.path("key").asText());
        return keys;
    }

    private static List<String> folderLabels(JsonNode folders) {
        List<String> labels = new ArrayList<>();
        for (JsonNode folder : folders) labels.add(folder.path("label").asText());
        return labels;
    }
}
