package com.smartmail.nativemail;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.SpyBean;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;

import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 原生邮箱生命周期、删除重试、同址重建、同步读取附件与发信投递状态的端到端 Core 测试。
 * SMail Server 由进程内 HTTP 替身提供，覆盖契约状态码与幂等语义。
 */
@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:native-lifecycle;MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1",
        "smartmail.attachment.storage-root=${java.io.tmpdir}/smartmail-native-lifecycle",
        "smartmail.provider-sync-delay-ms=3600000",
        "smartmail.native.read-timeout-ms=3000",
        "smartmail.native.sync-page-size=2",
        "smartmail.native.sync-max-pages=2"
})
@AutoConfigureMockMvc
class NativeMailboxLifecycleTest {
    private static final NativeServerStub SERVER = new NativeServerStub();
    private static final String RAW = """
            From: Alice <alice@gmail.com>
            To: review@smail.test
            Subject: Hello native
            Message-ID: <first@example.net>
            MIME-Version: 1.0
            Content-Type: multipart/mixed; boundary="test"

            --test
            Content-Type: text/plain; charset=UTF-8

            Native body.
            --test
            Content-Type: text/plain; name="note.txt"
            Content-Disposition: attachment; filename="note.txt"

            file-content
            --test--
            """;

    @DynamicPropertySource
    static void nativeProperties(DynamicPropertyRegistry registry) {
        registry.add("smartmail.native.base-url", SERVER::baseUrl);
        registry.add("smartmail.native.token", SERVER::token);
        registry.add("smartmail.native.domain", () -> "smail.test");
    }

    @AfterAll
    static void stopServer() {
        SERVER.close();
    }

    @Autowired MockMvc http;
    @Autowired ObjectMapper json;
    @Autowired JdbcTemplate jdbc;
    @SpyBean NativeServerClient client;

    @BeforeEach
    void prepare() {
        jdbc.execute("CREATE TABLE IF NOT EXISTS agent_api_key (" +
                "id BIGINT AUTO_INCREMENT PRIMARY KEY, user_id BIGINT NOT NULL, mailbox_type VARCHAR(20) NOT NULL, " +
                "mailbox_id BIGINT NOT NULL, status VARCHAR(16) NOT NULL, revoked_at TIMESTAMP NULL, " +
                "revoked_reason VARCHAR(255) NULL)");
        jdbc.execute("CREATE TABLE IF NOT EXISTS agent_send_request (" +
                "request_id VARCHAR(64) PRIMARY KEY, user_id BIGINT NOT NULL, mailbox_id BIGINT NOT NULL, " +
                "status VARCHAR(20) NOT NULL, version BIGINT NOT NULL DEFAULT 0, cancel_reason VARCHAR(500) NULL, " +
                "cancelled_at TIMESTAMP NULL, updated_at TIMESTAMP NULL)");
        jdbc.execute("CREATE TABLE IF NOT EXISTS agent_send_attachment (" +
                "id BIGINT AUTO_INCREMENT PRIMARY KEY, request_id VARCHAR(64) NOT NULL, " +
                "pending_attachment_id BIGINT NULL)");
        jdbc.update("DELETE FROM agent_api_key");
        jdbc.update("DELETE FROM agent_send_request");
        jdbc.update("DELETE FROM agent_send_attachment");
        SERVER.failEveryDelete(false);
        SERVER.failEveryCreate(false);
        SERVER.failEverySubmit(false);
        SERVER.failNextDeletes(0);
        SERVER.failNextCreates(0);
        SERVER.failNextCreatesAfterCreating(0);
        SERVER.failNextSubmitsAfterCreating(0);
    }

    @Test
    void createsListsAndRejectsDuplicateOrWrongAddress() throws Exception {
        String token = login();
        var created = create(token, "review-a", "Review Agent");
        long id = created.path("data").path("id").asLong();
        String address = created.path("data").path("address").asText();
        assertThat(address).isEqualTo("review-a@smail.test");
        assertThat(created.path("data").path("status").asText()).isEqualTo("ACTIVE");
        assertThat(created.path("data").path("accountId").asLong()).isEqualTo(id);
        assertThat(created.path("data").path("generation").asInt()).isEqualTo(1);

        String serverId = jdbc.queryForObject("SELECT server_mailbox_id FROM native_mailbox WHERE id=?",
                String.class, id);
        assertThat(serverId).isNotBlank().isEqualTo(SERVER.mailboxIdByAddress("review-a@smail.test"));
        assertThat(jdbc.queryForObject("SELECT provider FROM mail_account WHERE id=?", String.class, id))
                .isEqualTo("NATIVE");

        http.perform(get("/api/v1/native-mailboxes").header("Authorization", token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data[0].id").value(id))
                .andExpect(jsonPath("$.data[0].address").value(address));

        createRaw(token, "review-a", null).andExpect(status().isConflict());
        http.perform(get("/api/v1/native-mailboxes/" + id).header("Authorization", token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("ACTIVE"));

        http.perform(delete("/api/v1/native-mailboxes/" + id).header("Authorization", token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"confirmAddress\":\"wrong@smail.test\"}"))
                .andExpect(status().isBadRequest());
        assertThat(jdbc.queryForObject("SELECT status FROM native_mailbox WHERE id=?", String.class, id))
                .isEqualTo("ACTIVE");

        // 其他用户看不到也删不掉该邮箱。
        String other = loginAs("teacher@smartmail.local");
        http.perform(get("/api/v1/native-mailboxes/" + id).header("Authorization", other))
                .andExpect(status().isNotFound());
    }

    @Test
    void deleteRequiresFullAddressAndClosesKeysApprovalsThenRetriesSafely() throws Exception {
        String token = login();
        long userId = userId();
        long id = create(token, "review-b", null).path("data").path("id").asLong();
        String address = "review-b@smail.test";
        String serverId = jdbc.queryForObject(
                "SELECT server_mailbox_id FROM native_mailbox WHERE id=?", String.class, id);
        var serverMessage = SERVER.addMessage(serverId, "alice@gmail.com", "Delete cleanup", RAW,
                Map.of("att-del", "delete-file".getBytes(StandardCharsets.UTF_8)));
        sync(token, id).andExpect(status().isOk());
        long mailId = jdbc.queryForObject(
                "SELECT mail_id FROM mail_provider_message WHERE account_id=? AND remote_key=?",
                Long.class, id, serverMessage.id());
        long itemId = jdbc.queryForObject("SELECT id FROM mailbox_item WHERE mail_id=?", Long.class, mailId);
        String attachmentPath = jdbc.queryForObject(
                "SELECT storage_path FROM mail_attachment WHERE mail_id=?", String.class, mailId);
        jdbc.update("INSERT INTO mail_category(user_id,name,color,sort_order) VALUES(?, '清理测试', '#000000', 9)",
                userId);
        long categoryId = jdbc.queryForObject("SELECT id FROM mail_category WHERE user_id=? AND name='清理测试'",
                Long.class, userId);
        jdbc.update("INSERT INTO mail_category_assignment(user_id, category_id, mail_id, assignment_source) " +
                "VALUES(?, ?, ?, 'AI')", userId, categoryId, mailId);
        jdbc.update("INSERT INTO mail_ai_result(mail_id, user_id, result_type, result_json, status) " +
                "VALUES(?, ?, 'ANALYSIS', '{}', 'SUCCEEDED')", mailId, userId);
        jdbc.update("INSERT INTO pending_attachment(uploader_id, original_name, storage_path, status, bound_mail_id) " +
                "VALUES(?, 'legacy.txt', ?, 'BOUND', ?)", userId, attachmentPath, mailId);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM ai_analysis_task WHERE mail_id=?", Long.class, mailId))
                .isGreaterThanOrEqualTo(0);
        jdbc.update("INSERT INTO agent_api_key(user_id, mailbox_type, mailbox_id, name, key_prefix, key_hash, status) " +
                "VALUES(?, 'ACCOUNT', ?, 'e2e', 'smk_e2e', ?, 'ACTIVE')", userId, id, "hash-" + id);
        jdbc.update("INSERT INTO agent_send_request(request_id, user_id, mailbox_id, mailbox_kind, " +
                        "mailbox_email, key_id, send_policy, payload_hash, recipients_json, subject, status) " +
                        "VALUES(?, ?, ?, 'CONNECTED', ?, 'test-key', 'APPROVAL_REQUIRED', 'hash', '[]', 'e2e', 'PENDING')",
                "req-" + id, userId, id, "review-b@smail.test");

        SERVER.failNextDeletes(1);
        http.perform(delete("/api/v1/native-mailboxes/" + id).header("Authorization", token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"confirmAddress\":\"" + address + "\"}"))
                .andExpect(status().isServiceUnavailable());
        assertThat(jdbc.queryForObject("SELECT status FROM native_mailbox WHERE id=?", String.class, id))
                .isEqualTo("DELETING");
        assertThat(jdbc.queryForObject("SELECT status FROM agent_api_key WHERE mailbox_id=?", String.class, id))
                .isEqualTo("REVOKED");
        assertThat(jdbc.queryForObject("SELECT status FROM agent_send_request WHERE mailbox_id=?", String.class, id))
                .isEqualTo("CANCELLED");
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM mail_account WHERE id=?", Long.class, id)).isEqualTo(1);
        // 删除失败关闭期间，已缓存邮件立即不可读，附件也不可下载。
        http.perform(get("/api/v1/mails/" + mailId).header("Authorization", token))
                .andExpect(status().isNotFound());
        long attachmentId = jdbc.queryForObject("SELECT id FROM mail_attachment WHERE mail_id=?", Long.class, mailId);
        assertThat(http.perform(get("/api/v1/attachments/" + attachmentId + "/download")
                .header("Authorization", token)).andReturn().getResponse().getStatus()).isIn(403, 404);

        // 删除未完成期间，旧邮箱不能发信或读取。
        http.perform(post("/api/v1/mails").header("Authorization", token).contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of("accountId", id, "to", java.util.List.of("bob@gmail.com"),
                                "subject", "blocked", "contentText", "blocked"))))
                .andExpect(status().isConflict());

        var retried = http.perform(delete("/api/v1/native-mailboxes/" + id).header("Authorization", token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"confirmAddress\":\"" + address + "\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("DELETED"))
                .andExpect(jsonPath("$.data.alreadyDeleted").value(false))
                .andExpect(jsonPath("$.data.revokedKeyCount").value(1))
                .andExpect(jsonPath("$.data.cancelledApprovalCount").value(1))
                .andReturn();
        assertThat(SERVER.deleted(jdbc.queryForObject(
                "SELECT server_mailbox_id FROM native_mailbox WHERE id=?", String.class, id))).isTrue();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM mail_account WHERE id=?", Long.class, id)).isZero();
        assertThat(jdbc.queryForObject("SELECT status FROM native_mailbox WHERE id=?", String.class, id))
                .isEqualTo("DELETED");
        assertThat(jdbc.queryForObject("SELECT status FROM agent_api_key WHERE mailbox_id=?", String.class, id))
                .isEqualTo("REVOKED");
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM mail_message WHERE id=?", Long.class, mailId)).isZero();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM mailbox_item WHERE id=?", Long.class, itemId)).isZero();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM mail_attachment WHERE mail_id=?", Long.class, mailId)).isZero();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM mail_provider_message WHERE account_id=?",
                Long.class, id)).isZero();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM mail_recipient WHERE mail_id=?", Long.class, mailId)).isZero();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM mail_category_assignment WHERE mail_id=?",
                Long.class, mailId)).isZero();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM mail_ai_result WHERE mail_id=?", Long.class, mailId)).isZero();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM ai_analysis_task WHERE mail_id=?", Long.class, mailId)).isZero();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM pending_attachment WHERE bound_mail_id=?",
                Long.class, mailId)).isZero();
        assertThat(java.nio.file.Files.exists(java.nio.file.Path.of(attachmentPath))).isFalse();

        http.perform(get("/api/v1/native-mailboxes/" + id).header("Authorization", token))
                .andExpect(status().isGone());

        http.perform(delete("/api/v1/native-mailboxes/" + id).header("Authorization", token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"confirmAddress\":\"wrong@smail.test\"}"))
                .andExpect(status().isBadRequest());
        http.perform(delete("/api/v1/native-mailboxes/" + id).header("Authorization", token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"confirmAddress\":\"" + address + "\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.alreadyDeleted").value(true));
    }

    @Test
    void rebuildsSameAddressWithNewCoreAndServerIdentityAndOldIdStaysGone() throws Exception {
        String token = login();
        long first = create(token, "review-c", null).path("data").path("id").asLong();
        String firstServerId = jdbc.queryForObject(
                "SELECT server_mailbox_id FROM native_mailbox WHERE id=?", String.class, first);
        String oldAddress = "review-c@smail.test";
        jdbc.update("UPDATE native_mailbox SET closed_keys=1 WHERE id=?", first);

        deleteMailbox(token, first, oldAddress).andExpect(status().isOk());

        var rebuilt = create(token, "review-c", "Second");
        long second = rebuilt.path("data").path("id").asLong();
        String secondServerId = jdbc.queryForObject(
                "SELECT server_mailbox_id FROM native_mailbox WHERE id=?", String.class, second);
        assertThat(second).isNotEqualTo(first);
        assertThat(secondServerId).isNotEqualTo(firstServerId);
        assertThat(rebuilt.path("data").path("generation").asInt()).isEqualTo(2);

        http.perform(get("/api/v1/native-mailboxes/" + first).header("Authorization", token))
                .andExpect(status().isGone());
        http.perform(get("/api/v1/native-mailboxes/" + second).header("Authorization", token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.address").value(oldAddress));

        // 新邮箱为空；投递新信后可用新邮箱身份同步读取。
        var serverMessage = SERVER.addMessage(secondServerId, "bob@gmail.com", "New mail",
                RAW.replace("<first@example.net>", "<second@example.net>"), Map.of());
        sync(token, second).andExpect(status().isOk()).andExpect(jsonPath("$.data.imported").value(1));
        assertThat(jdbc.queryForObject("SELECT subject FROM mail_message WHERE id=(SELECT mail_id FROM " +
                        "mail_provider_message WHERE account_id=? AND remote_key=?)", String.class,
                second, serverMessage.id())).isEqualTo("Hello native");
    }

    @Test
    void syncReadAttachmentAndSendWithDeliveryStatus() throws Exception {
        String token = login();
        long id = create(token, "review-d", null).path("data").path("id").asLong();
        String serverId = jdbc.queryForObject(
                "SELECT server_mailbox_id FROM native_mailbox WHERE id=?", String.class, id);
        var serverMessage = SERVER.addMessage(serverId, "alice@gmail.com", "Hello native", RAW,
                Map.of("att-1", "file-content".getBytes(StandardCharsets.UTF_8)));

        sync(token, id).andExpect(status().isOk()).andExpect(jsonPath("$.data.imported").value(1));

        http.perform(get("/api/v1/workspace/mail-items").header("Authorization", token)
                        .param("view", "inbox").param("accountId", String.valueOf(id)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.total").value(1))
                .andExpect(jsonPath("$.data.records[0].subject").value("Hello native"))
                .andExpect(jsonPath("$.data.records[0].hasAttachment").value(true));

        long mailId = jdbc.queryForObject("SELECT mail_id FROM mail_provider_message WHERE account_id=? AND remote_key=?",
                Long.class, id, serverMessage.id());
        http.perform(get("/api/v1/mails/" + mailId).header("Authorization", token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.contentText").value("Native body."))
                .andExpect(jsonPath("$.data.attachments.length()").value(1));
        long attachmentId = jdbc.queryForObject("SELECT id FROM mail_attachment WHERE mail_id=?", Long.class, mailId);
        http.perform(get("/api/v1/attachments/" + attachmentId + "/download").header("Authorization", token))
                .andExpect(status().isOk())
                .andExpect(content().string("file-content"));

        long itemId = jdbc.queryForObject("SELECT id FROM mailbox_item WHERE account_id=?", Long.class, id);
        http.perform(post("/api/v1/mailbox/items/" + itemId + "/move").header("Authorization", token)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"folder\":\"ARCHIVE\"}"))
                .andExpect(status().isOk());
        http.perform(get("/api/v1/workspace/mail-items").header("Authorization", token)
                        .param("view", "archive").param("accountId", String.valueOf(id)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.total").value(1));
        http.perform(post("/api/v1/mailbox/items/" + itemId + "/move").header("Authorization", token)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"folder\":\"INBOX\"}"))
                .andExpect(status().isOk());
        http.perform(patch("/api/v1/mailbox/items/" + itemId + "/read").header("Authorization", token)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"read\":true}"))
                .andExpect(status().isOk());
        sync(token, id).andExpect(status().isOk()).andExpect(jsonPath("$.data.imported").value(0));
        assertThat(jdbc.queryForObject("SELECT read_flag FROM mailbox_item WHERE id=?", Boolean.class, itemId)).isTrue();

        var upload = http.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders
                        .multipart("/api/v1/compose/attachments").file(new org.springframework.mock.web.MockMultipartFile(
                                "file", "note.txt", "text/plain", "sent-file".getBytes(StandardCharsets.UTF_8)))
                        .header("Authorization", token))
                .andExpect(status().isOk()).andReturn();
        long pendingId = json.readTree(upload.getResponse().getContentAsString())
                .path("data").path("pendingAttachmentId").asLong();
        var sent = http.perform(post("/api/v1/mails").header("Authorization", token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of(
                                "accountId", id,
                                "to", java.util.List.of("bob@gmail.com"),
                                "cc", java.util.List.of("carol@gmail.com"),
                                "subject", "Reply from native",
                                "contentText", "Thanks",
                                "pendingAttachmentIds", java.util.List.of(pendingId)))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.delivery.submitted[0]").value("bob@gmail.com"))
                .andReturn();
        long sentMailId = json.readTree(sent.getResponse().getContentAsString()).path("data").path("mailId").asLong();
        String submissionId = jdbc.queryForObject(
                "SELECT server_submission_id FROM native_submission WHERE mailbox_id=? AND mail_id=?",
                String.class, id, sentMailId);
        assertThat(submissionId).isNotBlank();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM mail_recipient WHERE mail_id=? AND recipient_type='TO'",
                Long.class, sentMailId)).isEqualTo(1);
        var submitted = SERVER.lastSubmitRequest();
        assertThat(submitted.path("cc").get(0).asText()).isEqualTo("carol@gmail.com");
        assertThat(submitted.path("attachments").get(0).path("filename").asText()).isEqualTo("note.txt");
        assertThat(new String(java.util.Base64.getDecoder().decode(
                        submitted.path("attachments").get(0).path("contentBase64").asText()), StandardCharsets.UTF_8))
                .isEqualTo("sent-file");

        http.perform(get("/api/v1/native-mailboxes/" + id + "/messages/" + sentMailId + "/delivery")
                        .header("Authorization", token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("QUEUED"));
        SERVER.deliver(submissionId);
        http.perform(get("/api/v1/native-mailboxes/" + id + "/messages/" + sentMailId + "/delivery")
                        .header("Authorization", token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("DELIVERED"));
    }

    @Test
    void createTimeoutLeavesPendingRowAndSameRequestResumesWithoutDuplicate() throws Exception {
        String token = login();
        SERVER.failNextCreates(1);
        http.perform(post("/api/v1/native-mailboxes").header("Authorization", token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of("localPart", "review-e"))))
                .andExpect(status().isServiceUnavailable());
        long pending = jdbc.queryForObject(
                "SELECT id FROM native_mailbox WHERE address='review-e@smail.test' AND status='PENDING'", Long.class);
        assertThat(pending).isPositive();

        var resumed = create(token, "review-e", null);
        assertThat(resumed.path("data").path("id").asLong()).isEqualTo(pending);
        assertThat(resumed.path("data").path("status").asText()).isEqualTo("ACTIVE");
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM mail_account WHERE email='review-e@smail.test'",
                Long.class)).isEqualTo(1);
    }

    @Test
    void syncBackfillsAllPagesAndContinuesAfterMaxPages() throws Exception {
        String token = login();
        long id = create(token, "review-pages", null).path("data").path("id").asLong();
        String serverId = jdbc.queryForObject(
                "SELECT server_mailbox_id FROM native_mailbox WHERE id=?", String.class, id);
        for (int index = 1; index <= 5; index++) {
            SERVER.addMessage(serverId, "alice@gmail.com", "Page " + index,
                    RAW.replace("Hello native", "Page " + index), Map.of());
        }
        sync(token, id).andExpect(status().isOk()).andExpect(jsonPath("$.data.imported").value(4));
        sync(token, id).andExpect(status().isOk()).andExpect(jsonPath("$.data.imported").value(1));
        sync(token, id).andExpect(status().isOk()).andExpect(jsonPath("$.data.imported").value(0));
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM mail_provider_message WHERE account_id=?",
                Long.class, id)).isEqualTo(5);
    }

    @Test
    void deletingNativeMailboxDeniesAgentReadAndNewKeysEvenBeforeLocalCleanup() throws Exception {
        String token = login();
        long id = create(token, "review-agent", null).path("data").path("id").asLong();
        String serverId = jdbc.queryForObject(
                "SELECT server_mailbox_id FROM native_mailbox WHERE id=?", String.class, id);
        SERVER.addMessage(serverId, "alice@gmail.com", "Agent read", RAW, Map.of());
        sync(token, id).andExpect(status().isOk());
        var issued = http.perform(post("/api/v1/mailboxes/ACCOUNT/" + id + "/agent-keys")
                        .header("Authorization", token).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"read\",\"readAllowed\":true,\"sendPolicy\":\"FORBIDDEN\"}"))
                .andExpect(status().isOk()).andReturn();
        String rawKey = json.readTree(issued.getResponse().getContentAsString()).path("data").path("key").asText();
        http.perform(get("/api/v1/agent-api/mailboxes/ACCOUNT/" + id + "/messages")
                        .header("X-SMail-Key", rawKey))
                .andExpect(status().isOk());

        // 模拟进程在 markDeleting 之后、hideItems/撤销 Key 之前退出。
        jdbc.update("UPDATE native_mailbox SET status='DELETING' WHERE id=?", id);
        jdbc.update("UPDATE mailbox_item SET deleted_flag=FALSE WHERE account_id=?", id);
        http.perform(get("/api/v1/agent-api/mailboxes/ACCOUNT/" + id + "/messages")
                        .header("X-SMail-Key", rawKey))
                .andExpect(status().isUnauthorized());
        http.perform(post("/api/v1/mailboxes/ACCOUNT/" + id + "/agent-keys")
                        .header("Authorization", token).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"new\",\"readAllowed\":true,\"sendPolicy\":\"FORBIDDEN\"}"))
                .andExpect(status().isNotFound());

        deleteMailbox(token, id, "review-agent@smail.test").andExpect(status().isOk());
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM mailbox_item WHERE account_id=?",
                Long.class, id)).isZero();
    }

    @Test
    void serverCreatedButResponseLostResumesWithoutDuplicate() throws Exception {
        String token = login();
        SERVER.failNextCreatesAfterCreating(1);
        http.perform(post("/api/v1/native-mailboxes").header("Authorization", token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of("localPart", "review-lost"))))
                .andExpect(status().isServiceUnavailable());
        long pending = jdbc.queryForObject(
                "SELECT id FROM native_mailbox WHERE address='review-lost@smail.test' AND status='PENDING'", Long.class);
        var resumed = create(token, "review-lost", null);
        assertThat(resumed.path("data").path("id").asLong()).isEqualTo(pending);
        assertThat(resumed.path("data").path("status").asText()).isEqualTo("ACTIVE");
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM native_mailbox WHERE address='review-lost@smail.test'",
                Long.class)).isEqualTo(1);
    }

    @Test
    void concurrentCreateResumesSameMailboxWithoutDeletingIt() throws Exception {
        String token = login();
        String localPart = "review-concurrent";
        var remoteCreated = new CountDownLatch(1);
        var resumeFirst = new CountDownLatch(1);
        var firstInvocation = new AtomicBoolean(true);
        doAnswer(invocation -> {
            boolean first = firstInvocation.getAndSet(false);
            var result = invocation.callRealMethod();
            if (first) {
                remoteCreated.countDown();
                assertThat(resumeFirst.await(5, TimeUnit.SECONDS)).isTrue();
            }
            return result;
        }).when(client).createMailbox(eq(localPart), eq("Concurrent"));

        var executor = Executors.newSingleThreadExecutor();
        try {
            var first = executor.submit(() -> create(token, localPart, "Concurrent").path("data"));
            try {
                assertThat(remoteCreated.await(5, TimeUnit.SECONDS)).isTrue();
                var resumed = create(token, localPart, "Concurrent").path("data");
                resumeFirst.countDown();
                assertThat(first.get(5, TimeUnit.SECONDS).path("id")).isEqualTo(resumed.path("id"));
                assertThat(client.findMailboxByAddress(localPart + "@smail.test")).isNotNull();
            } finally {
                resumeFirst.countDown();
            }
        } finally {
            executor.shutdownNow();
        }
    }

    @Test
    void freshCreateConflictDoesNotAdoptServerMailboxWithoutLocalOwnerRecord() throws Exception {
        String token = login();
        SERVER.addMailbox("cross-user@smail.test", "Existing");
        http.perform(post("/api/v1/native-mailboxes").header("Authorization", token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of("localPart", "cross-user"))))
                .andExpect(status().isConflict());
        assertThat(jdbc.queryForObject(
                "SELECT COUNT(*) FROM native_mailbox WHERE address='cross-user@smail.test'", Long.class)).isZero();
        assertThat(jdbc.queryForObject(
                "SELECT COUNT(*) FROM mail_account WHERE email='cross-user@smail.test'", Long.class)).isZero();
    }

    @Test
    void sendResponseLossReusesIdempotencyKeyAndDoesNotDuplicateSubmission() throws Exception {
        String token = login();
        long id = create(token, "review-idem", null).path("data").path("id").asLong();
        String serverId = jdbc.queryForObject(
                "SELECT server_mailbox_id FROM native_mailbox WHERE id=?", String.class, id);
        SERVER.failNextSubmitsAfterCreating(1);
        var body = json.writeValueAsString(Map.of("accountId", id, "to", java.util.List.of("bob@gmail.com"),
                "subject", "Idempotent send", "contentText", "same body"));
        http.perform(post("/api/v1/mails").header("Authorization", token).contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isServiceUnavailable());
        http.perform(post("/api/v1/mails").header("Authorization", token).contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isOk());
        assertThat(SERVER.submissionCount(serverId)).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM native_submission WHERE mailbox_id=? AND status<>'FAILED'",
                Long.class, id)).isGreaterThanOrEqualTo(1);
    }

    @Test
    void serverDeletingDuringSendReturnsRetryableNotGenericSuccess() throws Exception {
        String token = login();
        long id = create(token, "review-gone", null).path("data").path("id").asLong();
        String serverId = jdbc.queryForObject(
                "SELECT server_mailbox_id FROM native_mailbox WHERE id=?", String.class, id);
        SERVER.markDeleting(serverId);
        http.perform(post("/api/v1/mails").header("Authorization", token).contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of("accountId", id,
                                "to", java.util.List.of("bob@gmail.com"), "subject", "gone", "contentText", "gone"))))
                .andExpect(status().isServiceUnavailable());
    }

    @Test
    void retryAfterInterruptedDeletingStillHidesItemsAndCleansUp() throws Exception {
        String token = login();
        long id = create(token, "review-interrupted", null).path("data").path("id").asLong();
        String serverId = jdbc.queryForObject(
                "SELECT server_mailbox_id FROM native_mailbox WHERE id=?", String.class, id);
        SERVER.addMessage(serverId, "alice@gmail.com", "Interrupted", RAW, Map.of());
        sync(token, id).andExpect(status().isOk());
        long mailId = jdbc.queryForObject("SELECT mail_id FROM mail_provider_message WHERE account_id=?",
                Long.class, id);
        // 模拟进程在 markDeleting 之后、hideItems 之前退出。
        jdbc.update("UPDATE native_mailbox SET status='DELETING' WHERE id=?", id);
        jdbc.update("UPDATE mailbox_item SET deleted_flag=FALSE WHERE mail_id=?", mailId);
        var deleted = deleteMailbox(token, id, "review-interrupted@smail.test").andExpect(status().isOk()).andReturn();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM mailbox_item WHERE account_id=?", Long.class, id)).isZero();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM mail_message WHERE id=?", Long.class, mailId)).isZero();
        assertThat(SERVER.deleted(serverId)).isTrue();
    }

    // ------------------------------------------------------------------ helpers

    private com.fasterxml.jackson.databind.JsonNode create(String token, String localPart, String displayName)
            throws Exception {
        var result = createRaw(token, localPart, displayName).andExpect(status().isOk()).andReturn();
        return json.readTree(result.getResponse().getContentAsString());
    }

    private org.springframework.test.web.servlet.ResultActions createRaw(String token, String localPart,
                                                                          String displayName) throws Exception {
        var body = new java.util.LinkedHashMap<String, Object>();
        body.put("localPart", localPart);
        if (displayName != null) body.put("displayName", displayName);
        return http.perform(post("/api/v1/native-mailboxes").header("Authorization", token)
                .contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsString(body)));
    }

    private org.springframework.test.web.servlet.ResultActions deleteMailbox(String token, long id, String address)
            throws Exception {
        return http.perform(delete("/api/v1/native-mailboxes/" + id).header("Authorization", token)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"confirmAddress\":\"" + address + "\"}"));
    }

    private org.springframework.test.web.servlet.ResultActions sync(String token, long id) throws Exception {
        return http.perform(post("/api/v1/native-mailboxes/" + id + "/sync").header("Authorization", token));
    }

    private long userId() {
        return jdbc.queryForObject("SELECT id FROM sys_user WHERE email='demo@smartmail.local'", Long.class);
    }

    private String login() throws Exception {
        return loginAs("demo@smartmail.local");
    }

    private String loginAs(String email) throws Exception {
        var response = http.perform(post("/api/v1/auth/login").contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsBytes(Map.of("email", email, "password", "Password123!"))))
                .andExpect(status().isOk()).andReturn().getResponse();
        return "Bearer " + json.readTree(response.getContentAsString()).path("data").path("token").asText();
    }
}
