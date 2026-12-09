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

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Key → 内置 Bot 绑定的持久化与权限回归：绑定只用于归因显示，不改变读取、发信、
 * 邮箱范围和外部认证身份。
 */
@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:agent-key-bot-binding;MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1",
        "smartmail.attachment.storage-root=${java.io.tmpdir}/smartmail-key-bot-binding",
        "smartmail.provider-sync-delay-ms=3600000",
        "smartmail.agent-keys.stub.enabled=false"
})
@AutoConfigureMockMvc
class AgentKeyBotBindingApiTest {

    @Autowired
    MockMvc http;
    @Autowired
    ObjectMapper json;
    @Autowired
    JdbcTemplate jdbc;

    @Test
    void bindsOnlyExplicitValidBotsAndKeepsKeyPermissionsAndIdentity() throws Exception {
        String ownerToken = login("demo@smartmail.local");
        long ownerId = userId("demo@smartmail.local");
        long accountA = account(ownerId, "bot-binding-a@example.test");

        long mailA = message(ownerId, "Bound read", "first body");
        long itemA = item(ownerId, mailA, accountA, "bot-binding-a@example.test");
        long mailA2 = message(ownerId, "Denied read", "second body");
        long itemA2 = item(ownerId, mailA2, accountA, "bot-binding-a@example.test");

        IssuedKey bound = issueKey(ownerToken, accountA, "bot-agent", true, "FORBIDDEN", "builtin-assistant");
        assertThat(bound.botId()).isEqualTo("builtin-assistant");
        assertThat(jdbc.queryForObject(
                "SELECT bot_id FROM agent_key_bot_binding WHERE key_id=?", String.class, bound.keyId()))
                .isEqualTo("builtin-assistant");

        IssuedKey external = issueKey(ownerToken, accountA, "external-agent", true, "FORBIDDEN", null);
        assertThat(external.botId()).isNull();
        assertThat(jdbc.queryForObject(
                "SELECT COUNT(*) FROM agent_key_bot_binding WHERE key_id=?", Integer.class, external.keyId()))
                .isZero();

        long keysBeforeInvalid = jdbc.queryForObject(
                "SELECT COUNT(*) FROM agent_api_key WHERE mailbox_id=?", Long.class, accountA);
        http.perform(post("/api/v1/mailboxes/ACCOUNT/" + accountA + "/agent-keys")
                        .header("Authorization", ownerToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsBytes(Map.of(
                                "name", "bad-bot",
                                "readAllowed", true,
                                "sendPolicy", "FORBIDDEN",
                                "botId", "not-a-bot"))))
                .andExpect(status().isNotFound());
        assertThat(jdbc.queryForObject(
                "SELECT COUNT(*) FROM agent_api_key WHERE mailbox_id=?", Long.class, accountA))
                .isEqualTo(keysBeforeInvalid);

        // 列表返回显式 Bot；没有绑定的 Key 保持「外部使用」。
        MvcResult list = http.perform(get("/api/v1/mailboxes/ACCOUNT/" + accountA + "/agent-keys")
                        .header("Authorization", ownerToken))
                .andExpect(status().isOk())
                .andReturn();
        JsonNode listed = json.readTree(list.getResponse().getContentAsString()).path("data");
        Map<String, JsonNode> byName = new java.util.HashMap<>();
        listed.forEach(node -> byName.put(node.path("name").asText(), node));
        assertThat(byName.get("bot-agent").path("bot").path("botId").asText()).isEqualTo("builtin-assistant");
        assertThat(byName.get("external-agent").path("bot").isNull()).isTrue();

        // 绑定后的读取仍由 Key 的读取权限决定。
        http.perform(get("/api/v1/agent-api/mailboxes/ACCOUNT/" + accountA + "/messages/" + itemA)
                        .header("X-SMail-Key", bound.raw()))
                .andExpect(status().isOk());
        http.perform(get("/api/v1/agent-api/mailboxes/ACCOUNT/" + accountA + "/messages/" + itemA)
                        .header("X-SMail-Key", external.raw()))
                .andExpect(status().isOk());

        // 自省仍返回 Key 身份与权限，额外携带已声明的 Bot。
        http.perform(get("/api/v1/agent-api/key").header("X-SMail-Key", bound.raw()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.bot.botId").value("builtin-assistant"))
                .andExpect(jsonPath("$.data.permissions.read").value(true))
                .andExpect(jsonPath("$.data.permissions.sendPolicy").value("FORBIDDEN"));

        // 归因只在这把 Key 的真实读取记录上附加 Bot；未绑定 Key 仍显示为外部。
        JsonNode attribution = attribution(ownerToken, itemA);
        assertThat(attribution.path("entries").size()).isEqualTo(2);
        boolean sawBound = false;
        boolean sawExternal = false;
        for (JsonNode entry : attribution.path("entries")) {
            if (entry.path("bot").isNull()) {
                sawExternal = true;
            } else {
                sawBound = true;
                assertThat(entry.path("bot").path("botId").asText()).isEqualTo("builtin-assistant");
                assertThat(entry.path("operation").asText()).isEqualTo("READ_DETAIL");
            }
        }
        assertThat(sawBound).isTrue();
        assertThat(sawExternal).isTrue();

        // 无读取权限的绑定 Key 仍被拒绝；拒绝事件不进入详情归因。
        IssuedKey noRead = issueKey(ownerToken, accountA, "bot-no-read", false, "FORBIDDEN", "builtin-assistant");
        http.perform(get("/api/v1/agent-api/mailboxes/ACCOUNT/" + accountA + "/messages/" + itemA2)
                        .header("X-SMail-Key", noRead.raw()))
                .andExpect(status().isForbidden());
        assertThat(attribution(ownerToken, itemA2).path("entries").size()).isZero();
        assertThat(jdbc.queryForObject("""
                SELECT COUNT(*) FROM agent_access_audit
                WHERE key_id=? AND action='READ_DETAIL' AND decision='DENY'
                """, Integer.class, noRead.keyId())).isGreaterThanOrEqualTo(1);

        // 发信规则也不因绑定改变：禁止发信的 Key 仍返回 403，且不产生发信记录。
        http.perform(post("/api/v1/agent/mail/send")
                        .header("X-SMail-Key", bound.raw())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsBytes(Map.of(
                                "to", java.util.List.of("target@example.test"),
                                "subject", "hello",
                                "contentText", "body"))))
                .andExpect(status().isForbidden());
        assertThat(jdbc.queryForObject(
                "SELECT COUNT(*) FROM agent_send_request WHERE user_id=?", Integer.class, ownerId)).isZero();

        // Key 绑定不会创建会话或运行时身份：工作台接口仍只接受登录会话。
        http.perform(get("/api/v1/bots").header("X-SMail-Key", bound.raw()))
                .andExpect(status().isUnauthorized());
        http.perform(get("/api/v1/mailbox/tree").header("X-SMail-Key", bound.raw()))
                .andExpect(status().isUnauthorized());

        // 撤销只改变 Key 状态，绑定记录和列表中的 Bot 仍保留，便于历史归因。
        http.perform(delete("/api/v1/mailboxes/ACCOUNT/" + accountA + "/agent-keys/" + bound.keyId())
                        .header("Authorization", ownerToken))
                .andExpect(status().isOk());
        assertThat(jdbc.queryForObject(
                "SELECT bond.bot_id FROM agent_key_bot_binding bond WHERE bond.key_id=?",
                String.class, bound.keyId())).isEqualTo("builtin-assistant");
        http.perform(get("/api/v1/agent-api/key").header("X-SMail-Key", bound.raw()))
                .andExpect(status().isUnauthorized());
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

    private IssuedKey issueKey(String token, long mailboxId, String name, boolean readAllowed,
                               String sendPolicy, String botId) throws Exception {
        Map<String, Object> body = new java.util.HashMap<>();
        body.put("name", name);
        body.put("readAllowed", readAllowed);
        body.put("sendPolicy", sendPolicy);
        if (botId != null) {
            body.put("botId", botId);
        }
        MvcResult result = http.perform(post("/api/v1/mailboxes/ACCOUNT/" + mailboxId + "/agent-keys")
                        .header("Authorization", token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsBytes(body)))
                .andExpect(status().isOk())
                .andReturn();
        JsonNode data = json.readTree(result.getResponse().getContentAsString()).path("data");
        JsonNode bot = data.path("agentKey").path("bot");
        return new IssuedKey(
                data.path("agentKey").path("keyId").asLong(),
                data.path("key").asText(),
                bot.isNull() || bot.isMissingNode() ? null : bot.path("botId").asText()
        );
    }

    private record IssuedKey(long keyId, String raw, String botId) {
    }

    private long message(long senderId, String subject, String body) {
        String messageNo = "SM-BOT-" + System.nanoTime();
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
        return jdbc.queryForObject("SELECT id FROM mailbox_item WHERE mail_id=? AND user_id=?",
                Long.class, mailId, userId);
    }
}
