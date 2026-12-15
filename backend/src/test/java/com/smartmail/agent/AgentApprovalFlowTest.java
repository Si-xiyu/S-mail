package com.smartmail.agent;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.smartmail.agent.approval.AgentApprovalService;
import com.smartmail.agent.key.AgentKeyAuthorizer;
import com.smartmail.agent.key.SendPolicy;
import com.smartmail.agent.key.StubAgentKeyAuthorizer;
import com.smartmail.agent.mapper.AgentSendRequestMapper;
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

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:agent-approval;MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1",
        "smartmail.attachment.storage-root=${java.io.tmpdir}/smartmail-agent-approval",
        "smartmail.provider-sync-delay-ms=3600000",
        "smartmail.agent-keys.stub.enabled=true",
        "smartmail.agentkey.filter.enabled=false",
        "smartmail.agent-keys.stub.keys[0].raw-key=smk_approval",
        "smartmail.agent-keys.stub.keys[0].key-id=key_approval",
        "smartmail.agent-keys.stub.keys[0].user-id=1",
        "smartmail.agent-keys.stub.keys[0].mailbox-id=22",
        "smartmail.agent-keys.stub.keys[0].mailbox-email=approval@example.net",
        "smartmail.agent-keys.stub.keys[0].send-policy=APPROVAL_REQUIRED",
        "smartmail.agent-keys.stub.keys[1].raw-key=smk_revoke",
        "smartmail.agent-keys.stub.keys[1].key-id=key_revoke",
        "smartmail.agent-keys.stub.keys[1].user-id=1",
        "smartmail.agent-keys.stub.keys[1].mailbox-id=24",
        "smartmail.agent-keys.stub.keys[1].mailbox-email=revoke@example.net",
        "smartmail.agent-keys.stub.keys[1].send-policy=APPROVAL_REQUIRED",
        "smartmail.agent-keys.stub.keys[2].raw-key=smk_policy",
        "smartmail.agent-keys.stub.keys[2].key-id=key_policy",
        "smartmail.agent-keys.stub.keys[2].user-id=1",
        "smartmail.agent-keys.stub.keys[2].mailbox-id=25",
        "smartmail.agent-keys.stub.keys[2].mailbox-email=policy@example.net",
        "smartmail.agent-keys.stub.keys[2].send-policy=APPROVAL_REQUIRED",
        "smartmail.agent-keys.stub.keys[3].raw-key=smk_policy_change",
        "smartmail.agent-keys.stub.keys[3].key-id=key_policy_change",
        "smartmail.agent-keys.stub.keys[3].user-id=1",
        "smartmail.agent-keys.stub.keys[3].mailbox-id=26",
        "smartmail.agent-keys.stub.keys[3].mailbox-email=policy-change@example.net",
        "smartmail.agent-keys.stub.keys[3].send-policy=APPROVAL_REQUIRED"
})
@AutoConfigureMockMvc
class AgentApprovalFlowTest {

    @Autowired MockMvc http;
    @Autowired ObjectMapper json;
    @Autowired JdbcTemplate jdbc;
    @Autowired AgentApprovalService approvals;
    @Autowired AgentKeyAuthorizer authorizer;
    @Autowired AgentSendRequestMapper requestMapper;
    @MockBean AgentMailboxGateway gateway;

    @BeforeEach
    void setUp() {
        jdbc.update("DELETE FROM agent_send_attachment");
        jdbc.update("DELETE FROM agent_send_request");
        jdbc.update("DELETE FROM pending_attachment");
        reset(gateway);
        when(gateway.resolveEmail(any())).thenAnswer(call ->
                ((com.smartmail.agent.key.AgentKeyPrincipal) call.getArgument(0)).mailboxEmail());
        when(gateway.submit(any(), anyString(), any())).thenReturn(submitted());
    }

    @Test
    void listAndDetailExposeTheExactMailboxRecipientsBodyAndAttachments() throws Exception {
        String requestId = createPending("smk_approval", "list-1", "aGVsbG8=");
        String token = login("demo@smartmail.local");

        http.perform(get("/api/v1/agent/approvals").header("Authorization", token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.total").value(1))
                .andExpect(jsonPath("$.data.records[0].requestId").value(requestId))
                .andExpect(jsonPath("$.data.records[0].mailboxId").value(22))
                .andExpect(jsonPath("$.data.records[0].mailboxEmail").value("approval@example.net"))
                .andExpect(jsonPath("$.data.records[0].keyId").value("key_approval"))
                .andExpect(jsonPath("$.data.records[0].status").value("PENDING"))
                .andExpect(jsonPath("$.data.records[0].recipients.to[0]").value("alice@example.com"))
                .andExpect(jsonPath("$.data.records[0].attachmentCount").value(1));

        http.perform(get("/api/v1/agent/approvals/" + requestId).header("Authorization", token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.contentText").value("请查收附件。"))
                .andExpect(jsonPath("$.data.recipients.cc[0]").value("bob@example.com"))
                .andExpect(jsonPath("$.data.attachments[0].name").value("note.txt"))
                .andExpect(jsonPath("$.data.attachments[0].downloadUrl")
                        .value("/api/v1/agent/approvals/" + requestId + "/attachments/"
                                + jdbc.queryForObject("SELECT id FROM agent_send_attachment WHERE request_id=?",
                                Long.class, requestId)));

        long attachmentId = jdbc.queryForObject(
                "SELECT id FROM agent_send_attachment WHERE request_id=?", Long.class, requestId);
        http.perform(get("/api/v1/agent/approvals/" + requestId + "/attachments/" + attachmentId)
                        .header("Authorization", token))
                .andExpect(status().isOk())
                .andExpect(content().string("hello"));
    }

    @Test
    void approvalSubmitsTheStoredMailOnlyOnceEvenWhenCalledRepeatedly() throws Exception {
        String requestId = createPending("smk_approval", "approve-1", "aGVsbG8=");
        String token = login("demo@smartmail.local");

        http.perform(post("/api/v1/agent/approvals/" + requestId + "/approve")
                        .header("Authorization", token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("SUBMITTED"))
                .andExpect(jsonPath("$.data.approvedAt").isNotEmpty())
                .andExpect(jsonPath("$.data.submittedAt").isNotEmpty())
                .andExpect(jsonPath("$.data.result.messageNo").value("SM-agent-99"));

        http.perform(post("/api/v1/agent/approvals/" + requestId + "/approve")
                        .header("Authorization", token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("SUBMITTED"));

        verify(gateway, times(1)).submit(any(), eq("approval@example.net"), any());
        Map<String, Object> row = jdbc.queryForMap(
                "SELECT * FROM agent_send_request WHERE request_id=?", requestId);
        assertThat(row.get("status")).isEqualTo("SUBMITTED");
        assertThat(row.get("attempts")).isEqualTo(1);
    }

    @Test
    void rejectPreventsExecutionAndCleansUnboundAttachment() throws Exception {
        String requestId = createPending("smk_approval", "reject-1", "aGVsbG8=");
        String token = login("demo@smartmail.local");
        String storagePath = jdbc.queryForObject(
                "SELECT storage_path FROM agent_send_attachment WHERE request_id=?", String.class, requestId);

        http.perform(post("/api/v1/agent/approvals/" + requestId + "/reject")
                        .header("Authorization", token).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"reason\":\"内容不合适\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("REJECTED"))
                .andExpect(jsonPath("$.data.rejectReason").value("内容不合适"));

        http.perform(post("/api/v1/agent/approvals/" + requestId + "/approve")
                        .header("Authorization", token))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value(409));
        verify(gateway, never()).submit(any(), anyString(), any());
        assertThat(java.nio.file.Files.exists(java.nio.file.Path.of(storagePath))).isFalse();
    }

    @Test
    void revokedKeyCancelsBeforeSubmission() throws Exception {
        String requestId = createPending("smk_revoke", "revoke-1", null);
        ((StubAgentKeyAuthorizer) authorizer).revoke("key_revoke");
        String token = login("demo@smartmail.local");

        http.perform(post("/api/v1/agent/approvals/" + requestId + "/approve")
                        .header("Authorization", token))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.message").value(org.hamcrest.Matchers.containsString("已撤销")));

        Map<String, Object> row = jdbc.queryForMap(
                "SELECT * FROM agent_send_request WHERE request_id=?", requestId);
        assertThat(row.get("status")).isEqualTo("CANCELLED");
        verify(gateway, never()).submit(any(), anyString(), any());
    }

    @Test
    void policyChangedToForbiddenCancelsBeforeSubmission() throws Exception {
        String requestId = createPending("smk_policy_change", "policy-1", null);
        ((StubAgentKeyAuthorizer) authorizer).updatePolicy("key_policy_change", SendPolicy.FORBIDDEN);
        String token = login("demo@smartmail.local");

        http.perform(post("/api/v1/agent/approvals/" + requestId + "/approve")
                        .header("Authorization", token))
                .andExpect(status().isConflict());

        assertThat(jdbc.queryForObject("SELECT status FROM agent_send_request WHERE request_id=?",
                String.class, requestId)).isEqualTo("CANCELLED");
        verify(gateway, never()).submit(any(), anyString(), any());
    }

    @Test
    void concurrentApproveClaimsOnlyOnce() throws Exception {
        String requestId = createPending("smk_approval", "concurrent-1", null);
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            Callable<String> call = () -> approvals.approve(1L, requestId).status();
            Future<String> first = pool.submit(call);
            Future<String> second = pool.submit(call);
            assertThat(List.of(first.get(), second.get())).contains("SUBMITTED");
            verify(gateway, times(1)).submit(any(), anyString(), any());
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    void failedSubmissionCanBeRetriedAndUnknownNeedsExplicitConfirmation() throws Exception {
        String requestId = createPending("smk_approval", "retry-1", null);
        String token = login("demo@smartmail.local");
        when(gateway.submit(any(), anyString(), any()))
                .thenReturn(AgentSubmission.failed("SMTP 拒绝连接"), submitted());

        http.perform(post("/api/v1/agent/approvals/" + requestId + "/approve")
                        .header("Authorization", token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("FAILED"))
                .andExpect(jsonPath("$.data.submittedAt").isEmpty());

        http.perform(post("/api/v1/agent/approvals/" + requestId + "/retry")
                        .header("Authorization", token).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"confirmResubmit\":false}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("SUBMITTED"));
        verify(gateway, times(2)).submit(any(), anyString(), any());
        assertThat(jdbc.queryForObject("SELECT attempts FROM agent_send_request WHERE request_id=?",
                Integer.class, requestId)).isEqualTo(2);
    }

    @Test
    void unknownSubmissionRequiresConfirmationBeforeRetry() throws Exception {
        String requestId = createPending("smk_approval", "unknown-1", null);
        String token = login("demo@smartmail.local");
        when(gateway.submit(any(), anyString(), any()))
                .thenReturn(AgentSubmission.unknown("结果未知"), submitted());

        http.perform(post("/api/v1/agent/approvals/" + requestId + "/approve")
                        .header("Authorization", token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("UNKNOWN"));

        http.perform(post("/api/v1/agent/approvals/" + requestId + "/retry")
                        .header("Authorization", token).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"confirmResubmit\":false}"))
                .andExpect(status().isConflict());
        http.perform(post("/api/v1/agent/approvals/" + requestId + "/retry")
                        .header("Authorization", token).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"confirmResubmit\":true}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("SUBMITTED"));
        verify(gateway, times(2)).submit(any(), anyString(), any());
    }

    @Test
    void cancelByMailboxAndByKeyOnlyCancelUnexecutedRequests() throws Exception {
        String mailboxRequest = createPending("smk_approval", "cancel-1", null);
        String keyRequest = createPending("smk_policy", "cancel-2", null);
        String token = login("demo@smartmail.local");

        http.perform(post("/api/v1/agent/approvals/cancel-by-mailbox")
                        .header("Authorization", token).contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsBytes(Map.of("mailboxId", 22, "reason", "邮箱删除"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.cancelled").value(1));
        assertThat(jdbc.queryForObject("SELECT status FROM agent_send_request WHERE request_id=?",
                String.class, mailboxRequest)).isEqualTo("CANCELLED");

        http.perform(post("/internal/v1/agent/send-requests/cancel-by-key")
                        .header("X-Internal-Token", "smartmail-internal-dev-token")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsBytes(Map.of("keyId", "key_policy", "reason", "Key 撤销"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.cancelled").value(1));
        assertThat(jdbc.queryForObject("SELECT status FROM agent_send_request WHERE request_id=?",
                String.class, keyRequest)).isEqualTo("CANCELLED");
        verify(gateway, never()).submit(any(), anyString(), any());

        http.perform(post("/internal/v1/agent/send-requests/cancel-by-key")
                        .header("X-Internal-Token", "wrong")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsBytes(Map.of("keyId", "key_policy"))))
                .andExpect(status().isForbidden());
    }

    @Test
    void rejectedOrCancelledApprovalCannotBeApprovedAfterwards() throws Exception {
        String rejected = createPending("smk_approval", "reject-after-1", null);
        String cancelled = createPending("smk_approval", "cancel-after-1", null);
        String token = login("demo@smartmail.local");

        http.perform(post("/api/v1/agent/approvals/" + rejected + "/reject")
                        .header("Authorization", token))
                .andExpect(status().isOk());
        http.perform(post("/api/v1/agent/approvals/" + rejected + "/approve")
                        .header("Authorization", token))
                .andExpect(status().isConflict());

        http.perform(post("/api/v1/agent/approvals/cancel-by-mailbox")
                        .header("Authorization", token).contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsBytes(Map.of("mailboxId", 22))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.cancelled").value(1));
        http.perform(post("/api/v1/agent/approvals/" + cancelled + "/approve")
                        .header("Authorization", token))
                .andExpect(status().isConflict());
        verify(gateway, never()).submit(any(), anyString(), any());
    }

    @Test
    void approvedRequestCannotBeRejectedAfterSubmission() throws Exception {
        String requestId = createPending("smk_approval", "reject-after-submit", null);
        String token = login("demo@smartmail.local");
        http.perform(post("/api/v1/agent/approvals/" + requestId + "/approve")
                        .header("Authorization", token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("SUBMITTED"));

        http.perform(post("/api/v1/agent/approvals/" + requestId + "/reject")
                        .header("Authorization", token))
                .andExpect(status().isConflict());
        verify(gateway, times(1)).submit(any(), anyString(), any());
    }

    @Test
    void internalCancelByMailboxOnlyAffectsThatMailboxAndRequiresToken() throws Exception {
        String mailbox22 = createPending("smk_approval", "internal-1", null);
        String mailbox25 = createPending("smk_policy", "internal-2", null);

        http.perform(post("/internal/v1/agent/send-requests/cancel-by-mailbox")
                        .header("X-Internal-Token", "wrong")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsBytes(Map.of("userId", 1, "mailboxId", 22))))
                .andExpect(status().isForbidden());
        http.perform(post("/internal/v1/agent/send-requests/cancel-by-mailbox")
                        .header("X-Internal-Token", "smartmail-internal-dev-token")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsBytes(Map.of("userId", 1, "mailboxId", 22, "reason", "删除邮箱"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.cancelled").value(1));

        assertThat(jdbc.queryForObject("SELECT status FROM agent_send_request WHERE request_id=?",
                String.class, mailbox22)).isEqualTo("CANCELLED");
        assertThat(jdbc.queryForObject("SELECT status FROM agent_send_request WHERE request_id=?",
                String.class, mailbox25)).isEqualTo("PENDING");
        verify(gateway, never()).submit(any(), anyString(), any());
    }

    @Test
    void staleSubmittingIsRecoveredToUnknownBeforeRetry() throws Exception {
        String requestId = createPending("smk_approval", "stale-1", null);
        jdbc.update("UPDATE agent_send_request SET status='SUBMITTING', submitting_at=?, version=2 WHERE request_id=?",
                LocalDateTime.now().minusHours(1), requestId);
        String token = login("demo@smartmail.local");

        http.perform(post("/api/v1/agent/approvals/" + requestId + "/approve")
                        .header("Authorization", token))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.message").value(org.hamcrest.Matchers.containsString("重试")));
        assertThat(jdbc.queryForObject("SELECT status FROM agent_send_request WHERE request_id=?",
                String.class, requestId)).isEqualTo("UNKNOWN");

        http.perform(post("/api/v1/agent/approvals/" + requestId + "/retry")
                        .header("Authorization", token).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"confirmResubmit\":true}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("SUBMITTED"));
        verify(gateway, times(1)).submit(any(), anyString(), any());
    }

    @Test
    void conditionalClaimRejectsAReplayedVersionToken() {
        String requestId = createPendingWithoutException("smk_approval", "version-1");
        jdbc.update("UPDATE agent_send_request SET status='FAILED', version=7, submitting_at=NULL, "
                        + "completed_at=?, result_json='{\"status\":\"FAILED\"}' WHERE request_id=?",
                LocalDateTime.now(), requestId);
        LocalDateTime now = LocalDateTime.now();
        assertThat(requestMapper.claimForSubmission(requestId, 1L, "FAILED", 6L, now)).isZero();
        assertThat(requestMapper.claimForSubmission(requestId, 1L, "FAILED", 7L, now)).isEqualTo(1);
        assertThat(requestMapper.claimForSubmission(requestId, 1L, "FAILED", 7L, now)).isZero();
        Map<String, Object> claimed = jdbc.queryForMap(
                "SELECT status, result_json, completed_at FROM agent_send_request WHERE request_id=?", requestId);
        assertThat(claimed.get("status")).isEqualTo("SUBMITTING");
        assertThat(claimed.get("result_json")).isNull();
        assertThat(claimed.get("completed_at")).isNull();
    }

    @Test
    void tamperedAttachmentIsNotSubmitted() throws Exception {
        String requestId = createPending("smk_approval", "tamper-1", "aGVsbG8=");
        String storagePath = jdbc.queryForObject(
                "SELECT storage_path FROM agent_send_attachment WHERE request_id=?", String.class, requestId);
        java.nio.file.Files.writeString(java.nio.file.Path.of(storagePath), "jello");
        String token = login("demo@smartmail.local");

        http.perform(post("/api/v1/agent/approvals/" + requestId + "/approve")
                        .header("Authorization", token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("FAILED"))
                .andExpect(jsonPath("$.data.result.error")
                        .value(org.hamcrest.Matchers.containsString("附件")));
        verify(gateway, never()).submit(any(), anyString(), any());
    }

    @Test
    void pendingApprovalCanBeClosedButSubmittedCannot() throws Exception {
        String pending = createPending("smk_approval", "cancel-pending-1", null);
        String submitted = createPending("smk_approval", "cancel-submitted-1", null);
        String token = login("demo@smartmail.local");

        http.perform(post("/api/v1/agent/approvals/" + pending + "/cancel")
                        .header("Authorization", token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("CANCELLED"))
                .andExpect(jsonPath("$.data.result.status").value("CANCELLED"));
        http.perform(post("/api/v1/agent/approvals/" + pending + "/cancel")
                        .header("Authorization", token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("CANCELLED"));

        http.perform(post("/api/v1/agent/approvals/" + submitted + "/approve")
                        .header("Authorization", token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("SUBMITTED"));
        http.perform(post("/api/v1/agent/approvals/" + submitted + "/cancel")
                        .header("Authorization", token))
                .andExpect(status().isConflict());
    }

    @Test
    void changedAttachmentMimeSnapshotIsNotSubmitted() throws Exception {
        String requestId = createPending("smk_approval", "mime-snapshot-1", "aGVsbG8=");
        jdbc.update("UPDATE agent_send_attachment SET mime_type='application/pdf' WHERE request_id=?", requestId);
        String token = login("demo@smartmail.local");

        http.perform(post("/api/v1/agent/approvals/" + requestId + "/approve")
                        .header("Authorization", token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("FAILED"))
                .andExpect(jsonPath("$.data.result.error")
                        .value(org.hamcrest.Matchers.containsString("附件")));
        verify(gateway, never()).submit(any(), anyString(), any());
    }

    @Test
    void anotherUserCannotDownloadTheApprovalAttachment() throws Exception {
        String requestId = createPending("smk_approval", "attachment-owner-1", "aGVsbG8=");
        long attachmentId = jdbc.queryForObject(
                "SELECT id FROM agent_send_attachment WHERE request_id=?", Long.class, requestId);
        String other = login("teacher@smartmail.local");
        http.perform(get("/api/v1/agent/approvals/" + requestId + "/attachments/" + attachmentId)
                        .header("Authorization", other))
                .andExpect(status().isNotFound());
    }

    @Test
    void failedApprovalCanBeClosedAndItsAttachmentCleaned() throws Exception {
        String requestId = createPending("smk_approval", "close-failed-1", "aGVsbG8=");
        String storagePath = jdbc.queryForObject(
                "SELECT storage_path FROM agent_send_attachment WHERE request_id=?", String.class, requestId);
        String token = login("demo@smartmail.local");
        when(gateway.submit(any(), anyString(), any())).thenReturn(AgentSubmission.failed("SMTP 拒绝连接"));

        http.perform(post("/api/v1/agent/approvals/" + requestId + "/approve")
                        .header("Authorization", token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("FAILED"));

        http.perform(post("/api/v1/agent/approvals/" + requestId + "/cancel")
                        .header("Authorization", token).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"reason\":\"不再重试\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("CANCELLED"))
                .andExpect(jsonPath("$.data.result.status").value("CANCELLED"))
                .andExpect(jsonPath("$.data.errorMessage").isEmpty())
                .andExpect(jsonPath("$.data.completedAt").isNotEmpty());
        assertThat(java.nio.file.Files.exists(java.nio.file.Path.of(storagePath))).isFalse();
    }

    @Test
    void anotherUserCannotInspectOrApproveTheRequest() throws Exception {
        String requestId = createPending("smk_approval", "owner-1", null);
        String other = login("teacher@smartmail.local");
        http.perform(get("/api/v1/agent/approvals/" + requestId).header("Authorization", other))
                .andExpect(status().isNotFound());
        http.perform(post("/api/v1/agent/approvals/" + requestId + "/approve").header("Authorization", other))
                .andExpect(status().isNotFound());
        verify(gateway, never()).submit(any(), anyString(), any());
    }

    private String createPendingWithoutException(String key, String clientRequestId) {
        try {
            return createPending(key, clientRequestId, null);
        } catch (Exception ex) {
            throw new RuntimeException(ex);
        }
    }

    private String createPending(String key, String clientRequestId, String attachmentBase64) throws Exception {
        var request = new java.util.LinkedHashMap<String, Object>();
        request.put("to", List.of("alice@example.com"));
        request.put("cc", List.of("bob@example.com"));
        request.put("subject", "审批请求 " + clientRequestId);
        request.put("contentText", "请查收附件。");
        request.put("clientRequestId", clientRequestId);
        if (attachmentBase64 != null) {
            request.put("attachments", List.of(Map.of(
                    "name", "note.txt", "mimeType", "text/plain", "contentBase64", attachmentBase64)));
        }
        var response = http.perform(post("/api/v1/agent/mail/send")
                        .header("X-SMail-Key", key)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsBytes(request)))
                .andExpect(status().isAccepted()).andReturn().getResponse();
        return json.readTree(response.getContentAsString()).path("data").path("requestId").asText();
    }

    private String login(String email) throws Exception {
        var response = http.perform(post("/api/v1/auth/login").contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsBytes(Map.of("email", email, "password", "Password123!"))))
                .andExpect(status().isOk()).andReturn().getResponse();
        return "Bearer " + json.readTree(response.getContentAsString()).path("data").path("token").asText();
    }

    private AgentSubmission submitted() {
        return AgentSubmission.submitted(new MailSendResponse(
                99L, "SM-agent-99", List.of(), List.of(), List.of("alice@example.com")));
    }
}
