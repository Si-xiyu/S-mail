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
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 归因降级与绑定时间回归：历史 null/非法/已删除 Key、跨用户或跨邮箱 Key、
 * 绑定之前发生的事件都必须安全回退为外部 Key，不能抛 500 或猜测 Bot。
 */
@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:agent-key-attribution-degradation;MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1",
        "smartmail.attachment.storage-root=${java.io.tmpdir}/smartmail-key-attribution-degradation",
        "smartmail.provider-sync-delay-ms=3600000",
        "smartmail.agent-keys.stub.enabled=false"
})
@AutoConfigureMockMvc
class AgentKeyAttributionDegradationTest {

    @Autowired
    MockMvc http;
    @Autowired
    ObjectMapper json;
    @Autowired
    JdbcTemplate jdbc;

    @Test
    void degradesSafelyForOldForeignAndPreBindingEvents() throws Exception {
        String ownerToken = login("demo@smartmail.local");
        String otherToken = login("teacher@smartmail.local");
        long ownerId = userId("demo@smartmail.local");
        long otherId = userId("teacher@smartmail.local");
        long accountA = account(ownerId, "degrade-a@example.test");
        long accountB = account(ownerId, "degrade-b@example.test");
        long accountOther = account(otherId, "degrade-other@example.test");

        IssuedKey bound = issueKey(ownerToken, accountA, "bound", "builtin-assistant");
        IssuedKey otherMailbox = issueKey(ownerToken, accountB, "other-mailbox", "builtin-assistant");
        IssuedKey otherUser = issueKey(otherToken, accountOther, "other-user", "builtin-assistant");
        LocalDateTime boundAt = jdbc.queryForObject(
                "SELECT bound_at FROM agent_key_bot_binding WHERE key_id=?", LocalDateTime.class, bound.keyId());

        long itemOld = itemWithAudit(ownerId, accountA, null, null, LocalDateTime.now().minusMinutes(1));
        assertThat(attribution(ownerToken, itemOld).path("entries").size()).isEqualTo(1);
        assertThat(attribution(ownerToken, itemOld).path("entries").get(0).path("bot").isNull()).isTrue();
        assertThat(attribution(ownerToken, itemOld).path("entries").get(0).path("maskedKey").isNull()).isTrue();

        // 审计行声称的 Key 属于其他用户或其他邮箱时，不采纳该 Key 的 Bot 绑定。
        long itemForeignUser = itemWithAudit(ownerId, accountA, otherUser.keyId(),
                "key:smk_foreignuser1/foreign", LocalDateTime.now().minusMinutes(1));
        assertThat(attribution(ownerToken, itemForeignUser).path("entries").get(0).path("bot").isNull()).isTrue();

        long itemForeignMailbox = itemWithAudit(ownerId, accountA, otherMailbox.keyId(),
                "key:smk_foreignbox01/foreign", LocalDateTime.now().minusMinutes(1));
        assertThat(attribution(ownerToken, itemForeignMailbox).path("entries").get(0).path("bot").isNull()).isTrue();

        // 事件早于绑定时间时不展示 Bot；绑定之后才展示。
        long itemBeforeBinding = itemWithAudit(ownerId, accountA, bound.keyId(), null, boundAt.minusHours(1));
        assertThat(attribution(ownerToken, itemBeforeBinding).path("entries").get(0).path("bot").isNull()).isTrue();

        long itemAfterBinding = itemWithAudit(ownerId, accountA, bound.keyId(), null, boundAt.plusSeconds(1));
        assertThat(attribution(ownerToken, itemAfterBinding).path("entries").get(0)
                .path("bot").path("botId").asText()).isEqualTo("builtin-assistant");

        // 非数字或已删除的 Key 只在发信记录里留下 key_id，必须安全降级为无标识外部 Key。
        long mailBad = message(ownerId, "Bad key send");
        long itemSendBad = item(ownerId, mailBad, accountA, "degrade-a@example.test", "SENT");
        insertSend(ownerId, accountA, "not-a-number", mailBad, LocalDateTime.now());
        JsonNode badSend = attribution(ownerToken, itemSendBad).path("entries").get(0);
        assertThat(badSend.path("operation").asText()).isEqualTo("SEND");
        assertThat(badSend.path("bot").isNull()).isTrue();
        assertThat(badSend.path("maskedKey").isNull()).isTrue();

        // 发信事件早于绑定时间同样不展示 Bot。
        long mailOld = message(ownerId, "Old bound send");
        long itemSendOld = item(ownerId, mailOld, accountA, "degrade-a@example.test", "SENT");
        insertSend(ownerId, accountA, String.valueOf(bound.keyId()), mailOld, boundAt.minusHours(1));
        assertThat(attribution(ownerToken, itemSendOld).path("entries").get(0).path("bot").isNull()).isTrue();

        long mailBound = message(ownerId, "Bound send");
        long itemSendBound = item(ownerId, mailBound, accountA, "degrade-a@example.test", "SENT");
        insertSend(ownerId, accountA, String.valueOf(bound.keyId()), mailBound, boundAt.plusSeconds(1));
        assertThat(attribution(ownerToken, itemSendBound).path("entries").get(0)
                .path("bot").path("botId").asText()).isEqualTo("builtin-assistant");
    }

    private long itemWithAudit(long userId, long accountId, Long keyId, String principal, LocalDateTime when) {
        long mailId = message(userId, "audit-" + System.nanoTime());
        long itemId = item(userId, mailId, accountId, "degrade-a@example.test", "INBOX");
        jdbc.update("""
                INSERT INTO agent_access_audit(key_id, user_id, mailbox_type, mailbox_id, principal,
                                               action, resource, decision, created_at)
                VALUES(?, ?, 'ACCOUNT', ?, ?, 'READ_DETAIL', ?, 'ALLOW', ?)
                """, keyId, userId, accountId, principal,
                "mailbox:ACCOUNT:" + accountId + "/item:" + itemId, Timestamp.valueOf(when));
        return itemId;
    }

    private void insertSend(long userId, long mailboxId, String keyId, long mailId, LocalDateTime when) {
        Timestamp timestamp = Timestamp.valueOf(when);
        jdbc.update("""
                INSERT INTO agent_send_request(request_id, user_id, mailbox_id, mailbox_kind, mailbox_email,
                                               key_id, send_policy, payload_hash, recipients_json, subject,
                                               content_text, attachment_count, status, result_json, attempts,
                                               version, created_at, updated_at, submitted_at, completed_at)
                VALUES(?, ?, ?, 'CONNECTED', 'degrade-a@example.test', ?, 'DIRECT', ?, ?, ?, 'body', 0,
                       'SUBMITTED', ?, 1, 1, ?, ?, ?, ?)
                """, "asr_degrade_" + UUID.randomUUID().toString().replace("-", ""), userId, mailboxId, keyId,
                "0".repeat(64), "{\"to\":[\"target@example.test\"],\"cc\":[],\"bcc\":[]}",
                "send-" + mailId, "{\"status\":\"SUBMITTED\",\"mailId\":" + mailId
                        + ",\"messageNo\":\"SM\",\"submitted\":[],\"error\":null}",
                timestamp, timestamp, timestamp, timestamp);
    }

    private JsonNode attribution(String token, long itemId) throws Exception {
        MvcResult result = http.perform(get("/api/v1/mailbox/items/" + itemId + "/key-attribution")
                        .header("Authorization", token))
                .andExpect(status().isOk())
                .andReturn();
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

    private IssuedKey issueKey(String token, long mailboxId, String name, String botId) throws Exception {
        MvcResult result = http.perform(post("/api/v1/mailboxes/ACCOUNT/" + mailboxId + "/agent-keys")
                        .header("Authorization", token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsBytes(Map.of(
                                "name", name,
                                "readAllowed", true,
                                "sendPolicy", "FORBIDDEN",
                                "botId", botId))))
                .andExpect(status().isOk())
                .andReturn();
        JsonNode data = json.readTree(result.getResponse().getContentAsString()).path("data");
        return new IssuedKey(data.path("agentKey").path("keyId").asLong(), data.path("key").asText());
    }

    private record IssuedKey(long keyId, String raw) {
    }

    private long message(long senderId, String subject) {
        String messageNo = "SM-DEGRADE-" + System.nanoTime();
        jdbc.update("""
                INSERT INTO mail_message(message_no, sender_id, sender_email, subject, content_text,
                                         has_attachment, sent_at, created_at)
                VALUES(?, ?, ?, ?, 'body', FALSE, CURRENT_TIMESTAMP, CURRENT_TIMESTAMP)
                """, messageNo, senderId, "sender@example.test", subject);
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
}
