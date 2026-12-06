package com.smartmail.account.service;

import com.smartmail.account.dto.DisconnectAccountResponse;
import com.smartmail.account.dto.MailAccountResponse;
import com.smartmail.account.dto.ProvisionSmartMailAccountRequest;
import com.smartmail.account.entity.MailAccount;
import com.smartmail.account.mapper.MailAccountMapper;
import com.smartmail.ai.mapper.MailAiResultMapper;
import com.smartmail.analysis.mapper.AiAnalysisTaskMapper;
import com.smartmail.category.mapper.MailCategoryAssignmentMapper;
import com.smartmail.common.exception.BusinessException;
import com.smartmail.common.security.ApiKeyCryptoService;
import com.smartmail.common.security.CurrentUser;
import com.smartmail.common.security.UserContext;
import com.smartmail.mail.mapper.MailMessageMapper;
import com.smartmail.mail.mapper.MailRecipientMapper;
import com.smartmail.mailbox.entity.MailboxItem;
import com.smartmail.mailbox.mapper.MailboxItemMapper;
import com.smartmail.provider.MailProviderRegistry;
import com.smartmail.provider.MailProviderType;
import com.smartmail.provider.ProviderCapabilities;
import com.smartmail.provider.MailProvider;
import com.smartmail.user.entity.SysUser;
import com.smartmail.user.mapper.SysUserMapper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.LocalDateTime;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class MailAccountServiceTest {

    private MailAccountMapper accountMapper;
    private SysUserMapper userMapper;
    private MailboxItemMapper mailboxMapper;
    private MailMessageMapper mailMapper;
    private MailRecipientMapper recipientMapper;
    private MailAiResultMapper aiResultMapper;
    private AiAnalysisTaskMapper taskMapper;
    private MailCategoryAssignmentMapper assignmentMapper;
    private MailProviderRegistry registry;
    private MailAccountService service;

    @BeforeEach
    void setUp() {
        accountMapper = mock(MailAccountMapper.class);
        userMapper = mock(SysUserMapper.class);
        mailboxMapper = mock(MailboxItemMapper.class);
        mailMapper = mock(MailMessageMapper.class);
        recipientMapper = mock(MailRecipientMapper.class);
        aiResultMapper = mock(MailAiResultMapper.class);
        taskMapper = mock(AiAnalysisTaskMapper.class);
        assignmentMapper = mock(MailCategoryAssignmentMapper.class);

        MailProvider smartProvider = mock(MailProvider.class);
        when(smartProvider.getProviderType()).thenReturn(MailProviderType.SMARTMAIL);
        when(smartProvider.getCapabilities()).thenReturn(new ProviderCapabilities(
                true, "Phase 1", "SmartMail", "Desc", false, false, true, false, true, false, true, true));
        registry = new MailProviderRegistry(List.of(smartProvider));

        service = new MailAccountService(
                accountMapper,
                userMapper,
                mailboxMapper,
                mailMapper,
                recipientMapper,
                aiResultMapper,
                taskMapper,
                assignmentMapper,
                new CredentialCryptoService(new ApiKeyCryptoService("unit-test-secret")),
                registry,
                "example.org",
                true,
                "INVITE-2026",
                2
        );
        UserContext.set(new CurrentUser(1L, "login@gmail.com", "Tester"));
    }

    @AfterEach
    void tearDown() {
        UserContext.clear();
    }

    @Test
    void provisionRejectsWrongInviteCodeDuplicateAndExceedingLimit() {
        SysUser user = user(1L, null);
        when(userMapper.selectById(1L)).thenReturn(user);

        assertThatThrownBy(() -> service.provisionSmartMailAccount(
                new ProvisionSmartMailAccountRequest("alice", "Alice", "WRONG")))
                .isInstanceOf(BusinessException.class)
                .extracting("code").isEqualTo(403);

        when(accountMapper.countActiveByUser(1L)).thenReturn(2L);
        assertThatThrownBy(() -> service.provisionSmartMailAccount(
                new ProvisionSmartMailAccountRequest("alice", "Alice", "INVITE-2026")))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("最多绑定 2 个");

        when(accountMapper.countActiveByUser(1L)).thenReturn(0L);
        when(accountMapper.countSmartMailByEmail("alice@example.org")).thenReturn(1L);
        assertThatThrownBy(() -> service.provisionSmartMailAccount(
                new ProvisionSmartMailAccountRequest("alice", "Alice", "INVITE-2026")))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("已被占用");
    }

    @Test
    void provisionSetsFirstAccountAsDefaultAndDisconnectSwitchesOrPurges() {
        SysUser user = user(1L, null);
        when(userMapper.selectById(1L)).thenReturn(user);
        when(accountMapper.countActiveByUser(1L)).thenReturn(0L);
        when(accountMapper.countSmartMailByEmail("bob@example.org")).thenReturn(0L);
        doAnswer(inv -> {
            MailAccount acc = inv.getArgument(0);
            acc.setId(11L);
            return 1;
        }).when(accountMapper).insert(any(MailAccount.class));

        MailAccountResponse created = service.provisionSmartMailAccount(
                new ProvisionSmartMailAccountRequest("bob", "Bob Work", "INVITE-2026"));
        assertThat(created.emailAddress()).isEqualTo("bob@example.org");
        verify(userMapper).updateDefaultAccountId(eq(1L), eq(11L), any(LocalDateTime.class));

        // Now disconnect soft first (switches default to account 12)
        user.setDefaultAccountId(11L);
        MailAccount acc11 = account(11L, 1L, "bob@example.org", "ACTIVE");
        MailAccount acc12 = account(12L, 1L, "bob2@example.org", "ACTIVE");
        when(accountMapper.findByIdAndUser(11L, 1L)).thenReturn(acc11);
        when(accountMapper.listActiveByUser(1L)).thenReturn(List.of(acc11, acc12));

        DisconnectAccountResponse soft = service.disconnectAccount(11L, false);
        assertThat(soft.status()).isEqualTo("DISCONNECTED");
        assertThat(soft.newDefaultAccountId()).isEqualTo(12L);
        verify(mailboxMapper, never()).deleteByUserAndAccount(1L, 11L);

        // Now purgeData=true clears cached mailbox items, AI results, tasks and deletes account row
        MailboxItem item = new MailboxItem();
        item.setId(501L);
        item.setMailId(901L);
        when(mailboxMapper.listAllByUserAndAccount(1L, 11L)).thenReturn(List.of(item));
        when(mailboxMapper.deleteByUserAndAccount(1L, 11L)).thenReturn(1);
        when(mailboxMapper.countByMailId(901L)).thenReturn(0L);

        DisconnectAccountResponse purged = service.disconnectAccount(11L, true);
        assertThat(purged.status()).isEqualTo("PURGED");
        assertThat(purged.purgedItemsCount()).isEqualTo(1L);
        verify(aiResultMapper).deleteByUserAndAccount(1L, 11L);
        verify(taskMapper).deleteByUserAndAccount(1L, 11L);
        verify(mailMapper).deleteById(901L);
        verify(accountMapper).deleteById(11L);
    }

    @Test
    void disconnectRejectsCrossUserAccess() {
        when(accountMapper.findByIdAndUser(99L, 1L)).thenReturn(null);
        assertThatThrownBy(() -> service.disconnectAccount(99L, false))
                .isInstanceOf(BusinessException.class)
                .extracting("code").isEqualTo(404);
    }

    private SysUser user(Long id, Long defaultAccountId) {
        SysUser user = new SysUser();
        user.setId(id);
        user.setEmail("login@gmail.com");
        user.setUsername("Tester");
        user.setDefaultAccountId(defaultAccountId);
        user.setStatus("ACTIVE");
        return user;
    }

    private MailAccount account(Long id, Long userId, String email, String status) {
        MailAccount acc = new MailAccount();
        acc.setId(id);
        acc.setUserId(userId);
        acc.setProviderType("SMARTMAIL");
        acc.setEmailAddress(email);
        acc.setStatus(status);
        return acc;
    }
}
