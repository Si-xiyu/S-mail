package com.smartmail.agent;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.smartmail.agent.key.AgentKeyAuthorizer;
import com.smartmail.agent.key.AgentKeyPrincipal;
import com.smartmail.agent.key.StubAgentKeyAuthorizer;
import com.smartmail.agent.send.AgentMailboxGateway;
import com.smartmail.agent.send.AgentSubmission;
import com.smartmail.mail.dto.MailSendResponse;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:agent-send;MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1",
        "smartmail.attachment.storage-root=${java.io.tmpdir}/smartmail-agent-send",
        "smartmail.provider-sync-delay-ms=3600000",
        "smartmail.agent-keys.stub.enabled=true",
        "smartmail.agentkey.filter.enabled=false",
        "smartmail.agent-keys.stub.keys[0].raw-key=smk_direct",
        "smartmail.agent-keys.stub.keys[0].key-id=key_direct",
        "smartmail.agent-keys.stub.keys[0].user-id=1",
        "smartmail.agent-keys.stub.keys[0].mailbox-id=21",
        "smartmail.agent-keys.stub.keys[0].mailbox-email=agent@example.net",
        "smartmail.agent-keys.stub.keys[0].send-policy=DIRECT",
        "smartmail.agent-keys.stub.keys[1].raw-key=smk_approval",
        "smartmail.agent-keys.stub.keys[1].key-id=key_approval",
        "smartmail.agent-keys.stub.keys[1].user-id=1",
        "smartmail.agent-keys.stub.keys[1].mailbox-id=22",
        "smartmail.agent-keys.stub.keys[1].mailbox-email=approval@example.net",
        "smartmail.agent-keys.stub.keys[1].send-policy=APPROVAL_REQUIRED",
        "smartmail.agent-keys.stub.keys[2].raw-key=smk_forbidden",
        "smartmail.agent-keys.stub.keys[2].key-id=key_forbidden",
        "smartmail.agent-keys.stub.keys[2].user-id=1",
        "smartmail.agent-keys.stub.keys[2].mailbox-id=23",
        "smartmail.agent-keys.stub.keys[2].mailbox-email=forbidden@example.net",
        "smartmail.agent-keys.stub.keys[2].send-policy=FORBIDDEN",
        "smartmail.agent-keys.stub.keys[3].raw-key=smk_pair_direct",
        "smartmail.agent-keys.stub.keys[3].key-id=key_pair_direct",
        "smartmail.agent-keys.stub.keys[3].user-id=1",
        "smartmail.agent-keys.stub.keys[3].mailbox-id=31",
        "smartmail.agent-keys.stub.keys[3].mailbox-email=pair@example.net",
        "smartmail.agent-keys.stub.keys[3].send-policy=DIRECT",
        "smartmail.agent-keys.stub.keys[4].raw-key=smk_pair_approval",
        "smartmail.agent-keys.stub.keys[4].key-id=key_pair_approval",
        "smartmail.agent-keys.stub.keys[4].user-id=1",
        "smartmail.agent-keys.stub.keys[4].mailbox-id=31",
        "smartmail.agent-keys.stub.keys[4].mailbox-email=pair@example.net",
        "smartmail.agent-keys.stub.keys[4].send-policy=APPROVAL_REQUIRED",
        "smartmail.agent-approval.max-attachment-total-bytes=10"
})
@AutoConfigureMockMvc
class AgentSendFlowTest {

    @Autowired MockMvc http;
    @Autowired ObjectMapper json;
    @Autowired JdbcTemplate jdbc;
    @Autowired AgentKeyAuthorizer authorizer;
    @MockBean AgentMailboxGateway gateway;

    @BeforeEach
    void setUp() {
        reset(gateway);
        when(gateway.resolveEmail(any(AgentKeyPrincipal.class)))
                .thenAnswer(call -> ((AgentKeyPrincipal) call.getArgument(0)).mailboxEmail().toUpperCase());
        when(gateway.submit(any(AgentKeyPrincipal.class), anyString(), any()))
                .thenAnswer(call -> AgentSubmission.submitted(new MailSendResponse(
                        99L, "SM-agent-99", List.of(), List.of(), List.of("alice@example.com"))));
    }

    @Test
    void directKeySubmitsImmediatelyAndRecordsSubmission() throws Exception {
        JsonNode body = send("smk_direct", request("direct-1", "直接发送", null));

        assertThat(body.path("data").path("status").asText()).isEqualTo("SUBMITTED");
        assertThat(body.path("data").path("sendPolicy").asText()).isEqualTo("DIRECT");
        assertThat(body.path("data").path("mailboxEmail").asText()).isEqualTo("AGENT@EXAMPLE.NET");
        assertThat(body.path("data").path("requestId").asText()).startsWith("asr_");
        assertThat(body.path("data").path("result").path("mailId").asLong()).isEqualTo(99L);

        String requestId = body.path("data").path("requestId").asText();
        Map<String, Object> row = jdbc.queryForMap("SELECT * FROM agent_send_request WHERE request_id=?", requestId);
        assertThat(row.get("status")).isEqualTo("SUBMITTED");
        assertThat(row.get("key_id")).isEqualTo("key_direct");
        assertThat(row.get("mailbox_id")).isEqualTo(21L);
        assertThat(row.get("mailbox_email")).isEqualTo("AGENT@EXAMPLE.NET");
        assertThat(row.get("send_policy")).isEqualTo("DIRECT");
        assertThat(row.get("attempts")).isEqualTo(1);
        assertThat(row.get("submitted_at")).isNotNull();
        assertThat(row.get("result_json").toString()).contains("SM-agent-99");
        verify(gateway).submit(any(AgentKeyPrincipal.class), eq("AGENT@EXAMPLE.NET"), any());
    }

    @Test
    void approvalKeyPersistsExactRecipientsBodyAndAttachmentWithoutSubmitting() throws Exception {
        JsonNode body = send("smk_approval", request("approval-1", "请审批这封", "aGVsbG8="));

        assertThat(body.path("data").path("status").asText()).isEqualTo("PENDING");
        assertThat(body.path("data").path("requestId").asText()).startsWith("asr_");
        assertThat(body.path("data").path("result").isNull()).isTrue();

        String requestId = body.path("data").path("requestId").asText();
        Map<String, Object> row = jdbc.queryForMap("SELECT * FROM agent_send_request WHERE request_id=?", requestId);
        assertThat(row.get("status")).isEqualTo("PENDING");
        assertThat(row.get("key_id")).isEqualTo("key_approval");
        assertThat(row.get("mailbox_id")).isEqualTo(22L);
        assertThat(row.get("mailbox_email")).isEqualTo("APPROVAL@EXAMPLE.NET");
        assertThat(row.get("send_policy")).isEqualTo("APPROVAL_REQUIRED");
        assertThat(row.get("recipients_json").toString()).contains("alice@example.com").contains("bob@example.com");
        assertThat(row.get("subject")).isEqualTo("请审批这封");
        assertThat(row.get("content_text")).isEqualTo("请查收附件。");
        assertThat(row.get("attachment_count")).isEqualTo(1);
        assertThat(row.get("attempts")).isEqualTo(0);
        assertThat(row.get("submitted_at")).isNull();

        Map<String, Object> attachment = jdbc.queryForMap(
                "SELECT * FROM agent_send_attachment WHERE request_id=?", requestId);
        assertThat(attachment.get("original_name")).isEqualTo("note.txt");
        assertThat(attachment.get("file_size")).isEqualTo(5L);
        assertThat(attachment.get("sha256")).isEqualTo(
                "2cf24dba5fb0a30e26e83b2ac5b9e29e1b161e5c1fa7425e73043362938b9824");
        assertThat(Files.readString(Path.of(attachment.get("storage_path").toString()))).isEqualTo("hello");
        verify(gateway, never()).submit(any(), anyString(), any());
    }

    @Test
    void forbiddenKeyIsRejectedBeforeResolvingOrStoringMailbox() throws Exception {
        http.perform(post("/api/v1/agent/mail/send")
                        .header("X-SMail-Key", "smk_forbidden")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsBytes(request("forbidden-1", "不能发送", null))))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value(403));
        verify(gateway, never()).resolveEmail(any());
        assertThat(jdbc.queryForObject(
                "SELECT COUNT(*) FROM agent_send_request WHERE key_id='key_forbidden'", Long.class)).isZero();
    }

    @Test
    void approvalRequestIsIdempotentPerKeyAndClientRequestId() throws Exception {
        JsonNode first = send("smk_approval", request("same-1", "重复请求", null));
        JsonNode second = send("smk_approval", request("same-1", "重复请求", null));
        assertThat(second.path("data").path("requestId").asText())
                .isEqualTo(first.path("data").path("requestId").asText());
        assertThat(jdbc.queryForObject(
                "SELECT COUNT(*) FROM agent_send_request WHERE client_request_id='same-1'", Long.class)).isEqualTo(1);

        http.perform(post("/api/v1/agent/mail/send")
                        .header("X-SMail-Key", "smk_approval")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsBytes(request("same-1", "内容被替换", null))))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value(409));
        assertThat(jdbc.queryForObject(
                "SELECT COUNT(*) FROM agent_send_request WHERE client_request_id='same-1'", Long.class)).isEqualTo(1);
    }

    @Test
    void directRetryWithSameClientRequestIdDoesNotSubmitTwice() throws Exception {
        JsonNode first = send("smk_direct", request("direct-same", "只发一次", null));
        JsonNode second = send("smk_direct", request("direct-same", "只发一次", null));
        assertThat(second.path("data").path("requestId").asText())
                .isEqualTo(first.path("data").path("requestId").asText());
        assertThat(second.path("data").path("status").asText()).isEqualTo("SUBMITTED");
        verify(gateway).submit(any(AgentKeyPrincipal.class), anyString(), any());
    }

    @Test
    void directFailureCanBeRetriedWithTheSameClientRequestId() throws Exception {
        when(gateway.submit(any(AgentKeyPrincipal.class), anyString(), any()))
                .thenReturn(AgentSubmission.failed("SMTP 拒绝连接"))
                .thenReturn(AgentSubmission.submitted(new MailSendResponse(
                        99L, "SM-agent-99", List.of(), List.of(), List.of("alice@example.com"))));

        JsonNode failed = send("smk_direct", request("direct-retry", "失败后重试", null));
        assertThat(failed.path("data").path("status").asText()).isEqualTo("FAILED");
        String requestId = failed.path("data").path("requestId").asText();

        JsonNode retried = send("smk_direct", request("direct-retry", "失败后重试", null));
        assertThat(retried.path("data").path("requestId").asText()).isEqualTo(requestId);
        assertThat(retried.path("data").path("status").asText()).isEqualTo("SUBMITTED");
        verify(gateway, org.mockito.Mockito.times(2)).submit(any(AgentKeyPrincipal.class), anyString(), any());
    }

    @Test
    void agentCanQueryAndRetryUnknownDirectRequestWithConfirmation() throws Exception {
        when(gateway.submit(any(AgentKeyPrincipal.class), anyString(), any()))
                .thenReturn(AgentSubmission.unknown("提交结果未知"))
                .thenReturn(AgentSubmission.submitted(new MailSendResponse(
                        99L, "SM-agent-99", List.of(), List.of(), List.of("alice@example.com"))));

        JsonNode first = send("smk_direct", request("direct-unknown", "未知后确认", null));
        assertThat(first.path("data").path("status").asText()).isEqualTo("UNKNOWN");
        String requestId = first.path("data").path("requestId").asText();

        http.perform(get("/api/v1/agent/mail/requests/" + requestId).header("X-SMail-Key", "smk_direct"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("UNKNOWN"));
        http.perform(post("/api/v1/agent/mail/requests/" + requestId + "/retry")
                        .header("X-SMail-Key", "smk_direct").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"confirmResubmit\":false}"))
                .andExpect(status().isConflict());
        http.perform(post("/api/v1/agent/mail/requests/" + requestId + "/retry")
                        .header("X-SMail-Key", "smk_direct").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"confirmResubmit\":true}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("SUBMITTED"));
        verify(gateway, org.mockito.Mockito.times(2))
                .submit(any(AgentKeyPrincipal.class), anyString(), any());
    }

    @Test
    void agentRetryRecoversStaleSubmittingBeforeConfirmation() throws Exception {
        JsonNode first = send("smk_direct", request("stale-direct", "提交中超时", null));
        String requestId = first.path("data").path("requestId").asText();
        jdbc.update("UPDATE agent_send_request SET status='SUBMITTING', submitting_at=?, version=2 WHERE request_id=?",
                java.time.LocalDateTime.now().minusHours(1), requestId);

        http.perform(post("/api/v1/agent/mail/requests/" + requestId + "/retry")
                        .header("X-SMail-Key", "smk_direct").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"confirmResubmit\":false}"))
                .andExpect(status().isConflict());
        assertThat(jdbc.queryForObject("SELECT status FROM agent_send_request WHERE request_id=?",
                String.class, requestId)).isEqualTo("UNKNOWN");

        http.perform(post("/api/v1/agent/mail/requests/" + requestId + "/retry")
                        .header("X-SMail-Key", "smk_direct").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"confirmResubmit\":true}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("SUBMITTED"));
        verify(gateway, org.mockito.Mockito.times(2))
                .submit(any(AgentKeyPrincipal.class), anyString(), any());
    }

    @Test
    void rejectsInvalidMimeType() throws Exception {
        var request = request("bad-mime", "非法 MIME", "aGVsbG8=");
        request.put("attachments", List.of(Map.of(
                "name", "note.txt", "mimeType", "text/plain\r\nX-Injected: 1",
                "contentBase64", "aGVsbG8=")));
        http.perform(post("/api/v1/agent/mail/send")
                        .header("X-SMail-Key", "smk_approval")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsBytes(request)))
                .andExpect(status().isBadRequest());
    }

    @Test
    void agentRequestStatusIsScopedToItsKey() throws Exception {
        JsonNode approval = send("smk_approval", request("scope-1", "范围", null));
        String requestId = approval.path("data").path("requestId").asText();
        http.perform(get("/api/v1/agent/mail/requests/" + requestId).header("X-SMail-Key", "smk_direct"))
                .andExpect(status().isNotFound());
    }

    @Test
    void rejectsNullAttachmentAndInvalidFileName() throws Exception {
        var nullAttachment = request("null-attachment", "空附件", null);
        nullAttachment.put("attachments", java.util.Arrays.asList((Object) null));
        http.perform(post("/api/v1/agent/mail/send")
                        .header("X-SMail-Key", "smk_approval")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsBytes(nullAttachment)))
                .andExpect(status().isBadRequest());

        var invalidName = request("invalid-name", "非法文件名", "aGVsbG8=");
        invalidName.put("attachments", List.of(Map.of(
                "name", "/", "mimeType", "text/plain", "contentBase64", "aGVsbG8=")));
        http.perform(post("/api/v1/agent/mail/send")
                        .header("X-SMail-Key", "smk_approval")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsBytes(invalidName)))
                .andExpect(status().isBadRequest());
    }

    @Test
    void twoKeysForSameMailboxKeepIndependentRevocation() throws Exception {
        send("smk_pair_approval", request("pair-approval-1", "同邮箱审批", null));
        ((StubAgentKeyAuthorizer) authorizer).revoke("key_pair_approval");
        JsonNode direct = send("smk_pair_direct", request("pair-direct-1", "同邮箱直发", null));
        assertThat(direct.path("data").path("status").asText()).isEqualTo("SUBMITTED");
        assertThat(direct.path("data").path("mailboxEmail").asText()).isEqualTo("PAIR@EXAMPLE.NET");
    }

    @Test
    void rejectsAttachmentTotalOverLimit() throws Exception {
        String encoded = java.util.Base64.getEncoder()
                .encodeToString("0123456789abcdef0123456789abcdef".getBytes());
        var request = request("too-big", "附件过大", null);
        request.put("attachments", List.of(
                Map.of("name", "a.txt", "mimeType", "text/plain", "contentBase64", encoded),
                Map.of("name", "b.txt", "mimeType", "text/plain", "contentBase64", encoded)));
        http.perform(post("/api/v1/agent/mail/send")
                        .header("X-SMail-Key", "smk_approval")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsBytes(request)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value(org.hamcrest.Matchers.containsString("附件总大小")));
    }

    @Test
    void rejectsInvalidRecipientsAndUnknownKeys() throws Exception {
        var invalid = new java.util.LinkedHashMap<String, Object>();
        invalid.put("to", List.of("not an address"));
        invalid.put("subject", "测试");
        invalid.put("contentText", "正文");
        http.perform(post("/api/v1/agent/mail/send")
                        .header("X-SMail-Key", "smk_approval")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsBytes(invalid)))
                .andExpect(status().isBadRequest());
        http.perform(post("/api/v1/agent/mail/send")
                        .header("X-SMail-Key", "smk_missing")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsBytes(request("x", "测试", null))))
                .andExpect(status().isUnauthorized());
        assertThat(jdbc.queryForObject(
                "SELECT COUNT(*) FROM agent_send_request WHERE subject='测试'", Long.class)).isZero();
    }

    private JsonNode send(String key, Map<String, Object> request) throws Exception {
        var response = http.perform(post("/api/v1/agent/mail/send")
                        .header("X-SMail-Key", key)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsBytes(request)))
                .andReturn().getResponse();
        assertThat(response.getStatus()).isIn(200, 202);
        return json.readTree(response.getContentAsString());
    }

    private Map<String, Object> request(String clientRequestId, String subject, String base64) {
        var request = new java.util.LinkedHashMap<String, Object>();
        request.put("to", List.of("alice@example.com"));
        request.put("cc", List.of("bob@example.com"));
        request.put("subject", subject);
        request.put("contentText", "请查收附件。");
        request.put("clientRequestId", clientRequestId);
        if (base64 != null) {
            request.put("attachments", List.of(Map.of(
                    "name", "note.txt", "mimeType", "text/plain", "contentBase64", base64)));
        }
        return request;
    }
}
