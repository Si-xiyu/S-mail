package com.smartmail.provider;

import com.smartmail.account.entity.MailAccount;
import com.smartmail.account.mapper.MailAccountMapper;
import com.smartmail.account.mapper.MailAccountFolderMapper;
import com.smartmail.account.service.CredentialCryptoService;
import com.smartmail.ai.mapper.MailAiResultMapper;
import com.smartmail.analysis.service.AnalysisService;
import com.smartmail.attachment.service.AttachmentService;
import com.smartmail.category.service.CategoryService;
import com.smartmail.common.exception.BusinessException;
import com.smartmail.common.security.ApiKeyCryptoService;
import com.smartmail.mail.entity.MailMessage;
import com.smartmail.mail.entity.MailRecipient;
import com.smartmail.mail.mapper.MailMessageMapper;
import com.smartmail.mail.mapper.MailRecipientMapper;
import com.smartmail.mailbox.entity.MailboxItem;
import com.smartmail.mailbox.mapper.MailboxItemMapper;
import com.smartmail.provider.imap.ImapSmtpClient;
import com.smartmail.provider.imap.ImapSmtpProvider;
import com.smartmail.provider.model.AccountRef;
import com.smartmail.provider.model.MailDraft;
import com.smartmail.provider.model.SendResult;
import com.smartmail.provider.model.SyncCursor;
import com.smartmail.user.entity.UserSetting;
import com.smartmail.user.service.UserSettingService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class MailProviderRegistryAndSmartMailProviderTest {

    private MailAccountMapper accountMapper;
    private MailMessageMapper mailMapper;
    private MailRecipientMapper recipientMapper;
    private MailboxItemMapper mailboxMapper;
    private AttachmentService attachmentService;
    private AnalysisService analysisService;
    private UserSettingService userSettingService;
    private SmartMailProvider smartMailProvider;
    private MailProviderRegistry registry;

    @BeforeEach
    void setUp() {
        accountMapper = mock(MailAccountMapper.class);
        mailMapper = mock(MailMessageMapper.class);
        recipientMapper = mock(MailRecipientMapper.class);
        mailboxMapper = mock(MailboxItemMapper.class);
        attachmentService = mock(AttachmentService.class);
        analysisService = mock(AnalysisService.class);
        userSettingService = mock(UserSettingService.class);

        smartMailProvider = new SmartMailProvider(
                accountMapper,
                mailMapper,
                recipientMapper,
                mailboxMapper,
                mock(MailAiResultMapper.class),
                attachmentService,
                analysisService,
                userSettingService,
                mock(CategoryService.class),
                true
        );
        registry = new MailProviderRegistry(List.of(
                smartMailProvider,
                new GmailProviderStub(),
                new ImapSmtpProvider(
                        accountMapper,
                        mock(MailAccountFolderMapper.class),
                        new CredentialCryptoService(new ApiKeyCryptoService("unit-test")),
                        mock(ImapSmtpClient.class),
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
                )
        ));
    }

    @Test
    void registryDeclaresStubAndActiveProviderCapabilities() {
        MailProvider gmail = registry.getRequired(MailProviderType.GMAIL);
        MailProvider imap = registry.getRequired(MailProviderType.IMAP_SMTP);

        assertThat(gmail.getCapabilities().available()).isFalse();
        assertThat(gmail.getCapabilities().supportsOAuth()).isTrue();
        assertThat(imap.getCapabilities().available()).isTrue();
        assertThat(imap.getCapabilities().supportsImapSmtp()).isTrue();

        AccountRef ref = new AccountRef(1L, 1L, MailProviderType.GMAIL, "g1", "a@gmail.com", "A");
        assertThatThrownBy(() -> gmail.sync(ref, new SyncCursor(null)))
                .isInstanceOf(BusinessException.class)
                .extracting("code").isEqualTo(501);
    }

    @Test
    void smartMailProviderRoutesViaMailAccountAndTriggersScopedAnalysis() {
        doAnswer(inv -> {
            MailMessage m = inv.getArgument(0);
            m.setId(77L);
            return 1;
        }).when(mailMapper).insert(any(MailMessage.class));
        doAnswer(inv -> {
            MailboxItem item = inv.getArgument(0);
            item.setId(item.getFolder().equals("SENT") ? 701L : 702L);
            return 1;
        }).when(mailboxMapper).insert(any(MailboxItem.class));

        MailAccount rcptAccount = new MailAccount();
        rcptAccount.setId(22L);
        rcptAccount.setUserId(2L);
        rcptAccount.setProviderType("SMARTMAIL");
        rcptAccount.setEmailAddress("alice@smartmail.local");
        rcptAccount.setStatus("ACTIVE");
        when(accountMapper.findActiveSmartMailByEmail("alice@smartmail.local")).thenReturn(rcptAccount);
        when(accountMapper.findActiveSmartMailByEmail("missing@smartmail.local")).thenReturn(null);

        UserSetting setting = new UserSetting();
        setting.setAiEnabled(true);
        when(userSettingService.ensure(2L)).thenReturn(setting);

        AccountRef senderRef = new AccountRef(10L, 1L, MailProviderType.SMARTMAIL, "sm_10", "demo-work@smartmail.local", "Work");
        SendResult result = smartMailProvider.sendMessage(senderRef, new MailDraft(
                List.of("alice@smartmail.local"),
                List.of("missing@smartmail.local"),
                List.of(),
                "Phase 1 Delivery Test",
                "Hello multi-account!",
                null,
                List.of(),
                null
        ));

        assertThat(result.deliveryStatus()).isEqualTo("PARTIAL");
        assertThat(result.deliveredRecipients()).containsExactly("alice@smartmail.local");
        assertThat(result.failedRecipients()).containsExactly("missing@smartmail.local");

        ArgumentCaptor<MailRecipient> rcptCaptor = ArgumentCaptor.forClass(MailRecipient.class);
        verify(recipientMapper, org.mockito.Mockito.times(2)).insert(rcptCaptor.capture());
        assertThat(rcptCaptor.getAllValues()).extracting(MailRecipient::getDeliveryStatus)
                .containsExactly("DELIVERED", "FAILED");

        verify(analysisService).createTask(702L, 77L, 2L, 22L);
    }

    @Test
    void smartMailProviderRejectsForgedParentMailBeforePersisting() {
        AccountRef senderRef = new AccountRef(10L, 1L, MailProviderType.SMARTMAIL, "sm_10", "demo@smartmail.local", "Demo");
        when(mailboxMapper.findVisibleByUserAndMail(1L, 999L)).thenReturn(null);

        assertThatThrownBy(() -> smartMailProvider.sendMessage(senderRef, new MailDraft(
                List.of("alice@smartmail.local"), List.of(), List.of(), "Subj", "Body", null, List.of(), 999L)))
                .isInstanceOf(BusinessException.class)
                .extracting("code").isEqualTo(404);
        verify(mailMapper, never()).insert(any(MailMessage.class));
    }
}
