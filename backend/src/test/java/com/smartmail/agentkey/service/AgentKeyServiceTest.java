package com.smartmail.agentkey.service;

import com.smartmail.agentkey.dto.AgentKeyResponse;
import com.smartmail.agentkey.dto.IssueAgentKeyRequest;
import com.smartmail.agentkey.entity.AgentApiKey;
import com.smartmail.agentkey.entity.AgentKeyBotBinding;
import com.smartmail.agentkey.mapper.AgentApiKeyMapper;
import com.smartmail.agentkey.mapper.AgentKeyBotBindingMapper;
import com.smartmail.bot.service.BotCatalog;
import com.smartmail.common.exception.BusinessException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class AgentKeyServiceTest {

    private AgentApiKeyMapper keyMapper;
    private MailboxDirectory mailboxDirectory;
    private AgentKeyBotBindingMapper bindingMapper;
    private AgentKeyService service;

    @BeforeEach
    void setUp() {
        keyMapper = mock(AgentApiKeyMapper.class);
        mailboxDirectory = mock(MailboxDirectory.class);
        bindingMapper = mock(AgentKeyBotBindingMapper.class);
        service = new AgentKeyService(keyMapper, mailboxDirectory,
                org.mockito.Mockito.mock(com.smartmail.nativemail.NativeMailboxRepository.class),
                bindingMapper, new BotCatalog());
        when(mailboxDirectory.findOwned(1L, MailboxRef.account(10L)))
                .thenReturn(Optional.of(new MailboxIdentity(MailboxRef.account(10L), 1L, "box@example.com", "PROJECT")));
        when(mailboxDirectory.find(MailboxRef.account(10L)))
                .thenReturn(Optional.of(new MailboxIdentity(MailboxRef.account(10L), 1L, "box@example.com", "PROJECT")));
        doAnswer(invocation -> {
            invocation.<AgentApiKey>getArgument(0).setId(77L);
            return 1;
        }).when(keyMapper).insert(any(AgentApiKey.class));
    }

    @Test
    void issueReturnsRawKeyOnceAndPersistsOnlyItsHash() {
        var issued = service.issue(1L, MailboxRef.account(10L),
                new IssueAgentKeyRequest("审批 Agent", true, "APPROVAL_REQUIRED"));

        assertThat(issued.key()).startsWith("smk_").hasSizeGreaterThan(30);
        assertThat(issued.agentKey().keyId()).isEqualTo(77L);
        assertThat(issued.agentKey().permissions().read()).isTrue();
        assertThat(issued.agentKey().permissions().sendPolicy()).isEqualTo("APPROVAL_REQUIRED");
        assertThat(issued.agentKey().permissions().requiresApproval()).isTrue();

        ArgumentCaptor<AgentApiKey> captor = ArgumentCaptor.forClass(AgentApiKey.class);
        verify(keyMapper).insert(captor.capture());
        AgentApiKey stored = captor.getValue();
        assertThat(stored.getKeyHash()).hasSize(64).isNotEqualTo(issued.key());
        assertThat(stored.getKeyPrefix()).isEqualTo(issued.key().substring(0, 16));
        assertThat(stored.getReadAllowed()).isTrue();
        assertThat(stored.getSendPolicy()).isEqualTo("APPROVAL_REQUIRED");
    }

    @Test
    void issuePersistsDeclaredBuiltinBotWithoutChangingPermissions() {
        var issued = service.issue(1L, MailboxRef.account(10L),
                new IssueAgentKeyRequest("bot-key", false, "FORBIDDEN", BotCatalog.BUILTIN_BOT_ID));

        assertThat(issued.agentKey().bot()).isNotNull();
        assertThat(issued.agentKey().bot().botId()).isEqualTo(BotCatalog.BUILTIN_BOT_ID);
        assertThat(issued.agentKey().bot().name()).isEqualTo("SMail 助手");
        // 绑定只用于归因，权限仍完全来自 Key 自身。
        assertThat(issued.agentKey().permissions().read()).isFalse();
        assertThat(issued.agentKey().permissions().sendPolicy()).isEqualTo("FORBIDDEN");

        ArgumentCaptor<AgentKeyBotBinding> captor = ArgumentCaptor.forClass(AgentKeyBotBinding.class);
        verify(bindingMapper).insert(captor.capture());
        assertThat(captor.getValue().getKeyId()).isEqualTo(77L);
        assertThat(captor.getValue().getBotId()).isEqualTo(BotCatalog.BUILTIN_BOT_ID);
    }

    @Test
    void issueRejectsUnknownBotBeforePersistingTheKey() {
        assertThatThrownBy(() -> service.issue(1L, MailboxRef.account(10L),
                new IssueAgentKeyRequest("bot-key", true, "FORBIDDEN", "not-a-bot")))
                .isInstanceOf(BusinessException.class)
                .extracting("code").isEqualTo(404);

        verify(keyMapper, never()).insert(any(AgentApiKey.class));
        verify(bindingMapper, never()).insert(any(AgentKeyBotBinding.class));
    }

    @Test
    void issueWithoutBotLeavesTheKeyExternalAndPersistsNoBinding() {
        var issued = service.issue(1L, MailboxRef.account(10L),
                new IssueAgentKeyRequest("external-key", true, "FORBIDDEN"));

        assertThat(issued.agentKey().bot()).isNull();
        verify(bindingMapper, never()).insert(any(AgentKeyBotBinding.class));
    }

    @Test
    void listReturnsTheDeclaredBotOnlyForBoundKeys() {
        AgentApiKey bound = key(1L, "bound", true, "FORBIDDEN", "ACTIVE");
        AgentApiKey external = key(2L, "external", true, "FORBIDDEN", "ACTIVE");
        when(keyMapper.listByMailbox(1L, "ACCOUNT", 10L)).thenReturn(List.of(bound, external));
        when(bindingMapper.listByKeyIds(List.of(1L, 2L)))
                .thenReturn(List.of(binding(1L, BotCatalog.BUILTIN_BOT_ID)));

        List<AgentKeyResponse> keys = service.list(1L, MailboxRef.account(10L));

        assertThat(keys).hasSize(2);
        assertThat(keys.get(0).bot().name()).isEqualTo("SMail 助手");
        assertThat(keys.get(1).bot()).isNull();
    }

    @Test
    void listIgnoresAStaleBindingToAnUnknownBot() {
        AgentApiKey bound = key(1L, "stale", true, "FORBIDDEN", "ACTIVE");
        when(keyMapper.listByMailbox(1L, "ACCOUNT", 10L)).thenReturn(List.of(bound));
        when(bindingMapper.listByKeyIds(List.of(1L)))
                .thenReturn(List.of(binding(1L, "removed-bot")));

        List<AgentKeyResponse> keys = service.list(1L, MailboxRef.account(10L));

        assertThat(keys.get(0).bot()).isNull();
    }

    @Test
    void oneMailboxCanHaveMultipleKeysWithDifferentPermissions() {
        AgentApiKey readOnly = key(1L, "只读", true, "FORBIDDEN", "ACTIVE");
        AgentApiKey sender = key(2L, "直发", true, "ALLOWED", "ACTIVE");
        when(keyMapper.listByMailbox(1L, "ACCOUNT", 10L)).thenReturn(List.of(sender, readOnly));

        List<AgentKeyResponse> keys = service.list(1L, MailboxRef.account(10L));

        assertThat(keys).hasSize(2);
        assertThat(keys.get(0).permissions().canSendDirectly()).isTrue();
        assertThat(keys.get(1).permissions().sendPolicy()).isEqualTo("FORBIDDEN");
        assertThat(keys.get(1).permissions().canSendDirectly()).isFalse();
    }

    @Test
    void revokingOneKeyUsesConditionalUpdateAndLeavesAnotherKeyActive() {
        AgentApiKey first = key(1L, "first", true, "APPROVAL_REQUIRED", "ACTIVE");
        AgentApiKey second = key(2L, "second", true, "ALLOWED", "ACTIVE");
        when(keyMapper.selectById(1L)).thenReturn(first);
        when(keyMapper.revokeOne(eq(1L), eq(1L), eq("ACCOUNT"), eq(10L), any(LocalDateTime.class), eq("leak")))
                .thenReturn(1);
        when(keyMapper.listByMailbox(1L, "ACCOUNT", 10L)).thenReturn(List.of(second));

        service.revoke(1L, MailboxRef.account(10L), 1L, "leak");

        verify(keyMapper).revokeOne(eq(1L), eq(1L), eq("ACCOUNT"), eq(10L), any(LocalDateTime.class), eq("leak"));
        assertThat(second.getStatus()).isEqualTo("ACTIVE");
    }

    @Test
    void verifyReturnsMailboxIdentityAndPermissionCombination() {
        AgentApiKey key = key(1L, "reader", true, "APPROVAL_REQUIRED", "ACTIVE");
        String raw = "smk_test-key-value";
        when(keyMapper.findByHash(anyString())).thenReturn(key);

        var verification = service.verify(raw);

        assertThat(verification.valid()).isTrue();
        assertThat(verification.context().mailbox()).isEqualTo(MailboxRef.account(10L));
        assertThat(verification.context().mailboxAddress()).isEqualTo("box@example.com");
        assertThat(verification.context().canRead()).isTrue();
        assertThat(verification.context().canSendDirectly()).isFalse();
        assertThat(verification.context().requiresApproval()).isTrue();
    }

    @Test
    void verifyRejectsRevokedKeyButKeepsIdentityForAudit() {
        AgentApiKey key = key(1L, "revoked", true, "ALLOWED", "REVOKED");
        key.setRevokedAt(LocalDateTime.now());
        when(keyMapper.findByHash(anyString())).thenReturn(key);

        var verification = service.verify("smk_revoked-key");

        assertThat(verification.valid()).isFalse();
        assertThat(verification.reason()).isEqualTo("KEY_REVOKED");
        assertThat(verification.context().keyId()).isEqualTo(1L);
        assertThat(verification.context().mailbox().id()).isEqualTo(10L);
    }

    @Test
    void prefixOfDoesNotEchoShortMalformedKeys() {
        assertThat(service.prefixOf("smk_abc")).isEqualTo("invalid");
        assertThat(service.prefixOf("not-a-key")).isEqualTo("invalid");
        assertThat(service.prefixOf("smk_" + "x".repeat(43))).hasSize(16).startsWith("smk_");
    }

    @Test
    void invalidVerificationDoesNotExposePermissiveDerivedFlags() {
        AgentApiKey key = key(1L, "owner mismatch", true, "ALLOWED", "ACTIVE");
        when(keyMapper.findByHash(anyString())).thenReturn(key);
        when(mailboxDirectory.find(MailboxRef.account(10L)))
                .thenReturn(Optional.of(new MailboxIdentity(MailboxRef.account(10L), 2L, "box@example.com", "PROJECT")));

        var verification = service.verify("smk_owner-mismatch");

        assertThat(verification.valid()).isFalse();
        assertThat(verification.reason()).isEqualTo("MAILBOX_OWNER_MISMATCH");
        var view = service.describe(verification.context(), false);
        assertThat(view.permissions().read()).isFalse();
        assertThat(view.permissions().canSendDirectly()).isFalse();
        assertThat(view.permissions().requiresApproval()).isFalse();
    }

    @Test
    void verifyRejectsUnknownAndMalformedKeys() {
        when(keyMapper.findByHash(anyString())).thenReturn(null);

        assertThat(service.verify("not-a-key").reason()).isEqualTo("INVALID_KEY_FORMAT");
        assertThat(service.verify("smk_unknown").reason()).isEqualTo("KEY_NOT_FOUND");
    }

    @Test
    void issueRejectsMailboxOwnedByAnotherUser() {
        when(mailboxDirectory.findOwned(eq(2L), any())).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.issue(2L, MailboxRef.account(10L),
                new IssueAgentKeyRequest("other", true, "FORBIDDEN")))
                .isInstanceOf(BusinessException.class)
                .extracting("code").isEqualTo(404);
    }

    @Test
    void revokeRejectsMailboxNoLongerOwnedByCaller() {
        when(mailboxDirectory.findOwned(2L, MailboxRef.account(10L))).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.revoke(2L, MailboxRef.account(10L), 1L, "x"))
                .isInstanceOf(BusinessException.class)
                .extracting("code").isEqualTo(404);
    }

    @Test
    void revokeRejectsKeyFromAnotherMailbox() {
        AgentApiKey otherMailbox = key(1L, "other", true, "FORBIDDEN", "ACTIVE");
        otherMailbox.setMailboxId(11L);
        when(keyMapper.selectById(1L)).thenReturn(otherMailbox);

        assertThatThrownBy(() -> service.revoke(1L, MailboxRef.account(10L), 1L, "x"))
                .isInstanceOf(BusinessException.class)
                .extracting("code").isEqualTo(404);
    }

    @Test
    void ownerRevokeAllRequiresMailboxOwnershipAndRevokesEveryActiveKey() {
        when(keyMapper.revokeAll(eq("ACCOUNT"), eq(10L), any(LocalDateTime.class), anyString())).thenReturn(2);

        int revoked = service.revokeAllForOwner(1L, MailboxRef.account(10L), "rotate all");

        assertThat(revoked).isEqualTo(2);
        verify(mailboxDirectory).findOwned(1L, MailboxRef.account(10L));
    }

    @Test
    void ownerRevokeAllRejectsMailboxOwnedByAnotherUser() {
        when(mailboxDirectory.findOwned(2L, MailboxRef.account(10L))).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.revokeAllForOwner(2L, MailboxRef.account(10L), "x"))
                .isInstanceOf(BusinessException.class)
                .extracting("code").isEqualTo(404);
    }

    @Test
    void internalRevokeAllRevokesEveryActiveKeyOfTheMailbox() {
        when(keyMapper.revokeAll(eq("ACCOUNT"), eq(10L), any(LocalDateTime.class), anyString())).thenReturn(3);

        int revoked = service.revokeAllForMailbox(MailboxRef.account(10L), "native mailbox deleted");

        assertThat(revoked).isEqualTo(3);
        verify(keyMapper).revokeAll(eq("ACCOUNT"), eq(10L), any(LocalDateTime.class), eq("native mailbox deleted"));
    }

    private AgentKeyBotBinding binding(Long keyId, String botId) {
        AgentKeyBotBinding binding = new AgentKeyBotBinding();
        binding.setKeyId(keyId);
        binding.setBotId(botId);
        binding.setBoundAt(LocalDateTime.now());
        return binding;
    }

    private AgentApiKey key(Long id, String name, boolean read, String sendPolicy, String status) {
        AgentApiKey key = new AgentApiKey();
        key.setId(id);
        key.setUserId(1L);
        key.setMailboxType("ACCOUNT");
        key.setMailboxId(10L);
        key.setName(name);
        key.setKeyPrefix("smk_" + id + "abcd");
        key.setKeyHash("hash-" + id);
        key.setReadAllowed(read);
        key.setSendPolicy(sendPolicy);
        key.setStatus(status);
        key.setCreatedAt(LocalDateTime.now());
        return key;
    }
}
