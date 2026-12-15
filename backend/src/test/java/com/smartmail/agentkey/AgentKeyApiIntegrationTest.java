package com.smartmail.agentkey;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:agent-key-api;MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1",
        "smartmail.attachment.storage-root=${java.io.tmpdir}/smartmail-agent-key-api",
        "smartmail.provider-sync-delay-ms=3600000"
})
@AutoConfigureMockMvc
class AgentKeyApiIntegrationTest {

    private static final String INTERNAL_TOKEN = "smartmail-internal-dev-token";

    @Autowired
    MockMvc http;
    @Autowired
    ObjectMapper json;
    @Autowired
    JdbcTemplate jdbc;

    @Test
    void mailboxScopedKeysReadOnlyAuditAndRevocation() throws Exception {
        String ownerToken = login("demo@smartmail.local");
        String otherToken = login("teacher@smartmail.local");
        // The legacy built-in Agent API must keep working for session users and must not
        // accept mailbox-scoped smk_ Keys after the external API moved to its own prefix.
        http.perform(get("/api/v1/agent/health").header("Authorization", ownerToken))
                .andExpect(status().isOk());
        long ownerId = userId("demo@smartmail.local");
        long otherId = userId("teacher@smartmail.local");

        long mailboxA = account(ownerId, "agent-a@example.test");
        long mailboxB = account(ownerId, "agent-b@example.test");
        long mailboxOther = account(otherId, "teacher-box@example.test");

        long mailA = message(ownerId, "Agent A mail", "first body");
        long mailB = message(ownerId, "Agent B mail", "second body");
        long mailOther = message(otherId, "Teacher mail", "private body");
        long itemA = item(ownerId, mailA, mailboxA, "agent-a@example.test");
        long mailA2 = message(ownerId, "Agent A second page", "second page body");
        long itemA2 = item(ownerId, mailA2, mailboxA, "agent-a@example.test");
        long mailDeleted = message(ownerId, "Deleted mail", "deleted body");
        itemDeleted(ownerId, mailDeleted, mailboxA, "agent-a@example.test");
        long itemB = item(ownerId, mailB, mailboxB, "agent-b@example.test");
        long itemOther = item(otherId, mailOther, mailboxOther, "teacher-box@example.test");
        long mailLocal = message(ownerId, "Local mail", "local body");
        long itemLocal = itemWithoutAccount(ownerId, mailLocal);
        long attachmentB = attachment(mailB);
        Path attachmentAFile = Files.createTempFile("smail-agent-a-", ".txt");
        Files.writeString(attachmentAFile, "agent attachment");
        long attachmentA = attachment(mailA, attachmentAFile.toString());

        // The same mailbox can hold several Keys with different permission combinations.
        MvcResult firstIssue = http.perform(post("/api/v1/mailboxes/ACCOUNT/" + mailboxA + "/agent-keys")
                        .header("Authorization", ownerToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsBytes(Map.of(
                                "name", "approval reader",
                                "readAllowed", true,
                                "sendPolicy", "APPROVAL_REQUIRED"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.key", containsString("smk_")))
                .andExpect(jsonPath("$.data.agentKey.permissions.requiresApproval").value(true))
                .andReturn();
        JsonNode first = json.readTree(firstIssue.getResponse().getContentAsString()).path("data");
        String firstRaw = first.path("key").asText();
        long firstKeyId = first.path("agentKey").path("keyId").asLong();
        assertThat(jdbc.queryForObject("SELECT key_hash FROM agent_api_key WHERE id=?", String.class, firstKeyId))
                .hasSize(64)
                .doesNotContain(firstRaw);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM agent_api_key WHERE key_hash=?", Integer.class, firstRaw))
                .isZero();
        http.perform(get("/api/v1/agent/health").header("X-SMail-Key", firstRaw))
                .andExpect(status().isUnauthorized());

        MvcResult secondIssue = http.perform(post("/api/v1/mailboxes/ACCOUNT/" + mailboxA + "/agent-keys")
                        .header("Authorization", ownerToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsBytes(Map.of(
                                "name", "direct sender",
                                "readAllowed", true,
                                "sendPolicy", "ALLOWED"))))
                .andExpect(status().isOk())
                .andReturn();
        JsonNode second = json.readTree(secondIssue.getResponse().getContentAsString()).path("data");
        String secondRaw = second.path("key").asText();
        long secondKeyId = second.path("agentKey").path("keyId").asLong();

        MvcResult thirdIssue = http.perform(post("/api/v1/mailboxes/ACCOUNT/" + mailboxA + "/agent-keys")
                        .header("Authorization", ownerToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsBytes(Map.of(
                                "name", "send only",
                                "readAllowed", false,
                                "sendPolicy", "FORBIDDEN"))))
                .andExpect(status().isOk())
                .andReturn();
        String thirdRaw = json.readTree(thirdIssue.getResponse().getContentAsString())
                .path("data").path("key").asText();

        http.perform(get("/api/v1/mailboxes/ACCOUNT/" + mailboxA + "/agent-keys")
                        .header("Authorization", ownerToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.length()").value(3))
                .andExpect(jsonPath("$.data[0].key").doesNotExist())
                .andExpect(jsonPath("$.data[0].keyPrefix").isNotEmpty());

        http.perform(get("/api/v1/mailboxes/ACCOUNT/" + mailboxA + "/agent-keys")
                        .header("Authorization", otherToken))
                .andExpect(status().isNotFound());
        http.perform(post("/api/v1/mailboxes/ACCOUNT/" + mailboxA + "/agent-keys")
                        .header("Authorization", otherToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"intruder\",\"readAllowed\":true,\"sendPolicy\":\"ALLOWED\"}"))
                .andExpect(status().isNotFound());

        // Self introspection exposes identity and permissions but never raw Key material.
        http.perform(get("/api/v1/agent-api/key").header("X-SMail-Key", firstRaw))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.keyId").value((int) firstKeyId))
                .andExpect(jsonPath("$.data.mailbox.id").value((int) mailboxA))
                .andExpect(jsonPath("$.data.mailbox.address").value("agent-a@example.test"))
                .andExpect(jsonPath("$.data.permissions.read").value(true))
                .andExpect(jsonPath("$.data.permissions.sendPolicy").value("APPROVAL_REQUIRED"))
                .andExpect(jsonPath("$.data.key").doesNotExist());

        // A Key without read permission can introspect itself but cannot read mail.
        http.perform(get("/api/v1/agent-api/key").header("X-SMail-Key", thirdRaw))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.permissions.read").value(false));
        http.perform(get("/api/v1/agent-api/mailboxes/ACCOUNT/" + mailboxA + "/messages")
                        .header("X-SMail-Key", thirdRaw))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.message").value("该 Agent Key 未被授予读取权限"));

        // Read scope follows the Key mailbox; another mailbox is denied and audited.
        http.perform(get("/api/v1/agent-api/mailboxes/ACCOUNT/" + mailboxA + "/messages")
                        .header("Authorization", "Bearer " + firstRaw))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.total").value(2))
                .andExpect(jsonPath("$.data.records.length()").value(2))
                .andExpect(jsonPath("$.data.records[0].accountId").value((int) mailboxA));
        http.perform(get("/api/v1/agent-api/mailboxes/ACCOUNT/" + mailboxA + "/messages")
                        .param("page", "2")
                        .param("pageSize", "1")
                        .header("X-SMail-Key", firstRaw))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.total").value(2))
                .andExpect(jsonPath("$.data.records.length()").value(1));
        http.perform(get("/api/v1/agent-api/mailboxes/ACCOUNT/" + mailboxB + "/messages")
                        .header("X-SMail-Key", firstRaw))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value(403));
        http.perform(get("/api/v1/agent-api/mailboxes/ACCOUNT/" + mailboxA + "/messages")
                        .header("X-SMail-Key", firstRaw))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.records[0].read").value(false));

        // Detail and attachment lookups are scoped to the same mailbox and same user.
        http.perform(get("/api/v1/agent-api/mailboxes/ACCOUNT/" + mailboxA + "/messages/" + itemA)
                        .header("X-SMail-Key", firstRaw))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.subject").value("Agent A mail"))
                .andExpect(jsonPath("$.data.read").value(false))
                .andExpect(jsonPath("$.data.attachments[0].downloadUrl", containsString(
                        "/api/v1/agent-api/mailboxes/ACCOUNT/" + mailboxA + "/attachments/" + attachmentA)));
        http.perform(get("/api/v1/agent-api/mailboxes/ACCOUNT/" + mailboxA + "/attachments/" + attachmentA)
                        .header("X-SMail-Key", firstRaw))
                .andExpect(status().isOk())
                .andExpect(content().string("agent attachment"));
        http.perform(get("/api/v1/agent-api/mailboxes/ACCOUNT/" + mailboxA + "/messages/" + itemB)
                        .header("X-SMail-Key", firstRaw))
                .andExpect(status().isNotFound());
        http.perform(get("/api/v1/agent-api/mailboxes/ACCOUNT/" + mailboxA + "/messages/" + itemOther)
                        .header("X-SMail-Key", firstRaw))
                .andExpect(status().isNotFound());
        http.perform(get("/api/v1/agent-api/mailboxes/ACCOUNT/" + mailboxB + "/attachments/" + attachmentB)
                        .header("X-SMail-Key", firstRaw))
                .andExpect(status().isForbidden());
        http.perform(get("/api/v1/agent-api/mailboxes/ACCOUNT/" + mailboxA + "/attachments/" + attachmentB)
                        .header("X-SMail-Key", firstRaw))
                .andExpect(status().isNotFound());

        // Search stays inside the same mailbox.
        http.perform(get("/api/v1/agent-api/mailboxes/ACCOUNT/" + mailboxA + "/search")
                        .param("keyword", "first")
                        .header("X-SMail-Key", firstRaw))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.total").value(1))
                .andExpect(jsonPath("$.data.records[0].itemId").value((int) itemA));

        jdbc.update("UPDATE mailbox_item SET star_flag=TRUE WHERE id=?", itemA2);
        http.perform(get("/api/v1/agent-api/mailboxes/ACCOUNT/" + mailboxA + "/search")
                        .param("starred", "false")
                        .header("X-SMail-Key", firstRaw))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.total").value(1))
                .andExpect(jsonPath("$.data.records[0].itemId").value((int) itemA));
        http.perform(get("/api/v1/agent-api/mailboxes/ACCOUNT/" + mailboxA + "/search")
                        .param("starred", "true")
                        .header("X-SMail-Key", firstRaw))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.total").value(1))
                .andExpect(jsonPath("$.data.records[0].itemId").value((int) itemA2));

        // Reads never mark mail as read; the existing explicit workspace read path still works.
        assertThat(readFlag(itemA)).isFalse();
        assertThat(readFlag(itemB)).isFalse();
        http.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders
                        .patch("/api/v1/mailbox/items/" + itemLocal + "/read")
                        .header("Authorization", ownerToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"read\":true}"))
                .andExpect(status().isOk());
        assertThat(readFlag(itemLocal)).isTrue();
        assertThat(readFlag(itemA)).isFalse();

        // Revoking one Key does not affect another Key of the same mailbox.
        http.perform(delete("/api/v1/mailboxes/ACCOUNT/" + mailboxA + "/agent-keys/" + firstKeyId)
                        .header("Authorization", ownerToken))
                .andExpect(status().isOk());
        http.perform(get("/api/v1/agent-api/key").header("X-SMail-Key", firstRaw))
                .andExpect(status().isUnauthorized());
        http.perform(get("/api/v1/agent-api/key").header("X-SMail-Key", secondRaw))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.permissions.canSendDirectly").value(true));

        // Internal endpoints reject missing/wrong tokens and audit the attempt.
        http.perform(post("/internal/v1/agent-keys/verify")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsBytes(Map.of("key", secondRaw))))
                .andExpect(status().isForbidden());
        http.perform(post("/internal/v1/agent-keys/verify")
                        .header("X-Internal-Token", "wrong-token")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsBytes(Map.of("key", secondRaw))))
                .andExpect(status().isForbidden());
        http.perform(post("/internal/v1/mailboxes/ACCOUNT/" + mailboxA + "/agent-keys/revoke-all")
                        .header("X-Internal-Token", "wrong-token")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"reason\":\"should not run\"}"))
                .andExpect(status().isForbidden());
        http.perform(post("/internal/v1/mailboxes/ACCOUNT/not-a-number/agent-keys/revoke-all")
                        .header("X-Internal-Token", INTERNAL_TOKEN)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"reason\":\"bad id\"}"))
                .andExpect(status().isBadRequest());
        assertThat(jdbc.queryForObject("""
                SELECT COUNT(*) FROM agent_access_audit
                WHERE action='KEY_REVOKE_ALL' AND decision='DENY' AND reason='INVALID_MAILBOX_REF'
                """, Integer.class)).isGreaterThanOrEqualTo(1);

        // Internal approval verification sees mailbox identity, read and send policy.
        http.perform(post("/internal/v1/agent-keys/verify")
                        .header("X-Internal-Token", INTERNAL_TOKEN)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsBytes(Map.of("key", secondRaw))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.valid").value(true))
                .andExpect(jsonPath("$.data.key.mailbox.id").value((int) mailboxA))
                .andExpect(jsonPath("$.data.key.permissions.read").value(true))
                .andExpect(jsonPath("$.data.key.permissions.sendPolicy").value("ALLOWED"))
                .andExpect(jsonPath("$.data.key.permissions.canSendDirectly").value(true));
        http.perform(post("/internal/v1/agent-keys/verify")
                        .header("X-Internal-Token", INTERNAL_TOKEN)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsBytes(Map.of("key", firstRaw))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.valid").value(false))
                .andExpect(jsonPath("$.data.reason").value("KEY_REVOKED"));

        // Integration lead revokes every Key by mailbox internal ID.
        http.perform(post("/internal/v1/mailboxes/ACCOUNT/" + mailboxA + "/agent-keys/revoke-all")
                        .header("X-Internal-Token", INTERNAL_TOKEN)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"reason\":\"native mailbox deleted\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.revoked").value(2));
        http.perform(post("/internal/v1/mailboxes/ACCOUNT/" + mailboxA + "/agent-keys/revoke-all")
                        .header("X-Internal-Token", INTERNAL_TOKEN)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"reason\":\"second call\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.revoked").value(0));
        http.perform(get("/api/v1/agent-api/key").header("X-SMail-Key", secondRaw))
                .andExpect(status().isUnauthorized());
        http.perform(post("/internal/v1/agent-keys/verify")
                        .header("X-Internal-Token", INTERNAL_TOKEN)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsBytes(Map.of("key", secondRaw))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.valid").value(false))
                .andExpect(jsonPath("$.data.reason").value("KEY_REVOKED"));

        // Unknown and short malformed Keys are rejected and audited without storing the candidate.
        String shortKey = "smk_abc";
        http.perform(get("/api/v1/agent-api/key").header("X-SMail-Key", shortKey))
                .andExpect(status().isUnauthorized());
        assertThat(auditRowsContaining(shortKey)).isZero();
        String bogus = "smk_this-key-does-not-exist";
        http.perform(get("/api/v1/agent-api/key").header("X-SMail-Key", bogus))
                .andExpect(status().isUnauthorized());
        assertThat(jdbc.queryForObject("""
                SELECT COUNT(*) FROM agent_access_audit
                WHERE decision='DENY' AND action='AUTHENTICATE'
                """, Integer.class)).isGreaterThanOrEqualTo(2);
        assertThat(jdbc.queryForObject("""
                SELECT COUNT(*) FROM agent_access_audit
                WHERE decision='DENY' AND action='READ_LIST' AND reason='MAILBOX_MISMATCH'
                """, Integer.class)).isGreaterThanOrEqualTo(1);
        assertThat(jdbc.queryForObject("""
                SELECT COUNT(*) FROM agent_access_audit
                WHERE decision='DENY' AND action='READ_LIST' AND reason='READ_FORBIDDEN'
                """, Integer.class)).isGreaterThanOrEqualTo(1);
        assertThat(jdbc.queryForObject("""
                SELECT COUNT(*) FROM agent_access_audit
                WHERE decision='ALLOW' AND action IN ('READ_LIST','READ_DETAIL','READ_SEARCH','KEY_VERIFY')
                """, Integer.class)).isGreaterThanOrEqualTo(4);
        assertThat(auditRowsContaining(firstRaw)).isZero();
        assertThat(auditRowsContaining(secondRaw)).isZero();
        assertThat(auditRowsContaining(thirdRaw)).isZero();
        assertThat(jdbc.queryForObject("""
                SELECT COUNT(*) FROM agent_access_audit WHERE mailbox_id=? AND decision='DENY'
                """, Integer.class, mailboxB)).isGreaterThanOrEqualTo(1);
        assertThat(jdbc.queryForObject("""
                SELECT COUNT(*) FROM agent_access_audit
                WHERE action='READ_LIST' AND decision='ALLOW' AND key_id=? AND mailbox_id=?
                """, Integer.class, firstKeyId, mailboxA)).isGreaterThanOrEqualTo(1);
        assertThat(jdbc.queryForObject("""
                SELECT COUNT(*) FROM agent_access_audit
                WHERE action IN ('KEY_ISSUE','KEY_LIST','KEY_REVOKE') AND decision='ALLOW'
                """, Integer.class)).isGreaterThanOrEqualTo(3);
        assertThat(jdbc.queryForObject("""
                SELECT COUNT(*) FROM agent_access_audit
                WHERE decision='DENY' AND reason='INVALID_INTERNAL_TOKEN'
                """, Integer.class)).isGreaterThanOrEqualTo(3);
        assertThat(firstRaw).isNotEqualTo(secondRaw);

        // A Key issued for one mailbox cannot be used through another mailbox path.
        assertThat(mailboxA).isNotEqualTo(mailboxB);
        assertThat(mailboxOther).isNotEqualTo(mailboxA);
    }

    private String login(String email) throws Exception {
        MvcResult result = http.perform(post("/api/v1/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsBytes(Map.of("email", email, "password", "Password123!"))))
                .andExpect(status().isOk())
                .andReturn();
        return "Bearer " + json.readTree(result.getResponse().getContentAsString())
                .path("data").path("token").asText();
    }

    private long userId(String email) {
        return jdbc.queryForObject("SELECT id FROM sys_user WHERE email = ?", Long.class, email);
    }

    private long account(long userId, String email) {
        jdbc.update("INSERT INTO mail_account(user_id, provider, email) VALUES(?, 'PROJECT', ?)", userId, email);
        return jdbc.queryForObject("SELECT id FROM mail_account WHERE user_id=? AND email=?", Long.class, userId, email);
    }

    private long message(long senderId, String subject, String body) {
        String messageNo = "SM-AGENT-" + System.nanoTime();
        jdbc.update("""
                INSERT INTO mail_message(message_no, sender_id, sender_email, subject, content_text,
                                         has_attachment, sent_at, created_at)
                VALUES(?, ?, ?, ?, ?, FALSE, CURRENT_TIMESTAMP, CURRENT_TIMESTAMP)
                """, messageNo, senderId, "sender@example.test", subject, body);
        return jdbc.queryForObject("SELECT id FROM mail_message WHERE message_no=?", Long.class, messageNo);
    }

    private long item(long userId, long mailId, long accountId, String accountEmail) {
        jdbc.update("""
                INSERT INTO mailbox_item(user_id, mail_id, folder, account_id, account_email,
                                         read_flag, star_flag, deleted_flag, priority, received_at, updated_at)
                VALUES(?, ?, 'INBOX', ?, ?, FALSE, FALSE, FALSE, 'NORMAL', CURRENT_TIMESTAMP, CURRENT_TIMESTAMP)
                """, userId, mailId, accountId, accountEmail);
        return jdbc.queryForObject("SELECT id FROM mailbox_item WHERE mail_id=? AND user_id=?", Long.class, mailId, userId);
    }

    private long itemWithoutAccount(long userId, long mailId) {
        jdbc.update("""
                INSERT INTO mailbox_item(user_id, mail_id, folder, read_flag, star_flag, deleted_flag,
                                         priority, received_at, updated_at)
                VALUES(?, ?, 'INBOX', FALSE, FALSE, FALSE, 'NORMAL', CURRENT_TIMESTAMP, CURRENT_TIMESTAMP)
                """, userId, mailId);
        return jdbc.queryForObject("SELECT id FROM mailbox_item WHERE mail_id=? AND user_id=?", Long.class, mailId, userId);
    }

    private void itemDeleted(long userId, long mailId, long accountId, String accountEmail) {
        jdbc.update("""
                INSERT INTO mailbox_item(user_id, mail_id, folder, account_id, account_email,
                                         read_flag, star_flag, deleted_flag, priority, received_at, updated_at)
                VALUES(?, ?, 'INBOX', ?, ?, FALSE, FALSE, TRUE, 'NORMAL', CURRENT_TIMESTAMP, CURRENT_TIMESTAMP)
                """, userId, mailId, accountId, accountEmail);
    }

    private long attachment(long mailId) {
        return attachment(mailId, "/tmp/does-not-exist-b.txt");
    }

    private long attachment(long mailId, String storagePath) {
        jdbc.update("""
                INSERT INTO mail_attachment(mail_id, uploader_id, original_name, storage_path, mime_type,
                                            file_size, sha256, created_at)
                VALUES(?, 1, 'b.txt', ?, 'text/plain', 1, 'x', CURRENT_TIMESTAMP)
                """, mailId, storagePath);
        return jdbc.queryForObject("SELECT id FROM mail_attachment WHERE mail_id=?", Long.class, mailId);
    }

    private int auditRowsContaining(String rawKey) {
        return jdbc.queryForObject("""
                SELECT COUNT(*) FROM agent_access_audit
                WHERE principal LIKE ? OR resource LIKE ? OR reason LIKE ?
                """, Integer.class, "%" + rawKey + "%", "%" + rawKey + "%", "%" + rawKey + "%");
    }

    private boolean readFlag(long itemId) {
        return Boolean.TRUE.equals(jdbc.queryForObject(
                "SELECT read_flag FROM mailbox_item WHERE id=?", Boolean.class, itemId));
    }
}
