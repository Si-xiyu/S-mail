package com.smartmail.provider;

import com.smartmail.common.exception.BusinessException;
import com.smartmail.mail.dto.MailDetailResponse;
import com.smartmail.mail.dto.ThreadMessageResponse;
import com.smartmail.provider.model.AccountRef;
import com.smartmail.provider.model.ListMessagesQuery;
import com.smartmail.provider.model.MailDraft;
import com.smartmail.provider.model.MessagePage;
import com.smartmail.provider.model.MessageRef;
import com.smartmail.provider.model.MessageUpdate;
import com.smartmail.provider.model.OperationResult;
import com.smartmail.provider.model.SearchQuery;
import com.smartmail.provider.model.SearchResult;
import com.smartmail.provider.model.SendResult;
import com.smartmail.provider.model.SyncCursor;
import com.smartmail.provider.model.SyncResult;
import com.smartmail.provider.model.ThreadRef;
import org.springframework.stereotype.Component;

import java.util.List;

/**
 * Capability declaration and Phase 3 seam for QQ Mail & generic IMAP/SMTP integration.
 */
@Component
public class ImapSmtpProviderStub implements MailProvider {

    private static final ProviderCapabilities CAPABILITIES = new ProviderCapabilities(
            false,
            "Phase 3 接入中",
            "QQ 邮箱 / IMAP·SMTP",
            "使用邮箱地址与授权码通过加密 IMAP/SMTP 连接 QQ 邮箱及通用外部邮箱",
            false,
            true,
            false,
            true,
            false,
            false,
            true,
            true
    );

    @Override
    public MailProviderType getProviderType() {
        return MailProviderType.IMAP_SMTP;
    }

    @Override
    public ProviderCapabilities getCapabilities() {
        return CAPABILITIES;
    }

    @Override
    public MessagePage listMessages(AccountRef account, ListMessagesQuery query) {
        throw notImplemented();
    }

    @Override
    public MailDetailResponse getMessage(MessageRef ref) {
        throw notImplemented();
    }

    @Override
    public List<ThreadMessageResponse> getThread(ThreadRef ref) {
        throw notImplemented();
    }

    @Override
    public SearchResult searchMessages(AccountRef account, SearchQuery query) {
        throw notImplemented();
    }

    @Override
    public SyncResult sync(AccountRef account, SyncCursor cursor) {
        throw notImplemented();
    }

    @Override
    public SendResult sendMessage(AccountRef account, MailDraft draft) {
        throw notImplemented();
    }

    @Override
    public OperationResult updateMessage(MessageRef ref, MessageUpdate update) {
        throw notImplemented();
    }

    private BusinessException notImplemented() {
        return new BusinessException(501, "QQ 邮箱 / 通用 IMAP·SMTP Provider 将在 Phase 3 接入");
    }
}
