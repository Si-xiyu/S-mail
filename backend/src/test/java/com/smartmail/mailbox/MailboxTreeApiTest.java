package com.smartmail.mailbox;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.smartmail.mailbox.mapper.MailboxItemMapper;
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
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Covers the account-level tree contract against real SQL: account state, several
 * accounts, non-standard folder keys, unread aggregation, user isolation, and
 * consistency with the existing {@code GET /api/v1/mailbox} totals.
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
    @Autowired MailboxItemMapper mailboxItemMapper;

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
    void returnsEveryAccountInCreationOrderWithProviderKindsStateAndSixStandardFolders() throws Exception {
        long qq = account(userId, "QQ", "tree-qq@qq.com", "QQ", null);
        long gmail = account(userId, "GMAIL", "tree-gmail@example.com", null, "enc:v1:test");
        long nativeActive = account(userId, "NATIVE", "review-active@smail.local", null, null);
        nativeMailbox(nativeActive, "review-active@smail.local", "review-active", "Review Agent", "ACTIVE");
        long nativePending = account(userId, "NATIVE", "review-pending@smail.local", null, null);
        nativeMailbox(nativePending, "review-pending@smail.local", "review-pending", "Pending Agent", "PENDING");
        long nativeDeleting = account(userId, "NATIVE", "review-deleting@smail.local", null, null);
        nativeMailbox(nativeDeleting, "review-deleting@smail.local", "review-deleting", "Deleting Agent", "DELETING");

        JsonNode accounts = tree(authorization("demo@smartmail.local")).path("accounts");

        assertThat(accounts).hasSize(3);
        assertThat(accountIds(accounts)).containsExactly(qq, gmail, nativeActive);
        assertThat(accounts.get(0).path("provider").asText()).isEqualTo("IMAP");
        assertThat(accounts.get(0).path("displayName").asText()).isEqualTo("QQ 邮箱");
        assertThat(accounts.get(0).path("connected").asBoolean()).isFalse();
        assertThat(accounts.get(0).path("status").asText()).isEqualTo("DISCONNECTED");
        assertThat(accounts.get(1).path("provider").asText()).isEqualTo("GMAIL");
        assertThat(accounts.get(1).path("displayName").asText()).isEqualTo("Gmail");
        assertThat(accounts.get(1).path("connected").asBoolean()).isTrue();
        assertThat(accounts.get(1).path("status").asText()).isEqualTo("ACTIVE");
        assertThat(accounts.get(2).path("provider").asText()).isEqualTo("NATIVE");
        assertThat(accounts.get(2).path("displayName").asText()).isEqualTo("Review Agent");
        assertThat(accounts.get(2).path("connected").asBoolean()).isTrue();
        assertThat(accounts.get(2).path("status").asText()).isEqualTo("ACTIVE");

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
        long account = account(userId, "QQ", "tree-other@qq.com", "QQ", null);
        item(userId, account, "tree-other@qq.com", "QQ邮件订阅", false);
        item(userId, account, "tree-other@qq.com", "QQ邮件订阅", true);
        item(userId, account, "tree-other@qq.com", "发件箱", true);
        long emptied = item(userId, account, "tree-other@qq.com", "已清空项目", true);
        jdbc.update("UPDATE mailbox_item SET deleted_flag = TRUE WHERE id = ?", emptied);

        JsonNode treeAccount = tree(authorization("demo@smartmail.local")).path("accounts").get(0);
        JsonNode folders = treeAccount.path("folders");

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
        assertThat(treeAccount.path("unreadCount").asLong()).isZero();
    }

    @Test
    void sumsOnlyInboxAndJunkUnreadForAccountBadgeAndMatchesListTotals() throws Exception {
        long account = account(userId, "QQ", "tree-count@qq.com", "QQ", null);
        item(userId, account, "tree-count@qq.com", "INBOX", false);
        item(userId, account, "tree-count@qq.com", "INBOX", true);
        item(userId, account, "tree-count@qq.com", "JUNK", false);
        item(userId, account, "tree-count@qq.com", "SENT", false);
        item(userId, account, "tree-count@qq.com", "TRASH", false);
        item(userId, account, "tree-count@qq.com", "QQ邮件订阅", false);

        String auth = authorization("demo@smartmail.local");
        JsonNode treeAccount = tree(auth).path("accounts").get(0);

        assertThat(treeAccount.path("unreadCount").asLong()).isEqualTo(2L);
        assertThat(count(treeAccount, "INBOX")).isEqualTo(2L);
        assertThat(unread(treeAccount, "INBOX")).isEqualTo(1L);
        assertThat(count(treeAccount, "JUNK")).isEqualTo(1L);
        assertThat(unread(treeAccount, "JUNK")).isEqualTo(1L);
        assertThat(unread(treeAccount, "SENT")).isEqualTo(1L);
        assertThat(unread(treeAccount, "TRASH")).isEqualTo(1L);
        assertThat(unread(treeAccount, "QQ邮件订阅")).isEqualTo(1L);
        assertThat(count(treeAccount, "DRAFTS")).isZero();

        for (JsonNode folder : treeAccount.path("folders")) {
            long listTotal = listTotal(auth, account, folder.path("key").asText(), true);
            assertThat(listTotal)
                    .as("list total for folder %s", folder.path("key").asText())
                    .isEqualTo(folder.path("count").asLong());
        }
    }

    @Test
    void groupsLowercaseStandardFolderKeysLikeCountUnread() throws Exception {
        long account = account(userId, "QQ", "tree-lowercase@qq.com", "QQ", null);
        item(userId, account, "tree-lowercase@qq.com", "inbox", false);
        item(userId, account, "tree-lowercase@qq.com", "Inbox", true);
        item(userId, account, "tree-lowercase@qq.com", "junk", false);

        String auth = authorization("demo@smartmail.local");
        JsonNode treeAccount = tree(auth).path("accounts").get(0);

        assertThat(count(treeAccount, "INBOX")).isEqualTo(2L);
        assertThat(unread(treeAccount, "INBOX")).isEqualTo(1L);
        assertThat(count(treeAccount, "JUNK")).isEqualTo(1L);
        assertThat(unread(treeAccount, "JUNK")).isEqualTo(1L);
        assertThat(folderKeys(treeAccount.path("folders"))).doesNotContain("inbox", "Inbox", "junk");
        assertThat(treeAccount.path("unreadCount").asLong()).isEqualTo(2L);
        // The account badge and the legacy notification count must classify lowercase
        // standard folders the same way.
        assertThat(mailboxItemMapper.countUnread(userId)).isEqualTo(2L);
    }

    @Test
    void exactFolderQueriesRawKeysIncludingProjectsAnd2024() throws Exception {
        long account = account(userId, "QQ", "tree-exact@qq.com", "QQ", null);
        item(userId, account, "tree-exact@qq.com", "Projects", false);
        item(userId, account, "tree-exact@qq.com", "projects", true);
        item(userId, account, "tree-exact@qq.com", "2024", true);

        String auth = authorization("demo@smartmail.local");
        JsonNode treeAccount = tree(auth).path("accounts").get(0);

        assertThat(folder(treeAccount, "Projects").path("kind").asText()).isEqualTo("other");
        assertThat(folder(treeAccount, "Projects").path("count").asLong()).isEqualTo(1L);
        assertThat(folder(treeAccount, "projects").path("kind").asText()).isEqualTo("other");
        assertThat(folder(treeAccount, "projects").path("count").asLong()).isEqualTo(1L);
        assertThat(folder(treeAccount, "2024").path("kind").asText()).isEqualTo("other");
        assertThat(folder(treeAccount, "2024").path("count").asLong()).isEqualTo(1L);

        // exactFolder=true is case-sensitive: each raw key returns only its own item.
        assertThat(listTotal(auth, account, "Projects", true)).isEqualTo(1L);
        assertThat(listTotal(auth, account, "projects", true)).isEqualTo(1L);
        assertThat(listTotal(auth, account, "2024", true)).isEqualTo(1L);
        assertThat(listTotal(auth, account, "PROJECTS", true)).isZero();

        // Default behaviour stays compatible: names are upper-cased and digit-only
        // values keep their historical category-id meaning.
        assertThat(listTotal(auth, account, "Projects", false)).isZero();
        assertThat(listTotal(auth, account, "2024", false)).isZero();
    }

    @Test
    void rejectsInvalidExactFolderBooleanWithBadRequest() throws Exception {
        http.perform(get("/api/v1/mailbox")
                        .param("exactFolder", "abc")
                        .header("Authorization", authorization("demo@smartmail.local")))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value(400));
    }

    @Test
    void isolatesAccountsPerUser() throws Exception {
        long demoAccount = account(userId, "QQ", "tree-demo-isolated@qq.com", "QQ", null);
        item(userId, demoAccount, "tree-demo-isolated@qq.com", "INBOX", false);

        String otherEmail = "tree-other-" + UUID.randomUUID() + "@smartmail.local";
        String passwordHash = jdbc.queryForObject(
                "SELECT password_hash FROM sys_user WHERE email='demo@smartmail.local'", String.class);
        jdbc.update("INSERT INTO sys_user(email, username, password_hash, status) " +
                "VALUES(?, 'Other User', ?, 'ACTIVE')", otherEmail, passwordHash);
        long otherUserId = jdbc.queryForObject("SELECT id FROM sys_user WHERE email=?", Long.class, otherEmail);
        long otherAccount = account(otherUserId, "QQ", "tree-other-isolated@qq.com", "QQ", null);
        item(otherUserId, otherAccount, "tree-other-isolated@qq.com", "INBOX", false);

        JsonNode demoAccounts = tree(authorization("demo@smartmail.local")).path("accounts");
        assertThat(accountIds(demoAccounts)).containsExactly(demoAccount);

        JsonNode otherAccounts = tree(authorization(otherEmail)).path("accounts");
        assertThat(accountIds(otherAccounts)).containsExactly(otherAccount);
    }

    @Test
    void rejectsAnonymousTreeRequest() throws Exception {
        http.perform(get("/api/v1/mailbox/tree")).andExpect(status().isUnauthorized());
    }

    @Test
    void returnsEmptyArrayWhenUserHasNoAccounts() throws Exception {
        JsonNode accounts = tree(authorization("demo@smartmail.local")).path("accounts");
        assertThat(accounts.isArray()).isTrue();
        assertThat(accounts.size()).isZero();
    }

    @Test
    void doesNotCountDeletedMailInStandardFolders() throws Exception {
        long account = account(userId, "QQ", "tree-deleted@qq.com", "QQ", null);
        long deleted = item(userId, account, "tree-deleted@qq.com", "INBOX", false);
        jdbc.update("UPDATE mailbox_item SET deleted_flag = TRUE WHERE id = ?", deleted);

        String auth = authorization("demo@smartmail.local");
        JsonNode treeAccount = tree(auth).path("accounts").get(0);

        assertThat(count(treeAccount, "INBOX")).isZero();
        assertThat(unread(treeAccount, "INBOX")).isZero();
        assertThat(treeAccount.path("unreadCount").asLong()).isZero();
        assertThat(listTotal(auth, account, "INBOX", true)).isZero();
    }

    private long account(long owner, String provider, String email, String preset, String credential) {
        jdbc.update("INSERT INTO mail_account(user_id, provider, email, preset, credential) VALUES(?, ?, ?, ?, ?)",
                owner, provider, email, preset, credential);
        return jdbc.queryForObject(
                "SELECT id FROM mail_account WHERE user_id=? AND provider=? AND email=?",
                Long.class, owner, provider, email);
    }

    private void nativeMailbox(long accountId, String address, String localPart, String displayName, String status) {
        jdbc.update("INSERT INTO native_mailbox(id, user_id, address, local_part, display_name, status, " +
                        "active_address) VALUES(?, ?, ?, ?, ?, ?, ?)",
                accountId, userId, address, localPart, displayName, status,
                "ACTIVE".equals(status) ? address : null);
    }

    private long item(long owner, long accountId, String accountEmail, String folder, boolean read) {
        String messageNo = "TREE-" + UUID.randomUUID();
        jdbc.update("INSERT INTO mail_message(message_no, sender_id, sender_email, subject, content_text, " +
                        "has_attachment) VALUES(?, 0, 'sender@example.net', ?, 'Body', FALSE)",
                messageNo, folder + " message");
        long mailId = jdbc.queryForObject("SELECT id FROM mail_message WHERE message_no=?", Long.class, messageNo);
        jdbc.update("INSERT INTO mailbox_item(user_id, mail_id, account_id, account_email, folder, read_flag, " +
                        "star_flag, deleted_flag, priority) VALUES(?, ?, ?, ?, ?, ?, FALSE, FALSE, 'NORMAL')",
                owner, mailId, accountId, accountEmail, folder, read);
        return jdbc.queryForObject("SELECT id FROM mailbox_item WHERE mail_id=?", Long.class, mailId);
    }

    private JsonNode tree(String authorization) throws Exception {
        var response = http.perform(get("/api/v1/mailbox/tree").header("Authorization", authorization))
                .andExpect(status().isOk()).andReturn().getResponse();
        return json.readTree(response.getContentAsString(StandardCharsets.UTF_8)).path("data");
    }

    private long listTotal(String authorization, long accountId, String folder, boolean exactFolder) throws Exception {
        var response = http.perform(get("/api/v1/mailbox")
                        .param("accountId", String.valueOf(accountId))
                        .param("folder", folder)
                        .param("exactFolder", String.valueOf(exactFolder))
                        .header("Authorization", authorization))
                .andExpect(status().isOk()).andReturn().getResponse();
        return json.readTree(response.getContentAsString(StandardCharsets.UTF_8))
                .path("data").path("total").asLong();
    }

    private String authorization(String email) throws Exception {
        var response = http.perform(post("/api/v1/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsBytes(Map.of(
                                "email", email,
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
