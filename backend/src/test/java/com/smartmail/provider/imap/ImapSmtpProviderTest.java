package com.smartmail.provider.imap;

import com.smartmail.account.entity.MailAccount;
import com.smartmail.account.entity.MailAccountFolder;
import com.smartmail.account.mapper.MailAccountFolderMapper;
import com.smartmail.account.mapper.MailAccountMapper;
import com.smartmail.account.service.CredentialCryptoService;
import com.smartmail.ai.mapper.MailAiResultMapper;
import com.smartmail.analysis.service.AnalysisService;
import com.smartmail.attachment.service.AttachmentService;
import com.smartmail.category.service.CategoryService;
import com.smartmail.common.exception.BusinessException;
import com.smartmail.common.security.ApiKeyCryptoService;
import com.smartmail.common.util.JsonUtil;
import com.smartmail.mail.entity.MailMessage;
import com.smartmail.mail.mapper.MailMessageMapper;
import com.smartmail.mail.mapper.MailRecipientMapper;
import com.smartmail.mailbox.entity.MailboxItem;
import com.smartmail.mailbox.mapper.MailboxItemMapper;
import com.smartmail.provider.MailProviderType;
import com.smartmail.provider.model.AccountRef;
import com.smartmail.provider.model.MailDraft;
import com.smartmail.provider.model.SendResult;
import com.smartmail.provider.model.SyncCursor;
import com.smartmail.provider.model.SyncResult;
import com.smartmail.user.entity.UserSetting;
import com.smartmail.user.service.UserSettingService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.time.LocalDateTime;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class ImapSmtpProviderTest {

    private MailAccountMapper accountMapper;
    private MailAccountFolderMapper folderMapper;
    private CredentialCryptoService cryptoService;
    private ImapSmtpClient client;
    private MailMessageMapper mailMapper;
    private MailRecipientMapper recipientMapper;
    private MailboxItemMapper mailboxMapper;
    private AttachmentService attachmentService;
    private AnalysisService analysisService;
    private UserSettingService userSettingService;
    private ImapSmtpProvider provider;
    private MailAccount qqAccount;
    private AccountRef qqRef;

    @BeforeEach
    void setUp() {
        accountMapper = mock(MailAccountMapper.class);
        folderMapper = mock(MailAccountFolderMapper.class);
        cryptoService = new CredentialCryptoService(new ApiKeyCryptoService("unit-test-secret"));
        client = mock(ImapSmtpClient.class);
        mailMapper = mock(MailMessageMapper.class);
        recipientMapper = mock(MailRecipientMapper.class);
        mailboxMapper = mock(MailboxItemMapper.class);
        attachmentService = mock(AttachmentService.class);
        analysisService = mock(AnalysisService.class);
        userSettingService = mock(UserSettingService.class);

        provider = new ImapSmtpProvider(
                accountMapper,
                folderMapper,
                cryptoService,
                client,
                mailMapper,
                recipientMapper,
                mailboxMapper,
                mock(MailAiResultMapper.class),
                attachmentService,
                analysisService,
                userSettingService,
                mock(CategoryService.class),
                true,
                30,
                false
        );

        ImapSmtpCredentials creds = ImapSmtpPreset.resolve(
                "tester@qq.com", "dummy-auth-code", "QQ",
                null, null, null, null, null, null);
        qqAccount = new MailAccount();
        qqAccount.setId(55L);
        qqAccount.setUserId(1L);
        qqAccount.setProviderType("IMAP_SMTP");
        qqAccount.setProviderAccountId("imap_55");
        qqAccount.setEmailAddress("tester@qq.com");
        qqAccount.setDisplayName("Tester QQ");
        qqAccount.setStatus("ACTIVE");
        qqAccount.setCredentialsEncrypted(cryptoService.encrypt(JsonUtil.toJson(creds)));

        qqRef = new AccountRef(55L, 1L, MailProviderType.IMAP_SMTP, "imap_55", "tester@qq.com", "Tester QQ");
        when(accountMapper.selectById(55L)).thenReturn(qqAccount);
    }

    @Test
    void qqPresetDefaultsAndMaskedToString() {
        ImapSmtpCredentials creds = ImapSmtpPreset.resolve(
                "user@qq.com", "secret-code-1234", null, null, null, null, null, null, null);
        assertThat(creds.imapHost()).isEqualTo("imap.qq.com");
        assertThat(creds.imapPort()).isEqualTo(993);
        assertThat(creds.smtpHost()).isEqualTo("smtp.qq.com");
        assertThat(creds.smtpPort()).isEqualTo(465);
        assertThat(creds.autoSavedSentByServer()).isTrue();
        assertThat(creds.toString()).doesNotContain("secret-code-1234");
    }

    @Test
    void syncReconcilesServerSavedSentWithoutDuplicationAndTriggersAiOnIncrementalInbox() {
        when(client.discoverFolders(any())).thenReturn(List.of(
                new ImapSmtpClient.RemoteFolderInfo("INBOX", "INBOX", 10, 1),
                new ImapSmtpClient.RemoteFolderInfo("Sent Messages", "SENT", 5, 0)
        ));

        MailAccountFolder existingInboxState = new MailAccountFolder();
        existingInboxState.setId(1L);
        existingInboxState.setAccountId(55L);
        existingInboxState.setUserId(1L);
        existingInboxState.setRemoteFolderName("INBOX");
        existingInboxState.setLocalFolder("INBOX");
        existingInboxState.setUidValidity(100L);
        existingInboxState.setLastUid(10L);
        when(folderMapper.findByAccountAndRemoteName(55L, "INBOX")).thenReturn(existingInboxState);
        when(folderMapper.findByAccountAndRemoteName(55L, "Sent Messages")).thenReturn(null);

        MimeContentParser.ParsedMimeMessage newInboxMsg = new MimeContentParser.ParsedMimeMessage(
                11L, "<in-11@remote.com>", null, List.of(),
                "partner@example.com", List.of("tester@qq.com"), List.of(),
                "QQ 增量同步测试", "这是一封新到达的 QQ 邮件", null,
                LocalDateTime.now(), LocalDateTime.now(), false, false, List.of()
        );
        when(client.fetchFolderIncremental(any(), eq("INBOX"), eq("INBOX"), eq(100L), eq(10L), anyInt()))
                .thenReturn(new ImapSmtpClient.FolderFetchResult(
                        "INBOX", "INBOX", 100L, 11L, 11, 2, false, List.of(newInboxMsg)));

        MimeContentParser.ParsedMimeMessage autoSavedSentMsg = new MimeContentParser.ParsedMimeMessage(
                5L, "<sm-local-1@qq.com>", null, List.of(),
                "tester@qq.com", List.of("partner@example.com"), List.of(),
                "Re: 测试发信", "正文", null,
                LocalDateTime.now(), LocalDateTime.now(), true, false, List.of()
        );
        when(client.fetchFolderIncremental(any(), eq("Sent Messages"), eq("SENT"), eq(null), eq(0L), anyInt()))
                .thenReturn(new ImapSmtpClient.FolderFetchResult(
                        "Sent Messages", "SENT", 200L, 5L, 5, 0, false, List.of(autoSavedSentMsg)));

        MailMessage existingLocalSentMsg = new MailMessage();
        existingLocalSentMsg.setId(901L);
        MailboxItem existingLocalSentItem = new MailboxItem();
        existingLocalSentItem.setId(801L);
        existingLocalSentItem.setFolder("SENT");
        existingLocalSentItem.setProviderMessageId("smtp-sent:<sm-local-1@qq.com>");
        when(mailMapper.findByAccountAndRfcMessageId(55L, "<sm-local-1@qq.com>")).thenReturn(existingLocalSentMsg);
        when(mailboxMapper.findByAccountAndMailId(55L, 901L)).thenReturn(existingLocalSentItem);

        doAnswer(inv -> {
            MailMessage m = inv.getArgument(0);
            m.setId(902L);
            return 1;
        }).when(mailMapper).insert(any(MailMessage.class));
        doAnswer(inv -> {
            MailboxItem it = inv.getArgument(0);
            it.setId(802L);
            return 1;
        }).when(mailboxMapper).insert(any(MailboxItem.class));

        UserSetting setting = new UserSetting();
        setting.setAiEnabled(true);
        when(userSettingService.ensure(1L)).thenReturn(setting);

        SyncResult res = provider.sync(qqRef, new SyncCursor(null));

        assertThat(res.status()).isEqualTo("SYNCED");
        assertThat(res.fetchedCount()).isEqualTo(1);
        verify(analysisService).createTask(802L, 902L, 1L, 55L);
        verify(mailboxMapper).updateById(existingLocalSentItem);
        assertThat(existingLocalSentItem.getProviderMessageId()).isEqualTo("Sent Messages:200:5");
    }

    @Test
    void syncMarksAuthExpiredWhenImapAuthenticationFails() {
        when(client.discoverFolders(any())).thenThrow(new ImapAuthFailedException("授权码已失效", new RuntimeException()));

        assertThatThrownBy(() -> provider.sync(qqRef, new SyncCursor(null)))
                .isInstanceOf(BusinessException.class)
                .extracting("code").isEqualTo(401);
        assertThat(qqAccount.getStatus()).isEqualTo("AUTH_EXPIRED");
        verify(accountMapper).updateById(qqAccount);
    }

    @Test
    void sendMessagePersistsSubmittedMailAndSmtpRfcMessageId() {
        doAnswer(inv -> {
            MailMessage m = inv.getArgument(0);
            m.setId(601L);
            return 1;
        }).when(mailMapper).insert(any(MailMessage.class));
        when(client.sendMessage(any(), any())).thenReturn("<sm-out-601@qq.com>");

        SendResult result = provider.sendMessage(qqRef, new MailDraft(
                List.of("friend@example.com"), List.of(), List.of(),
                "QQ SMTP 发信测试", "测试内容", null, List.of(), null
        ));

        assertThat(result.deliveryStatus()).isEqualTo("SUBMITTED");
        assertThat(result.deliveredRecipients()).containsExactly("friend@example.com");
        ArgumentCaptor<MailboxItem> itemCap = ArgumentCaptor.forClass(MailboxItem.class);
        verify(mailboxMapper).insert(itemCap.capture());
        assertThat(itemCap.getValue().getFolder()).isEqualTo("SENT");
        assertThat(itemCap.getValue().getProviderMessageId()).isEqualTo("smtp-sent:<sm-out-601@qq.com>");
        verify(recipientMapper).insert(any(com.smartmail.mail.entity.MailRecipient.class));
        verify(mailMapper, never()).deleteById(anyLong());
    }
}
