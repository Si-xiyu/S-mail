package com.smartmail.storage;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.smartmail.agent.entity.AgentSendRequest;
import com.smartmail.agent.mapper.AgentSendRequestMapper;
import com.smartmail.bot.entity.BotSession;
import com.smartmail.bot.mapper.BotSessionMapper;
import com.smartmail.category.entity.MailCategory;
import com.smartmail.category.mapper.MailCategoryMapper;
import com.smartmail.common.storage.StorageDialect;
import com.smartmail.mailbox.mapper.MailboxItemMapper;
import com.smartmail.nativemail.NativeMailboxRepository;
import com.smartmail.nativemail.NativeServerStub;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * SQLite 配置档的真实启动与读写集成检查。
 *
 * <p>覆盖：真实 schema 初始化、登录、站内本地投递、列表/详情、原生邮箱缓存同步、
 * WAL、外键、UTC 默认时间、JSON 文本、AUTOINCREMENT 生成 ID、窗口函数、读写一致性、
 * 以及 MySQL 专有 FOR UPDATE / BINARY 比较在 SQLite 下的适配。上游邮件服务由进程内
 * HTTP 替身提供，不访问真实 Gmail/IMAP/SMTP。</p>
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("sqlite")
class SqliteProfileIntegrationTest {

    private static final Path DATABASE;
    private static final Path ATTACHMENTS;
    private static final NativeServerStub NATIVE_SERVER = new NativeServerStub("sqlite-it-token");

    static {
        try {
            Path root = Files.createTempDirectory("smartmail-sqlite-it");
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
        registry.add("smartmail.auth.token-secret", () -> "sqlite-profile-integration-secret");
        registry.add("smartmail.provider-sync-delay-ms", () -> "3600000");
        registry.add("smartmail.ai.enabled", () -> "false");
        registry.add("smartmail.demo-seed.enabled", () -> "false");
        registry.add("smartmail.native.base-url", NATIVE_SERVER::baseUrl);
        registry.add("smartmail.native.token", NATIVE_SERVER::token);
        registry.add("smartmail.native.domain", () -> "smail.test");
        registry.add("smartmail.native.sync-page-size", () -> "10");
        registry.add("smartmail.native.sync-max-pages", () -> "1");
        registry.add("smartmail.native.read-timeout-ms", () -> "3000");
    }

    @AfterAll
    static void stopNativeServer() {
        NATIVE_SERVER.close();
    }

    @Autowired MockMvc http;
    @Autowired ObjectMapper json;
    @Autowired JdbcTemplate jdbc;
    @Autowired StorageDialect dialect;
    @Autowired MailboxItemMapper mailboxItemMapper;
    @Autowired BotSessionMapper botSessionMapper;
    @Autowired NativeMailboxRepository nativeMailboxRepository;
    @Autowired MailCategoryMapper categoryMapper;
    @Autowired AgentSendRequestMapper sendRequestMapper;

    @Test
    void startsInWalModeWithForeignKeysAndUtcDefaults() {
        assertThat(dialect.isSqlite()).isTrue();
        assertThat(dialect.allowsUpstreamCredentialStorage()).isFalse();
        assertThat(jdbc.queryForObject("PRAGMA journal_mode", String.class)).isEqualTo("wal");
        assertThat(jdbc.queryForObject("PRAGMA foreign_keys", Integer.class)).isEqualTo(1);
        // 独立分支上通知迁移资源可能尚未合入（停在 v1）；集成树中会升到 v2。
        assertThat(jdbc.queryForObject("PRAGMA user_version", Integer.class)).isGreaterThanOrEqualTo(1);

        Integer tables = jdbc.queryForObject(
                "SELECT COUNT(*) FROM sqlite_master WHERE type='table' AND name NOT LIKE 'sqlite_%'", Integer.class);
        assertThat(tables).isGreaterThanOrEqualTo(20);

        String email = "utc-" + UUID.randomUUID() + "@example.test";
        jdbc.update("INSERT INTO sys_user(email, username, password_hash) VALUES(?, ?, ?)", email, "UTC User", "hash");
        String stored = jdbc.queryForObject("SELECT created_at FROM sys_user WHERE email=?", String.class, email);
        assertThat(stored).contains("T");
        LocalDateTime utc = LocalDateTime.parse(stored);
        assertThat(Duration.between(utc, LocalDateTime.now(ZoneOffset.UTC)).abs()).isLessThan(Duration.ofMinutes(5));
    }

    @Test
    void exactFolderMappingIsCaseSensitiveUnderSqlite() {
        long userId = insertUser();
        long mailA = insertMail("Projects");
        long mailB = insertMail("projects");
        jdbc.update("INSERT INTO mailbox_item(user_id, mail_id, folder, read_flag, star_flag, deleted_flag, priority) " +
                        "VALUES(?, ?, 'Projects', FALSE, FALSE, FALSE, 'NORMAL')", userId, mailA);
        jdbc.update("INSERT INTO mailbox_item(user_id, mail_id, folder, read_flag, star_flag, deleted_flag, priority) " +
                        "VALUES(?, ?, 'projects', FALSE, FALSE, FALSE, 'NORMAL')", userId, mailB);

        assertThat(mailboxItemMapper.listByFolderExact(userId, "Projects", 10, 0))
                .singleElement().extracting("folder").isEqualTo("Projects");
        assertThat(mailboxItemMapper.listByFolderExact(userId, "projects", 10, 0))
                .singleElement().extracting("folder").isEqualTo("projects");
        assertThat(mailboxItemMapper.listByFolderExact(userId, "PROJECTS", 10, 0)).isEmpty();
        assertThat(mailboxItemMapper.countByFolderExact(userId, "Projects")).isEqualTo(1);
        assertThat(mailboxItemMapper.countByFolderExact(userId, "PROJECTS")).isZero();
    }

    @Test
    void forUpdateCompatibleStorageQueriesExecuteOnSqlite() {
        long userId = insertUser();

        BotSession session = new BotSession();
        session.setUserId(userId);
        session.setBotId("builtin");
        session.setTitle("sqlite lock");
        session.setKind("chat");
        session.setCreatedAt(LocalDateTime.now());
        session.setUpdatedAt(LocalDateTime.now());
        botSessionMapper.insert(session);
        assertThat(session.getId()).isNotNull();
        assertThat(botSessionMapper.selectByIdForUpdate(session.getId()).getTitle()).isEqualTo("sqlite lock");

        String address = "native-" + UUID.randomUUID() + "@smail.test";
        long accountId = nativeMailboxRepository.insertAccount(userId, address);
        nativeMailboxRepository.insertPending(accountId, userId, address, "native", "Native Test");
        nativeMailboxRepository.lockAccount(accountId);
        assertThat(nativeMailboxRepository.lockRow(accountId)).isEqualTo("PENDING");
    }

    @Test
    void jsonTextGeneratedIdsWindowFunctionsAndReadWriteStayConsistent() {
        long userId = insertUser();

        MailCategory first = category(userId, "First");
        MailCategory second = category(userId, "Second");
        assertThat(first.getId()).isNotNull();
        assertThat(second.getId()).isGreaterThan(first.getId());

        String requestId = "asr_" + UUID.randomUUID().toString().replace("-", "");
        String recipientsJson = "[\"bob@example.test\",\"carol@example.test\"]";
        String resultJson = "{\"status\":\"OK\",\"count\":2,\"unicode\":\"邮件\"}";
        jdbc.update("INSERT INTO agent_send_request(request_id, user_id, mailbox_id, mailbox_kind, mailbox_email, " +
                        "key_id, send_policy, payload_hash, recipients_json, subject, content_text, result_json, " +
                        "status, attempts, version) VALUES(?, ?, 1, 'CONNECTED', 'sender@example.test', 'key-1', " +
                        "'FORBIDDEN', 'payload-hash', ?, 'JSON subject', 'body', ?, 'PENDING', 0, 0)",
                requestId, userId, recipientsJson, resultJson);
        AgentSendRequest stored = sendRequestMapper.findByRequestId(requestId);
        assertThat(stored.getRecipientsJson()).isEqualTo(recipientsJson);
        assertThat(stored.getResultJson()).isEqualTo(resultJson);
        assertThat(jdbc.queryForObject("SELECT typeof(recipients_json) FROM agent_send_request WHERE request_id=?",
                String.class, requestId)).isEqualTo("text");

        List<Long> rowNumbers = jdbc.query(
                "SELECT id, ROW_NUMBER() OVER (ORDER BY id) AS rn FROM mail_category WHERE user_id=? ORDER BY id",
                (rs, rowNum) -> rs.getLong("rn"), userId);
        assertThat(rowNumbers).containsExactly(1L, 2L);

        jdbc.update("UPDATE mail_category SET name=? WHERE id=?", "First renamed", first.getId());
        assertThat(jdbc.queryForObject("SELECT name FROM mail_category WHERE id=?", String.class, first.getId()))
                .isEqualTo("First renamed");
    }

    @Test
    void registersLogsInSendsToLocalTargetAndReadsListAndDetail() throws Exception {
        String alice = "alice-" + UUID.randomUUID() + "@example.test";
        String bob = "bob-" + UUID.randomUUID() + "@example.test";
        long aliceId = register(alice);
        long bobId = register(bob);
        assertThat(bobId).isGreaterThan(aliceId);

        String aliceToken = login(alice);
        String bobToken = login(bob);

        MvcResult sentResult = http.perform(post("/api/v1/mails/send")
                        .header("Authorization", bearer(aliceToken))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsBytes(Map.of(
                                "to", List.of(bob),
                                "cc", List.of(),
                                "bcc", List.of(),
                                "subject", "SQLite local delivery",
                                "contentText", "Body for the local test target."))))
                .andExpect(status().isOk())
                .andReturn();
        JsonNode sent = json.readTree(sentResult.getResponse().getContentAsString(StandardCharsets.UTF_8));
        long mailId = sent.path("data").path("mailId").asLong();
        assertThat(mailId).isPositive();
        assertThat(sent.path("data").path("delivery").path("delivered").toString()).contains(bob);

        JsonNode list = getJson("/api/v1/workspace/mail-items?view=inbox&page=1&pageSize=10", bobToken);
        assertThat(list.path("data").path("total").asLong()).isEqualTo(1);
        JsonNode item = list.path("data").path("records").get(0);
        assertThat(item.path("subject").asText()).isEqualTo("SQLite local delivery");
        long itemId = item.path("itemId").asLong();
        assertThat(item.path("mailId").asLong()).isEqualTo(mailId);

        JsonNode detail = getJson("/api/v1/mails/items/" + itemId, bobToken);
        assertThat(detail.path("data").path("subject").asText()).isEqualTo("SQLite local delivery");
        assertThat(detail.path("data").path("contentText").asText()).isEqualTo("Body for the local test target.");
        assertThat(detail.path("data").path("folder").asText()).isEqualTo("INBOX");

        JsonNode mailDetail = getJson("/api/v1/mails/" + mailId, bobToken);
        assertThat(mailDetail.path("data").path("mailId").asLong()).isEqualTo(mailId);
        assertThat(mailDetail.path("data").path("recipients").toString()).contains(bob);
    }

    @Test
    void nativeCacheSyncWritesCachedMailIntoSqlite() throws Exception {
        String owner = "sync-" + UUID.randomUUID() + "@example.test";
        register(owner);
        String token = login(owner);
        String localPart = "review" + UUID.randomUUID().toString().replace("-", "").substring(0, 10);

        JsonNode created = postJson("/api/v1/native-mailboxes",
                Map.of("localPart", localPart, "displayName", "SQLite Sync"), token);
        long mailboxId = created.path("data").path("id").asLong();
        assertThat(mailboxId).isPositive();

        String serverMailboxId = NATIVE_SERVER.mailboxIdByAddress(localPart + "@smail.test");
        String raw = """
                From: Alice <alice@gmail.test>
                To: %s@smail.test
                Subject: SQLite cached mail
                Message-ID: <cache@example.test>
                MIME-Version: 1.0
                Content-Type: text/plain; charset=UTF-8

                Native body.
                """.formatted(localPart);
        NATIVE_SERVER.addMessage(serverMailboxId, "alice@gmail.test", "SQLite cached mail", raw, Map.of());

        JsonNode synced = postJson("/api/v1/native-mailboxes/" + mailboxId + "/sync", null, token);
        assertThat(synced.path("data").path("imported").asInt()).isEqualTo(1);

        JsonNode list = getJson("/api/v1/workspace/mail-items?view=inbox&accountId=" + mailboxId, token);
        assertThat(list.path("data").path("total").asLong()).isEqualTo(1);
        JsonNode item = list.path("data").path("records").get(0);
        assertThat(item.path("subject").asText()).isEqualTo("SQLite cached mail");
        assertThat(item.path("accountId").asLong()).isEqualTo(mailboxId);

        long itemId = item.path("itemId").asLong();
        JsonNode detail = getJson("/api/v1/workspace/mail-items/" + itemId + "?accountId=" + mailboxId, token);
        assertThat(detail.path("data").path("subject").asText()).isEqualTo("SQLite cached mail");

        Integer cachedRows = jdbc.queryForObject(
                "SELECT COUNT(*) FROM mailbox_item WHERE account_id=?", Integer.class, mailboxId);
        assertThat(cachedRows).isEqualTo(1);
        Integer providerRows = jdbc.queryForObject(
                "SELECT COUNT(*) FROM mail_provider_message WHERE account_id=?", Integer.class, mailboxId);
        assertThat(providerRows).isEqualTo(1);
    }

    @Test
    void mailboxTreeTreatsHistoricalCredentialsAsDisconnectedUnderSqlite() throws Exception {
        String email = "tree-credential-" + UUID.randomUUID() + "@example.test";
        long userId = register(email);
        String token = login(email);
        // SQLite 档不会写入上游凭证；模拟旧库残留一个非空 credential。
        jdbc.update("INSERT INTO mail_account(user_id, provider, email, preset, credential) " +
                "VALUES(?, 'GMAIL', ?, NULL, 'enc:historical')", userId, email);

        JsonNode accounts = getJson("/api/v1/mailbox/tree", token).path("data").path("accounts");
        assertThat(accounts).hasSize(1);
        assertThat(accounts.get(0).path("connected").asBoolean()).isFalse();
        assertThat(accounts.get(0).path("status").asText()).isEqualTo("DISCONNECTED");
    }

    // ------------------------------------------------------------------ helpers

    private long register(String email) throws Exception {
        MvcResult result = http.perform(post("/api/v1/auth/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsBytes(Map.of(
                                "email", email, "username", "SQLite User", "password", "Password123!"))))
                .andExpect(status().isOk())
                .andReturn();
        return json.readTree(result.getResponse().getContentAsString(StandardCharsets.UTF_8))
                .path("data").path("userId").asLong();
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

    private JsonNode getJson(String path, String token) throws Exception {
        MvcResult result = http.perform(get(path).header("Authorization", bearer(token)))
                .andExpect(status().isOk())
                .andReturn();
        return json.readTree(result.getResponse().getContentAsString(StandardCharsets.UTF_8));
    }

    private JsonNode postJson(String path, Object body, String token) throws Exception {
        var request = post(path).header("Authorization", bearer(token));
        if (body != null) {
            request.contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsBytes(body));
        }
        MvcResult result = http.perform(request).andExpect(status().isOk()).andReturn();
        return json.readTree(result.getResponse().getContentAsString(StandardCharsets.UTF_8));
    }

    private static String bearer(String token) {
        return "Bearer " + token;
    }

    private long insertUser() {
        String email = "user-" + UUID.randomUUID() + "@example.test";
        jdbc.update("INSERT INTO sys_user(email, username, password_hash) VALUES(?, 'Test User', 'hash')",
                email);
        return jdbc.queryForObject("SELECT id FROM sys_user WHERE email=?", Long.class, email);
    }

    private long insertMail(String subject) {
        String messageNo = "SQLITE-" + UUID.randomUUID();
        jdbc.update("INSERT INTO mail_message(message_no, sender_id, sender_email, subject) " +
                "VALUES(?, 0, 'sender@example.test', ?)", messageNo, subject);
        return jdbc.queryForObject("SELECT id FROM mail_message WHERE message_no=?", Long.class, messageNo);
    }

    private MailCategory category(long userId, String name) {
        MailCategory category = new MailCategory();
        category.setUserId(userId);
        category.setName(name);
        category.setColor("#64748b");
        category.setSortOrder(0);
        category.setCreatedAt(LocalDateTime.now());
        category.setUpdatedAt(LocalDateTime.now());
        categoryMapper.insert(category);
        return category;
    }
}
