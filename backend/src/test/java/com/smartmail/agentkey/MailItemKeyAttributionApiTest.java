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

import java.sql.Timestamp;
import java.time.LocalDateTime;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 邮件头 Key 归因接口的允许、拒绝排除、隔离与发信前缀冲突测试。
 * 只使用真实 audit 与发信记录，不依赖任何 Bot→Key 关系。
 */
@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:mail-item-attribution;MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1",
        "smartmail.attachment.storage-root=${java.io.tmpdir}/smartmail-item-attribution",
        "smartmail.provider-sync-delay-ms=3600000"
})
@AutoConfigureMockMvc
class MailItemKeyAttributionApiTest {

    @Autowired
    MockMvc http;
    @Autowired
    ObjectMapper json;
    @Autowired
    JdbcTemplate jdbc;

    @Test
    void attributesAllowedReadsAndExactSendsWithoutLeakingKeysOrAccounts() throws Exception {
        String ownerToken = login("demo@smartmail.local");
        String otherToken = login("teacher@smartmail.local");
        long ownerId = userId("demo@smartmail.local");
        long otherId = userId("teacher@smartmail.local");

        long accountA = account(ownerId, "attribution-a@example.test");
        long accountB = account(ownerId, "attribution-b@example.test");
        long accountOther = account(otherId, "attribution-other@example.test");

        long mailA = message(ownerId, "Attribution A", "first body");
        long itemA = item(ownerId, mailA, accountA, "attribution-a@example.test", "INBOX");
        long mailA2 = message(ownerId, "Attribution A second", "second body");
        long itemA2 = item(ownerId, mailA2, accountA, "attribution-a@example.test", "INBOX");
        long mailB = message(ownerId, "Attribution B", "b body");
        long itemB = item(ownerId, mailB, accountB, "attribution-b@example.test", "INBOX");
        long mailOther = message(otherId, "Other owner", "other body");
        long itemOther = item(otherId, mailOther, accountOther, "attribution-other@example.test", "INBOX");
        long mailNoAccount = message(ownerId, "No account item", "local body");
        long itemNoAccount = itemWithoutAccount(ownerId, mailNoAccount);

        IssuedKey readonly = issueKey(ownerToken, accountA, "reader", true);
        String readonlyRaw = readonly.raw();
        IssuedKey noRead = issueKey(ownerToken, accountA, "no-read", false);
        String noReadRaw = noRead.raw();

        // 真实读取：允许一次详情读取、拒绝一次无读取权限的详情读取。
        http.perform(get("/api/v1/agent-api/mailboxes/ACCOUNT/" + accountA + "/messages/" + itemA)
                        .header("X-SMail-Key", readonlyRaw))
                .andExpect(status().isOk());
        http.perform(get("/api/v1/agent-api/mailboxes/ACCOUNT/" + accountA + "/messages/" + itemA)
                        .header("X-SMail-Key", noReadRaw))
                .andExpect(status().isForbidden());
        http.perform(get("/api/v1/agent-api/mailboxes/ACCOUNT/" + accountA + "/messages/" + itemA2)
                        .header("X-SMail-Key", readonlyRaw))
                .andExpect(status().isOk());
        // 跨邮箱读取被拒绝，审计归属到被请求的邮箱与 Key 所属用户。
        http.perform(get("/api/v1/agent-api/mailboxes/ACCOUNT/" + accountOther + "/messages/" + itemOther)
                        .header("X-SMail-Key", readonlyRaw))
                .andExpect(status().isForbidden());

        insertAudit(ownerId, accountB, "mailbox:ACCOUNT:" + accountB + "/item:" + itemA,
                "ALLOW", "key:smk_decoy99999999/decoy");
        insertAudit(ownerId, accountA, "mailbox:ACCOUNT:" + accountA + "/item:" + itemA + "9",
                "ALLOW", "key:smk_decoy99999999/decoy");

        // 详情归因只包含 ALLOW；无读取权限的 DENY 已写入审计，但不进入详情头部。
        assertThat(jdbc.queryForObject("""
                SELECT COUNT(*) FROM agent_access_audit
                WHERE user_id=? AND mailbox_id=? AND action='READ_DETAIL' AND decision='DENY'
                """, Integer.class, ownerId, accountA)).isGreaterThanOrEqualTo(1);

        JsonNode itemAttribution = attribution(ownerToken, itemA);
        assertThat(itemAttribution.path("itemId").asLong()).isEqualTo(itemA);
        assertThat(itemAttribution.path("accountId").asLong()).isEqualTo(accountA);
        JsonNode readEntries = itemAttribution.path("entries");
        assertThat(readEntries.isArray()).isTrue();
        assertThat(readEntries.size()).isEqualTo(1);

        JsonNode readEntry = readEntries.get(0);
        assertThat(readEntry.path("operation").asText()).isEqualTo("READ_DETAIL");
        assertThat(readEntry.path("maskedKey").asText()).startsWith("smk_").endsWith("...");
        assertThat(readEntry.path("maskedKey").asText()).isNotEqualTo(readonlyRaw);
        assertThat(readEntry.has("reason")).isFalse();
        assertThat(readEntry.has("decision")).isFalse();
        assertThat(readEntry.has("keyName")).isFalse();
        // 历史 Key 没有 Bot 绑定时不猜测归属。
        assertThat(readEntry.path("bot").isNull()).isTrue();
        assertThat(readEntry.has("bot")).isTrue();
        assertThat(readEntry.has("botId")).isFalse();

        // 确切 item：itemA 不包含 itemA2 或 decoy resource 的审计。
        assertThat(itemAttribution.toString()).doesNotContain(readonlyRaw).doesNotContain(noReadRaw);
        JsonNode secondAttribution = attribution(ownerToken, itemA2);
        assertThat(secondAttribution.path("entries").size()).isEqualTo(1);
        assertThat(secondAttribution.path("entries").get(0).path("operation").asText()).isEqualTo("READ_DETAIL");

        // 没有事件：同一账号下另一封邮件和没有账号归属的本地条目都返回空列表。
        assertThat(attribution(ownerToken, itemB).path("entries").size()).isZero();
        JsonNode localAttribution = attribution(ownerToken, itemNoAccount);
        assertThat(localAttribution.path("entries").size()).isZero();
        assertThat(localAttribution.path("accountId").isNull()).isTrue();

        // 隔离：其他账号不能读取，且本次 Key 越权读取其他账号的拒绝记录不出现在其邮箱。
        http.perform(get("/api/v1/mailbox/items/" + itemA + "/key-attribution")
                        .header("Authorization", otherToken))
                .andExpect(status().isNotFound());
        http.perform(get("/api/v1/mailbox/items/" + itemOther + "/key-attribution")
                        .header("Authorization", ownerToken))
                .andExpect(status().isNotFound());
        http.perform(get("/api/v1/mailbox/items/" + itemOther + "/key-attribution")
                        .header("Authorization", otherToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.entries.length()").value(0));
        http.perform(get("/api/v1/mailbox/items/" + itemA + "/key-attribution"))
                .andExpect(status().isUnauthorized());

        // 发信归因：只按当前用户 + 邮箱 + 提交结果 mailId 完全匹配。
        long mailSent = message(ownerId, "Sent by agent", "sent body");
        long itemSent = item(ownerId, mailSent, accountA, "attribution-a@example.test", "SENT");
        LocalDateTime now = LocalDateTime.now();
        String submittedJson = submittedJson(mailSent);
        insertSubmittedSend(ownerId, accountA, readonly.keyId(), mailSent,
                submittedJson, now.minusDays(1));
        long mailSentUnrelated = message(ownerId, "Unrelated sent", "sent body");
        insertSubmittedSend(ownerId, accountA, readonly.keyId(), mailSentUnrelated,
                submittedJson(mailSentUnrelated), now.minusHours(2));

        // 前缀冲突回归：真实 mailId=13 对应 13000... 等同前缀记录。旧实现先 LIKE 再
        // LIMIT 20，55 条更新的同前缀记录会把最早的真实命中挤出首批；分批精确扫描仍应命中。
        for (int i = 0; i < 55; i++) {
            long collidingMailId = Long.parseLong(mailSent + String.format("%03d", i));
            insertSubmittedSend(ownerId, accountA, readonly.keyId(), collidingMailId,
                    submittedJson(collidingMailId), now.plusSeconds(i + 1));
        }
        // 其他账号的发信记录即使 mailId 相同也不能出现在当前用户的归因里。
        insertSubmittedSendRaw(otherId, accountOther, "999999", mailSent,
                submittedJson, now.plusMinutes(5));

        JsonNode sentAttribution = attribution(ownerToken, itemSent);
        JsonNode sentEntries = sentAttribution.path("entries");
        assertThat(sentEntries.size()).isEqualTo(1);
        JsonNode sentEntry = sentEntries.get(0);
        assertThat(sentEntry.path("operation").asText()).isEqualTo("SEND");
        assertThat(sentEntry.path("maskedKey").asText()).startsWith("smk_").endsWith("...");
        assertThat(sentEntry.has("reason")).isFalse();
        assertThat(sentEntry.has("decision")).isFalse();
        assertThat(sentEntry.has("keyName")).isFalse();
        assertThat(sentEntry.path("bot").isNull()).isTrue();
        assertThat(sentEntry.has("bot")).isTrue();
        assertThat(sentEntry.has("botId")).isFalse();
        assertThat(sentAttribution.toString()).doesNotContain(readonlyRaw);

        http.perform(get("/api/v1/mailbox/items/" + itemSent + "/key-attribution")
                        .header("Authorization", otherToken))
                .andExpect(status().isNotFound());
    }

    private String submittedJson(long mailId) {
        return "{\"status\":\"SUBMITTED\",\"mailId\":" + mailId
                + ",\"messageNo\":\"SM-" + mailId + "\",\"submitted\":[],\"error\":null}";
    }

    private JsonNode attribution(String token, long itemId) throws Exception {
        MvcResult result = http.perform(get("/api/v1/mailbox/items/" + itemId + "/key-attribution")
                        .header("Authorization", token))
                .andExpect(status().isOk())
                .andReturn();
        assertThat(result.getResponse().getContentType()).contains("application/json");
        return json.readTree(result.getResponse().getContentAsString()).path("data");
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

    private IssuedKey issueKey(String token, long mailboxId, String name, boolean readAllowed) throws Exception {
        MvcResult result = http.perform(post("/api/v1/mailboxes/ACCOUNT/" + mailboxId + "/agent-keys")
                        .header("Authorization", token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsBytes(Map.of(
                                "name", name,
                                "readAllowed", readAllowed,
                                "sendPolicy", "FORBIDDEN"))))
                .andExpect(status().isOk())
                .andReturn();
        JsonNode data = json.readTree(result.getResponse().getContentAsString()).path("data");
        return new IssuedKey(data.path("agentKey").path("keyId").asLong(), data.path("key").asText());
    }

    private record IssuedKey(long keyId, String raw) {
    }

    private long message(long senderId, String subject, String body) {
        String messageNo = "SM-ATTR-" + System.nanoTime();
        jdbc.update("""
                INSERT INTO mail_message(message_no, sender_id, sender_email, subject, content_text,
                                         has_attachment, sent_at, created_at)
                VALUES(?, ?, ?, ?, ?, FALSE, CURRENT_TIMESTAMP, CURRENT_TIMESTAMP)
                """, messageNo, senderId, "sender@example.test", subject, body);
        return jdbc.queryForObject("SELECT id FROM mail_message WHERE message_no=?", Long.class, messageNo);
    }

    private long item(long userId, long mailId, long accountId, String accountEmail, String folder) {
        jdbc.update("""
                INSERT INTO mailbox_item(user_id, mail_id, folder, account_id, account_email,
                                         read_flag, star_flag, deleted_flag, priority, received_at, updated_at)
                VALUES(?, ?, ?, ?, ?, FALSE, FALSE, FALSE, 'NORMAL', CURRENT_TIMESTAMP, CURRENT_TIMESTAMP)
                """, userId, mailId, folder, accountId, accountEmail);
        return jdbc.queryForObject("SELECT id FROM mailbox_item WHERE mail_id=? AND user_id=?",
                Long.class, mailId, userId);
    }

    private long itemWithoutAccount(long userId, long mailId) {
        jdbc.update("""
                INSERT INTO mailbox_item(user_id, mail_id, folder, read_flag, star_flag, deleted_flag,
                                         priority, received_at, updated_at)
                VALUES(?, ?, 'INBOX', FALSE, FALSE, FALSE, 'NORMAL', CURRENT_TIMESTAMP, CURRENT_TIMESTAMP)
                """, userId, mailId);
        return jdbc.queryForObject("SELECT id FROM mailbox_item WHERE mail_id=? AND user_id=?",
                Long.class, mailId, userId);
    }

    private void insertAudit(long userId, long mailboxId, String resource, String decision, String principal) {
        jdbc.update("""
                INSERT INTO agent_access_audit(key_id, user_id, mailbox_type, mailbox_id, principal,
                                               action, resource, decision, created_at)
                VALUES(NULL, ?, 'ACCOUNT', ?, ?, 'READ_DETAIL', ?, ?, CURRENT_TIMESTAMP)
                """, userId, mailboxId, principal, resource, decision);
    }

    private void insertSubmittedSend(long userId, long mailboxId, long keyId, long mailId,
                                     String resultJson, LocalDateTime when) {
        insertSubmittedSendRaw(userId, mailboxId, String.valueOf(keyId), mailId, resultJson, when);
    }

    private void insertSubmittedSendRaw(long userId, long mailboxId, String keyId, long mailId,
                                        String resultJson, LocalDateTime when) {
        Timestamp timestamp = Timestamp.valueOf(when);
        jdbc.update("""
                INSERT INTO agent_send_request(request_id, user_id, mailbox_id, mailbox_kind, mailbox_email,
                                               key_id, send_policy, payload_hash, recipients_json, subject,
                                               content_text, attachment_count, status, result_json, attempts,
                                               version, created_at, updated_at, submitted_at, completed_at)
                VALUES(?, ?, ?, 'CONNECTED', 'attribution-a@example.test', ?, 'DIRECT', ?, ?, ?, 'body', 0,
                       'SUBMITTED', ?, 1, 1, ?, ?, ?, ?)
                """, "asr_attr_" + UUID.randomUUID().toString().replace("-", ""), userId, mailboxId, keyId,
                "0".repeat(64), "{\"to\":[\"x@example.test\"],\"cc\":[],\"bcc\":[]}",
                "subject-" + mailId, resultJson, timestamp, timestamp, timestamp, timestamp);
    }
}
