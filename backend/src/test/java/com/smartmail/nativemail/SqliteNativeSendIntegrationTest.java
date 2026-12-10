package com.smartmail.nativemail;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.smartmail.attachment.service.AttachmentService;
import com.zaxxer.hikari.HikariDataSource;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import javax.sql.DataSource;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * SQLite 单写者连接池下的原生邮箱真实发信与失败重试。
 *
 * <p>SMail Server 由进程内 HTTP 替身提供，不访问真实上游。重点验证：外层写事务不再跨越
 * 网络提交，意图（独立事务）→ 投递（无事务）→ 本地落地（单事务）三段边界在单连接池上
 * 不死锁，且响应丢失后的重试仍复用同一 Idempotency-Key、不重复创建 submission。</p>
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("sqlite")
class SqliteNativeSendIntegrationTest {

    private static final Path DATABASE;
    private static final Path ATTACHMENTS;
    private static final NativeServerStub SERVER = new NativeServerStub("sqlite-native-send-token");

    static {
        try {
            Path root = Files.createTempDirectory("smartmail-sqlite-native-send");
            DATABASE = root.resolve("smartmail.db");
            ATTACHMENTS = root.resolve("attachments");
            Files.createDirectories(ATTACHMENTS);
        } catch (Exception ex) {
            throw new IllegalStateException(ex);
        }
    }

    @DynamicPropertySource
    static void sqliteProperties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", () -> "jdbc:sqlite:" + DATABASE.toString().replace('\\', '/')
                + "?journal_mode=WAL&busy_timeout=5000&foreign_keys=on&synchronous=NORMAL");
        registry.add("smartmail.storage.attachment-path", ATTACHMENTS::toString);
        registry.add("smartmail.provider-sync-delay-ms", () -> "3600000");
        registry.add("smartmail.ai.enabled", () -> "false");
        registry.add("smartmail.demo-seed.enabled", () -> "false");
        registry.add("smartmail.auth.token-secret", () -> "sqlite-native-send-test-secret");
        registry.add("smartmail.native.base-url", SERVER::baseUrl);
        registry.add("smartmail.native.token", SERVER::token);
        registry.add("smartmail.native.domain", () -> "smail.test");
        registry.add("smartmail.native.read-timeout-ms", () -> "3000");
    }

    @AfterAll
    static void stopServer() {
        SERVER.close();
    }

    @Autowired MockMvc http;
    @Autowired ObjectMapper json;
    @Autowired JdbcTemplate jdbc;
    @Autowired DataSource dataSource;
    @Autowired AttachmentService attachmentService;

    @Test
    void usesSingleConnectionPoolTheBlockerScenario() {
        assertThat(dataSource).isInstanceOf(HikariDataSource.class);
        assertThat(((HikariDataSource) dataSource).getMaximumPoolSize()).isEqualTo(1);
    }

    @Test
    void nativeSendWritesLocalMailAndTracksDelivery() throws Exception {
        String token = login(register());
        long mailboxId = createMailbox(token);
        String serverMailboxId = jdbc.queryForObject(
                "SELECT server_mailbox_id FROM native_mailbox WHERE id=?", String.class, mailboxId);

        JsonNode sent = send(token, mailboxId, "Native send works", "Hello native send");
        long mailId = sent.path("data").path("mailId").asLong();
        assertThat(mailId).isPositive();
        assertThat(sent.path("data").path("delivery").path("submitted").get(0).asText())
                .isEqualTo("bob@gmail.com");

        assertThat(jdbc.queryForObject(
                "SELECT COUNT(*) FROM mail_message WHERE id=? AND sender_email LIKE '%@smail.test'",
                Integer.class, mailId)).isEqualTo(1);
        assertThat(jdbc.queryForObject(
                "SELECT COUNT(*) FROM mailbox_item WHERE mail_id=? AND folder='SENT'",
                Integer.class, mailId)).isEqualTo(1);
        assertThat(jdbc.queryForObject(
                "SELECT COUNT(*) FROM mail_recipient WHERE mail_id=? AND recipient_type='TO'",
                Integer.class, mailId)).isEqualTo(1);
        String submissionId = jdbc.queryForObject(
                "SELECT server_submission_id FROM native_submission WHERE mailbox_id=? AND mail_id=?",
                String.class, mailboxId, mailId);
        assertThat(submissionId).isNotBlank();

        http.perform(get("/api/v1/native-mailboxes/" + mailboxId + "/messages/" + mailId + "/delivery")
                        .header("Authorization", bearer(token)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("QUEUED"));
        SERVER.deliver(submissionId);
        http.perform(get("/api/v1/native-mailboxes/" + mailboxId + "/messages/" + mailId + "/delivery")
                        .header("Authorization", bearer(token)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("DELIVERED"));
        assertThat(SERVER.submissionCount(serverMailboxId)).isEqualTo(1);
    }

    @Test
    void responseLossRetriesWithSameIdempotencyKeyAndOnlyOneLocalMail() throws Exception {
        String token = login(register());
        long mailboxId = createMailbox(token);
        String serverMailboxId = jdbc.queryForObject(
                "SELECT server_mailbox_id FROM native_mailbox WHERE id=?", String.class, mailboxId);

        SERVER.failNextSubmitsAfterCreating(1);
        http.perform(post("/api/v1/mails").header("Authorization", bearer(token))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(sendBody(mailboxId, "Idempotent native send", "same body")))
                .andExpect(status().isServiceUnavailable());

        // 意图已提交，但本地落地未发生：没有本地邮件，submission 尚未绑定 mail_id。
        assertThat(jdbc.queryForObject(
                "SELECT COUNT(*) FROM mail_message WHERE subject='Idempotent native send'",
                Integer.class)).isZero();
        assertThat(jdbc.queryForObject(
                "SELECT COUNT(*) FROM native_submission WHERE mailbox_id=? AND mail_id IS NULL " +
                        "AND status IN ('QUEUED','UNKNOWN')", Integer.class, mailboxId)).isEqualTo(1);

        JsonNode retried = send(token, mailboxId, "Idempotent native send", "same body");
        long mailId = retried.path("data").path("mailId").asLong();
        assertThat(mailId).isPositive();
        assertThat(SERVER.submissionCount(serverMailboxId)).isEqualTo(1);
        assertThat(jdbc.queryForObject(
                "SELECT COUNT(*) FROM mail_message WHERE subject='Idempotent native send'",
                Integer.class)).isEqualTo(1);
        assertThat(jdbc.queryForObject(
                "SELECT COUNT(*) FROM native_submission WHERE mailbox_id=? AND mail_id=?",
                Integer.class, mailboxId, mailId)).isEqualTo(1);
    }

    @Test
    void terminalStatusWithLocalLandingFailureRetriesWithSameIdempotencyKey() throws Exception {
        String token = login(register());
        long mailboxId = createMailbox(token);
        String serverMailboxId = jdbc.queryForObject(
                "SELECT server_mailbox_id FROM native_mailbox WHERE id=?", String.class, mailboxId);

        // Server 在提交响应里直接返回终态 DELIVERED，同时本地落地因邮箱状态变化而失败。
        SERVER.deliverNextSubmits(1);
        SERVER.beforeSubmitResponse(() -> {
            jdbc.update("UPDATE native_mailbox SET status='DELETING' WHERE id=?", mailboxId);
            jdbc.update("UPDATE mail_account SET revision=revision+1 WHERE id=?", mailboxId);
        });
        try {
            MvcResult failed = postMails(token, sendBody(mailboxId, "Delivered but not landed", "body"));
            assertThat(failed.getResponse().getStatus()).isIn(409, 503);
        } finally {
            SERVER.beforeSubmitResponse(null);
            jdbc.update("UPDATE native_mailbox SET status='ACTIVE' WHERE id=?", mailboxId);
        }

        // 终态已回写，但本地未落地：submission 仍未绑定 mail_id。
        assertThat(jdbc.queryForObject(
                "SELECT COUNT(*) FROM mail_message WHERE subject='Delivered but not landed'",
                Integer.class)).isZero();
        String firstKey = jdbc.queryForObject(
                "SELECT idempotency_key FROM native_submission WHERE mailbox_id=? AND mail_id IS NULL",
                String.class, mailboxId);
        assertThat(jdbc.queryForObject(
                "SELECT status FROM native_submission WHERE idempotency_key=?", String.class, firstKey))
                .isEqualTo("DELIVERED");

        // 重试必须以同一 Idempotency-Key 恢复，否则会把同一封邮件重复投递。
        send(token, mailboxId, "Delivered but not landed", "body");

        assertThat(jdbc.queryForObject(
                "SELECT COUNT(*) FROM native_submission WHERE mailbox_id=?", Integer.class, mailboxId)).isEqualTo(1);
        assertThat(jdbc.queryForObject(
                "SELECT idempotency_key FROM native_submission WHERE mailbox_id=?", String.class, mailboxId))
                .isEqualTo(firstKey);
        assertThat(SERVER.lastIdempotencyKey()).isEqualTo(firstKey);
        assertThat(SERVER.submissionCount(serverMailboxId)).isEqualTo(1);
        assertThat(jdbc.queryForObject(
                "SELECT COUNT(*) FROM mail_message WHERE subject='Delivered but not landed'",
                Integer.class)).isEqualTo(1);
        assertThat(jdbc.queryForObject(
                "SELECT COUNT(*) FROM native_submission WHERE mailbox_id=? AND mail_id IS NOT NULL",
                Integer.class, mailboxId)).isEqualTo(1);
    }

    @Test
    void failedIntentIsNotReusedAndRetryCreatesFreshIdempotencyKey() throws Exception {
        String token = login(register());
        long mailboxId = createMailbox(token);
        String serverMailboxId = jdbc.queryForObject(
                "SELECT server_mailbox_id FROM native_mailbox WHERE id=?", String.class, mailboxId);

        // 先制造一条未绑定的 UNKNOWN 意图，再把它标成 FAILED（Server 明确拒绝的终态）。
        SERVER.failNextSubmitsAfterCreating(1);
        assertThat(postMails(token, sendBody(mailboxId, "Failed intent", "body")).getResponse().getStatus())
                .isEqualTo(503);
        String failedKey = jdbc.queryForObject(
                "SELECT idempotency_key FROM native_submission WHERE mailbox_id=? AND mail_id IS NULL",
                String.class, mailboxId);
        jdbc.update("UPDATE native_submission SET status='FAILED' WHERE idempotency_key=?", failedKey);

        send(token, mailboxId, "Failed intent", "body");

        assertThat(jdbc.queryForObject(
                "SELECT COUNT(*) FROM native_submission WHERE mailbox_id=?", Integer.class, mailboxId)).isEqualTo(2);
        assertThat(jdbc.queryForObject(
                "SELECT COUNT(*) FROM native_submission WHERE mailbox_id=? AND idempotency_key=?",
                Integer.class, mailboxId, failedKey)).isEqualTo(1);
        String newKey = jdbc.queryForObject(
                "SELECT idempotency_key FROM native_submission WHERE mailbox_id=? AND mail_id IS NOT NULL",
                String.class, mailboxId);
        assertThat(newKey).isNotEqualTo(failedKey);
        // 首次请求已创建 1 条 submission，FAILED 后的重试新建了第 2 条。
        assertThat(SERVER.submissionCount(serverMailboxId)).isEqualTo(2);
        assertThat(jdbc.queryForObject(
                "SELECT COUNT(*) FROM mail_message WHERE subject='Failed intent'", Integer.class)).isEqualTo(1);
    }

    @Test
    void duplicateAttachmentIdsAreRejectedBeforeRemoteSubmit() throws Exception {
        String token = login(register());
        long mailboxId = createMailbox(token);
        String serverMailboxId = jdbc.queryForObject(
                "SELECT server_mailbox_id FROM native_mailbox WHERE id=?", String.class, mailboxId);
        long pendingId = upload(token, "duplicate.txt");

        MvcResult rejected = postMails(token, sendBodyWithAttachments(
                mailboxId, "Duplicate attachment", "body", List.of(pendingId, pendingId)));
        assertThat(rejected.getResponse().getStatus()).isEqualTo(400);
        assertThat(SERVER.submissionCount(serverMailboxId)).isZero();
        assertThat(jdbc.queryForObject("SELECT status FROM pending_attachment WHERE id=?",
                String.class, pendingId)).isEqualTo("UPLOADED");
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM mail_message WHERE subject='Duplicate attachment'",
                Integer.class)).isZero();
    }

    @Test
    void concurrentSameAttachmentOnlyOneSendClaimsIt() throws Exception {
        String token = login(register());
        long mailboxId = createMailbox(token);
        String serverMailboxId = jdbc.queryForObject(
                "SELECT server_mailbox_id FROM native_mailbox WHERE id=?", String.class, mailboxId);
        long pendingId = upload(token, "race.txt");
        String body = sendBodyWithAttachments(mailboxId, "Concurrent attachment", "body", List.of(pendingId));

        List<Integer> statuses = runConcurrently(token, body);
        assertThat(statuses).containsExactlyInAnyOrder(200, 400);
        assertThat(SERVER.submissionCount(serverMailboxId)).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM mail_message WHERE subject='Concurrent attachment'",
                Integer.class)).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT status FROM pending_attachment WHERE id=?",
                String.class, pendingId)).isEqualTo("BOUND");
    }

    @Test
    void newRequestAfterBoundSubmissionCreatesFreshIntent() throws Exception {
        String token = login(register());
        long mailboxId = createMailbox(token);
        String serverMailboxId = jdbc.queryForObject(
                "SELECT server_mailbox_id FROM native_mailbox WHERE id=?", String.class, mailboxId);

        long firstMailId = send(token, mailboxId, "Same content twice", "same body")
                .path("data").path("mailId").asLong();
        long secondMailId = send(token, mailboxId, "Same content twice", "same body")
                .path("data").path("mailId").asLong();

        assertThat(secondMailId).isNotEqualTo(firstMailId);
        assertThat(SERVER.submissionCount(serverMailboxId)).isEqualTo(2);
        assertThat(jdbc.queryForObject(
                "SELECT COUNT(*) FROM mail_message WHERE subject='Same content twice'",
                Integer.class)).isEqualTo(2);
        assertThat(jdbc.queryForObject(
                "SELECT COUNT(DISTINCT mail_id) FROM native_submission WHERE mailbox_id=? AND mail_id IS NOT NULL",
                Integer.class, mailboxId)).isEqualTo(2);
    }

    @Test
    void concurrentSameContentRecoversUnboundThenCreatesFreshIntent() throws Exception {
        String token = login(register());
        long mailboxId = createMailbox(token);
        String serverMailboxId = jdbc.queryForObject(
                "SELECT server_mailbox_id FROM native_mailbox WHERE id=?", String.class, mailboxId);
        SERVER.failNextSubmitsAfterCreating(1);
        String body = sendBody(mailboxId, "Concurrent boundary", "same body");
        assertThat(postMails(token, body).getResponse().getStatus()).isEqualTo(503);

        List<Integer> statuses = runConcurrently(token, body);
        assertThat(statuses).containsOnly(200);
        // 有界互斥串行化整个流程：第一个请求恢复未绑定意图并落地，第二个在绑定后创建新意图。
        assertThat(SERVER.submissionCount(serverMailboxId)).isEqualTo(2);
        assertThat(jdbc.queryForObject(
                "SELECT COUNT(*) FROM mail_message WHERE subject='Concurrent boundary'",
                Integer.class)).isEqualTo(2);
        assertThat(jdbc.queryForObject(
                "SELECT COUNT(*) FROM native_submission WHERE mailbox_id=? AND mail_id IS NOT NULL",
                Integer.class, mailboxId)).isEqualTo(2);
        assertThat(jdbc.queryForObject(
                "SELECT COUNT(DISTINCT mail_id) FROM native_submission WHERE mailbox_id=? AND mail_id IS NOT NULL",
                Integer.class, mailboxId)).isEqualTo(2);
    }

    @Test
    void deletingClaimedAttachmentIsRejectedAndKeepsFile() throws Exception {
        String email = register();
        String token = login(email);
        long userId = userId(email);
        long pendingId = upload(token, "claimed-delete.txt");
        attachmentService.claimForSend(userId, List.of(pendingId));
        String storagePath = jdbc.queryForObject(
                "SELECT storage_path FROM pending_attachment WHERE id=?", String.class, pendingId);

        MvcResult result = http.perform(delete("/api/v1/compose/attachments/" + pendingId)
                        .header("Authorization", bearer(token)))
                .andReturn();
        assertThat(result.getResponse().getStatus()).isEqualTo(409);
        assertThat(jdbc.queryForObject("SELECT status FROM pending_attachment WHERE id=?",
                String.class, pendingId)).isEqualTo("CLAIMED");
        assertThat(Files.exists(Path.of(storagePath))).isTrue();
        attachmentService.releaseClaims(userId, List.of(pendingId));
    }

    @Test
    void staleClaimIsReclaimedBeforeDelete() throws Exception {
        String email = register();
        String token = login(email);
        long pendingId = upload(token, "stale-claim.txt");
        String storagePath = jdbc.queryForObject(
                "SELECT storage_path FROM pending_attachment WHERE id=?", String.class, pendingId);
        jdbc.update("UPDATE pending_attachment SET status='CLAIMED', updated_at=? WHERE id=?",
                LocalDateTime.now().minusMinutes(30), pendingId);

        http.perform(delete("/api/v1/compose/attachments/" + pendingId)
                        .header("Authorization", bearer(token)))
                .andExpect(status().isOk());
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM pending_attachment WHERE id=?",
                Integer.class, pendingId)).isZero();
        assertThat(Files.exists(Path.of(storagePath))).isFalse();
    }

    @Test
    void staleClaimIsOnlyReclaimedByItsOwnUploader() throws Exception {
        // 用户 A：过期 CLAIMED 占用。
        String ownerEmail = register();
        String ownerToken = login(ownerEmail);
        long ownerId = userId(ownerEmail);
        long ownerAttachment = upload(ownerToken, "owner-stale.txt");
        jdbc.update("UPDATE pending_attachment SET status='CLAIMED', updated_at=? WHERE id=?",
                LocalDateTime.now().minusMinutes(30), ownerAttachment);

        // 用户 B：claim 与删除两个入口都应只回收 B 自己的过期占用。
        String otherEmail = register();
        String otherToken = login(otherEmail);
        long otherId = userId(otherEmail);
        long otherClaimed = upload(otherToken, "other-claimed.txt");
        attachmentService.claimForSend(otherId, List.of(otherClaimed));
        long otherDeleted = upload(otherToken, "other-deleted.txt");
        http.perform(delete("/api/v1/compose/attachments/" + otherDeleted)
                        .header("Authorization", bearer(otherToken)))
                .andExpect(status().isOk());
        assertThat(jdbc.queryForObject("SELECT status FROM pending_attachment WHERE id=?",
                String.class, ownerAttachment)).isEqualTo("CLAIMED");

        // A 自己触发 claim 时，A 的过期占用才被回收到 UPLOADED。
        long ownerSecond = upload(ownerToken, "owner-second.txt");
        attachmentService.claimForSend(ownerId, List.of(ownerSecond));
        assertThat(jdbc.queryForObject("SELECT status FROM pending_attachment WHERE id=?",
                String.class, ownerAttachment)).isEqualTo("UPLOADED");

        attachmentService.releaseClaims(otherId, List.of(otherClaimed));
        attachmentService.releaseClaims(ownerId, List.of(ownerSecond));
    }

    @Test
    void landingRejectsWhenMailboxDeletedDuringSubmit() throws Exception {
        String token = login(register());
        long mailboxId = createMailbox(token);
        SERVER.beforeSubmitResponse(() -> {
            jdbc.update("UPDATE native_mailbox SET status='DELETING' WHERE id=?", mailboxId);
            jdbc.update("UPDATE mail_account SET revision=revision+1 WHERE id=?", mailboxId);
        });
        try {
            MvcResult result = postMails(token, sendBody(mailboxId, "Deleted during submit", "body"));
            assertThat(result.getResponse().getStatus()).isIn(409, 503);
        } finally {
            SERVER.beforeSubmitResponse(null);
        }
        assertThat(jdbc.queryForObject(
                "SELECT COUNT(*) FROM mail_message WHERE subject='Deleted during submit'",
                Integer.class)).isZero();
    }

    // ------------------------------------------------------------------ helpers

    private List<Integer> runConcurrently(String token, String body) throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            Callable<Integer> call = () -> postMails(token, body).getResponse().getStatus();
            List<Future<Integer>> futures = pool.invokeAll(List.of(call, call));
            List<Integer> statuses = new ArrayList<>();
            for (Future<Integer> future : futures) {
                statuses.add(future.get(30, TimeUnit.SECONDS));
            }
            return statuses;
        } finally {
            pool.shutdownNow();
        }
    }

    private String register() throws Exception {
        String email = "native-send-" + UUID.randomUUID() + "@example.test";
        MvcResult result = http.perform(post("/api/v1/auth/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsBytes(Map.of(
                                "email", email, "username", "Native Send", "password", "Password123!"))))
                .andExpect(status().isOk())
                .andReturn();
        return json.readTree(result.getResponse().getContentAsString(StandardCharsets.UTF_8))
                .path("data").path("email").asText();
    }

    private String login(String email) throws Exception {
        MvcResult result = http.perform(post("/api/v1/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsBytes(Map.of("email", email, "password", "Password123!"))))
                .andExpect(status().isOk())
                .andReturn();
        return json.readTree(result.getResponse().getContentAsString(StandardCharsets.UTF_8))
                .path("data").path("token").asText();
    }

    private long userId(String email) {
        return jdbc.queryForObject("SELECT id FROM sys_user WHERE email=?", Long.class, email);
    }

    private long createMailbox(String token) throws Exception {
        String localPart = "native" + UUID.randomUUID().toString().replace("-", "").substring(0, 12);
        MvcResult result = http.perform(post("/api/v1/native-mailboxes")
                        .header("Authorization", bearer(token))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsBytes(Map.of("localPart", localPart, "displayName", "Native Send"))))
                .andExpect(status().isOk())
                .andReturn();
        return json.readTree(result.getResponse().getContentAsString(StandardCharsets.UTF_8))
                .path("data").path("id").asLong();
    }

    private JsonNode send(String token, long mailboxId, String subject, String content) throws Exception {
        MvcResult result = http.perform(post("/api/v1/mails")
                        .header("Authorization", bearer(token))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(sendBody(mailboxId, subject, content)))
                .andExpect(status().isOk())
                .andReturn();
        return json.readTree(result.getResponse().getContentAsString(StandardCharsets.UTF_8));
    }

    private long upload(String token, String filename) throws Exception {
        MvcResult result = http.perform(multipart("/api/v1/compose/attachments")
                        .file(new MockMultipartFile("file", filename, "text/plain",
                                ("content-" + filename).getBytes(StandardCharsets.UTF_8)))
                        .header("Authorization", bearer(token)))
                .andExpect(status().isOk())
                .andReturn();
        return json.readTree(result.getResponse().getContentAsString(StandardCharsets.UTF_8))
                .path("data").path("pendingAttachmentId").asLong();
    }

    private MvcResult postMails(String token, String body) throws Exception {
        return http.perform(post("/api/v1/mails")
                        .header("Authorization", bearer(token))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andReturn();
    }

    private String sendBody(long mailboxId, String subject, String content) throws Exception {
        return json.writeValueAsString(Map.of(
                "accountId", mailboxId,
                "to", List.of("bob@gmail.com"),
                "subject", subject,
                "contentText", content));
    }

    private String sendBodyWithAttachments(long mailboxId, String subject, String content,
                                           List<Long> pendingIds) throws Exception {
        return json.writeValueAsString(Map.of(
                "accountId", mailboxId,
                "to", List.of("bob@gmail.com"),
                "subject", subject,
                "contentText", content,
                "pendingAttachmentIds", pendingIds));
    }

    private static String bearer(String token) {
        return "Bearer " + token;
    }
}
