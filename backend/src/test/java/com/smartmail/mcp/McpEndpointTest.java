package com.smartmail.mcp;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * MCP 端到端契约：外部 Agent 用同一把 SMail Key 走 JSON-RPC，initialize → tools/list →
 * tools/call；读取受 Key 权限约束，发信受 Key 发信规则约束，撤销后立即 401。
 */
@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:mcp-endpoint;MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1",
        "smartmail.attachment.storage-root=${java.io.tmpdir}/smartmail-mcp-endpoint",
        "smartmail.provider-sync-delay-ms=3600000",
        "smartmail.agent-keys.stub.enabled=false",
        "smartmail.ai.enabled=false"
})
@AutoConfigureMockMvc
class McpEndpointTest {

    @Autowired
    MockMvc http;
    @Autowired
    ObjectMapper json;
    @Autowired
    JdbcTemplate jdbc;

    @Test
    void requiresAKeyAndSpeaksTheMcpHandshake() throws Exception {
        http.perform(post("/mcp")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsBytes(initialize(1))))
                .andExpect(status().isUnauthorized());

        String token = login("demo@smartmail.local");
        long userId = userId("demo@smartmail.local");
        long account = account(userId, "mcp-handshake@example.test");
        String key = issueKey(token, account, "mcp-client", true, "FORBIDDEN");

        JsonNode initialized = rpc(key, initialize(1)).path("result");
        assertThat(initialized.path("protocolVersion").asText()).isEqualTo("2025-06-18");
        assertThat(initialized.path("serverInfo").path("name").asText()).isEqualTo("smail-core");
        assertThat(initialized.path("capabilities").path("tools").path("listChanged").asBoolean()).isFalse();

        JsonNode tools = rpc(key, request(2, "tools/list", json.createObjectNode())).path("result").path("tools");
        List<String> names = new java.util.ArrayList<>();
        tools.forEach(tool -> names.add(tool.path("name").asText()));
        assertThat(names).containsExactlyInAnyOrder(
                "smail_whoami", "smail_list_messages", "smail_search_messages",
                "smail_get_message", "smail_send_email");
        JsonNode sendTool = findTool(tools, "smail_send_email");
        assertThat(sendTool.path("inputSchema").path("required").toString())
                .contains("to").contains("subject");

        // notifications/initialized 是通知，没有 id，服务端返回 202 且无响应体。
        ObjectNode notification = json.createObjectNode();
        notification.put("jsonrpc", "2.0");
        notification.put("method", "notifications/initialized");
        http.perform(post("/mcp").header("X-SMail-Key", key)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsBytes(notification)))
                .andExpect(status().isAccepted());

        http.perform(post("/mcp").header("X-SMail-Key", key)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsBytes(json.createArrayNode().add(notification))))
                .andExpect(status().isAccepted())
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.content().string(""));

        // 批量请求返回等长数组。
        ArrayNode batch = json.createArrayNode();
        batch.add(request(3, "ping", json.createObjectNode()));
        batch.add(request(4, "tools/list", json.createObjectNode()));
        JsonNode batchResponse = rpc(key, batch);
        assertThat(batchResponse.isArray()).isTrue();
        assertThat(batchResponse.size()).isEqualTo(2);
        assertThat(batchResponse.get(0).path("id").asLong()).isEqualTo(3);
    }

    @Test
    void readsMessagesWithinTheKeyMailboxAndHonoursPermissions() throws Exception {
        String token = login("demo@smartmail.local");
        long userId = userId("demo@smartmail.local");
        long account = account(userId, "mcp-read@example.test");
        long mail = message(userId, "Quarterly budget", "Budget review required.");
        long item = item(userId, mail, account, "mcp-read@example.test");
        String key = issueKey(token, account, "mcp-reader", true, "FORBIDDEN");

        JsonNode whoami = call(key, "smail_whoami", json.createObjectNode());
        assertThat(whoami.path("isError").asBoolean()).isFalse();
        assertThat(whoami.path("structuredContent").path("key").path("mailbox").path("address").asText())
                .isEqualTo("mcp-read@example.test");
        assertThat(jdbc.queryForObject("""
                SELECT COUNT(*) FROM agent_access_audit
                WHERE user_id=? AND action='KEY_SELF' AND decision='ALLOW'
                """, Integer.class, userId)).isGreaterThanOrEqualTo(1);

        ObjectNode listArgs = json.createObjectNode();
        listArgs.put("folder", "INBOX");
        JsonNode listed = call(key, "smail_list_messages", listArgs);
        assertThat(listed.path("isError").asBoolean()).isFalse();
        assertThat(listed.path("structuredContent").path("page").path("records").size()).isGreaterThanOrEqualTo(1);

        ObjectNode detailArgs = json.createObjectNode();
        detailArgs.put("itemId", item);
        JsonNode detail = call(key, "smail_get_message", detailArgs);
        assertThat(detail.path("isError").asBoolean()).isFalse();
        assertThat(detail.path("structuredContent").path("message").path("subject").asText())
                .isEqualTo("Quarterly budget");

        ObjectNode searchArgs = json.createObjectNode();
        searchArgs.put("keyword", "budget");
        JsonNode searched = call(key, "smail_search_messages", searchArgs);
        assertThat(searched.path("isError").asBoolean()).isFalse();
        assertThat(searched.path("structuredContent").path("page").path("records").size())
                .isGreaterThanOrEqualTo(1);

        // 读取空 Key：工具错误而不是协议错误。
        String noRead = issueKey(token, account, "mcp-no-read", false, "FORBIDDEN");
        JsonNode denied = call(noRead, "smail_list_messages", listArgs);
        assertThat(denied.path("isError").asBoolean()).isTrue();
        assertThat(denied.path("content").get(0).path("text").asText()).contains("403");

        // 不能通过工具参数越权到其他邮箱：参数里没有 mailbox 字段，服务端忽略未知参数。
        ObjectNode foreign = json.createObjectNode();
        foreign.put("folder", "INBOX");
        foreign.put("mailboxId", 999999);
        JsonNode stillOwn = call(key, "smail_list_messages", foreign);
        assertThat(stillOwn.path("isError").asBoolean()).isFalse();
        assertThat(stillOwn.path("structuredContent").path("mailbox").path("id").asLong()).isEqualTo(account);
    }

    @Test
    void sendRespectsKeySendPolicyAndRevocation() throws Exception {
        String token = login("demo@smartmail.local");
        long userId = userId("demo@smartmail.local");
        long account = account(userId, "mcp-send@example.test");
        String approvalKey = issueKey(token, account, "mcp-approval", true, "APPROVAL_REQUIRED");
        String forbiddenKey = issueKey(token, account, "mcp-forbidden", true, "FORBIDDEN");

        ObjectNode sendArgs = json.createObjectNode();
        sendArgs.putArray("to").add("target@example.test");
        sendArgs.put("subject", "MCP send");
        sendArgs.put("text", "sent via MCP tool");
        sendArgs.put("clientRequestId", "mcp-" + System.nanoTime());

        JsonNode pending = call(approvalKey, "smail_send_email", sendArgs);
        assertThat(pending.path("isError").asBoolean()).isFalse();
        assertThat(pending.path("structuredContent").path("sendRequest").path("status").asText())
                .isEqualTo("PENDING");
        assertThat(jdbc.queryForObject(
                "SELECT COUNT(*) FROM agent_send_request WHERE user_id=? AND status='PENDING' AND subject='MCP send'",
                Integer.class, userId)).isEqualTo(1);

        String requestId = pending.path("structuredContent").path("sendRequest").path("requestId").asText();
        for (String terminal : List.of("REJECTED", "CANCELLED")) {
            jdbc.update("UPDATE agent_send_request SET status=? WHERE request_id=?", terminal, requestId);
            JsonNode replay = call(approvalKey, "smail_send_email", sendArgs);
            assertThat(replay.path("isError").asBoolean()).isTrue();
            assertThat(replay.path("content").get(0).path("text").asText()).contains(terminal);
        }

        ObjectNode forbiddenArgs = json.createObjectNode();
        forbiddenArgs.putArray("to").add("target@example.test");
        forbiddenArgs.put("subject", "MCP forbidden send");
        JsonNode rejected = call(forbiddenKey, "smail_send_email", forbiddenArgs);
        assertThat(rejected.path("isError").asBoolean()).isTrue();
        assertThat(rejected.path("content").get(0).path("text").asText()).contains("403");

        // 撤销 Key 后 MCP 请求在鉴权层失败，不能继续调用工具。
        http.perform(delete("/api/v1/mailboxes/ACCOUNT/" + account + "/agent-keys/" + keyId(token, account, "mcp-approval"))
                        .header("Authorization", token))
                .andExpect(status().isOk());
        http.perform(post("/mcp").header("X-SMail-Key", approvalKey)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsBytes(request(9, "tools/list", json.createObjectNode()))))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void reportsProtocolErrorsWithoutTransportFailures() throws Exception {
        String token = login("demo@smartmail.local");
        long userId = userId("demo@smartmail.local");
        long account = account(userId, "mcp-errors@example.test");
        String key = issueKey(token, account, "mcp-errors", true, "FORBIDDEN");

        // 解析失败与空批量都返回 2xx + JSON-RPC error，避免客户端把它当传输错误。
        MvcResult malformed = http.perform(post("/mcp").header("X-SMail-Key", key)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{"))
                .andExpect(status().isOk())
                .andReturn();
        assertThat(json.readTree(malformed.getResponse().getContentAsString())
                .path("error").path("code").asInt()).isEqualTo(-32700);

        MvcResult emptyBatch = http.perform(post("/mcp").header("X-SMail-Key", key)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("[]"))
                .andExpect(status().isOk())
                .andReturn();
        assertThat(json.readTree(emptyBatch.getResponse().getContentAsString())
                .path("error").path("code").asInt()).isEqualTo(-32600);

        ObjectNode badArguments = request(21, "tools/call", json.createObjectNode()
                .put("name", "smail_list_messages"));
        ((ObjectNode) badArguments.get("params")).set("arguments", json.createArrayNode());
        MvcResult invalid = http.perform(post("/mcp").header("X-SMail-Key", key)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsBytes(badArguments)))
                .andExpect(status().isOk())
                .andReturn();
        assertThat(json.readTree(invalid.getResponse().getContentAsString())
                .path("error").path("code").asInt()).isEqualTo(-32602);
    }

    @Test
    void rejectsOversizedBodiesAndForeignOrigins() throws Exception {
        String token = login("demo@smartmail.local");
        long userId = userId("demo@smartmail.local");
        long account = account(userId, "mcp-guard@example.test");
        String key = issueKey(token, account, "mcp-guard", true, "FORBIDDEN");

        // 超过 MCP 请求体上限直接在过滤器拒绝，不进入鉴权与 JSON 解析。
        String huge = "{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"ping\",\"pad\":\""
                + "x".repeat(1_100_000) + "\"}";
        http.perform(post("/mcp").header("X-SMail-Key", key)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(huge))
                .andExpect(status().isPayloadTooLarge());

        http.perform(post("/mcp").header("X-SMail-Key", key)
                        .header("Origin", "https://evil.example")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsBytes(request(31, "ping", json.createObjectNode()))))
                .andExpect(status().isForbidden());

        // 本机 UI 的 Origin 仍然放行。
        http.perform(post("/mcp").header("X-SMail-Key", key)
                        .header("Origin", "http://localhost:5173")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsBytes(request(32, "ping", json.createObjectNode()))))
                .andExpect(status().isOk());
    }

    @Test
    void validatesSendArgumentsAndAuditsSendDecisions() throws Exception {
        String token = login("demo@smartmail.local");
        long userId = userId("demo@smartmail.local");
        long account = account(userId, "mcp-send-audit@example.test");
        String approvalKey = issueKey(token, account, "mcp-send-audit", true, "APPROVAL_REQUIRED");
        String forbiddenKey = issueKey(token, account, "mcp-send-audit-forbidden", true, "FORBIDDEN");

        // MCP 绕过 REST 的 @Valid，这里必须自己按同一个 DTO 校验。
        ObjectNode tooMany = json.createObjectNode();
        ArrayNode recipients = tooMany.putArray("to");
        for (int i = 0; i <= 100; i++) {
            recipients.add("user" + i + "@example.test");
        }
        tooMany.put("subject", "too many recipients");
        tooMany.put("text", "x");
        JsonNode invalid = call(approvalKey, "smail_send_email", tooMany);
        assertThat(invalid.path("isError").asBoolean()).isTrue();
        assertThat(invalid.path("content").get(0).path("text").asText())
                .contains("400").contains("to").contains("between 0 and 100");
        assertThat(jdbc.queryForObject("""
                SELECT COUNT(*) FROM agent_send_request WHERE user_id=? AND subject='too many recipients'
                """, Integer.class, userId)).isZero();

        ObjectNode ok = json.createObjectNode();
        ok.putArray("to").add("target@example.test");
        ok.put("subject", "audited send");
        ok.put("text", "body");
        JsonNode pending = call(approvalKey, "smail_send_email", ok);
        assertThat(pending.path("isError").asBoolean()).isFalse();
        assertThat(jdbc.queryForObject("""
                SELECT COUNT(*) FROM agent_access_audit
                WHERE mailbox_id=? AND action='SEND_MAIL' AND decision='ALLOW'
                """, Integer.class, account)).isEqualTo(1);

        JsonNode denied = call(forbiddenKey, "smail_send_email", ok);
        assertThat(denied.path("isError").asBoolean()).isTrue();
        assertThat(jdbc.queryForObject("""
                SELECT COUNT(*) FROM agent_access_audit
                WHERE mailbox_id=? AND action='SEND_MAIL' AND decision='DENY'
                """, Integer.class, account)).isEqualTo(1);
    }

    private JsonNode call(String key, String tool, JsonNode arguments) throws Exception {
        ObjectNode params = json.createObjectNode();
        params.put("name", tool);
        params.set("arguments", arguments);
        return rpc(key, request(10, "tools/call", params)).path("result");
    }

    private JsonNode rpc(String key, JsonNode payload) throws Exception {
        MvcResult result = http.perform(post("/mcp").header("X-SMail-Key", key)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsBytes(payload)))
                .andExpect(status().isOk())
                .andReturn();
        return json.readTree(result.getResponse().getContentAsString());
    }

    private JsonNode initialize(int id) {
        ObjectNode params = json.createObjectNode();
        params.put("protocolVersion", "2025-06-18");
        params.set("capabilities", json.createObjectNode());
        params.set("clientInfo", json.createObjectNode().put("name", "test-client").put("version", "1.0"));
        return request(id, "initialize", params);
    }

    private ObjectNode request(int id, String method, JsonNode params) {
        ObjectNode request = json.createObjectNode();
        request.put("jsonrpc", "2.0");
        request.put("id", id);
        request.put("method", method);
        request.set("params", params);
        return request;
    }

    private JsonNode findTool(JsonNode tools, String name) {
        for (JsonNode tool : tools) {
            if (name.equals(tool.path("name").asText())) {
                return tool;
            }
        }
        throw new AssertionError("missing tool " + name);
    }

    private long keyId(String token, long account, String name) throws Exception {
        return jdbc.queryForObject("""
                SELECT id FROM agent_api_key WHERE mailbox_id=? AND name=?
                """, Long.class, account, name);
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

    private String issueKey(String token, long mailboxId, String name, boolean readAllowed,
                            String sendPolicy) throws Exception {
        MvcResult result = http.perform(post("/api/v1/mailboxes/ACCOUNT/" + mailboxId + "/agent-keys")
                        .header("Authorization", token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsBytes(Map.of(
                                "name", name,
                                "readAllowed", readAllowed,
                                "sendPolicy", sendPolicy))))
                .andExpect(status().isOk())
                .andReturn();
        return json.readTree(result.getResponse().getContentAsString())
                .path("data").path("key").asText();
    }

    private long message(long senderId, String subject, String body) {
        String messageNo = "SM-MCP-" + System.nanoTime();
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
