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
 * Capability declaration and Phase 2 seam for Gmail OAuth 2.0 + Gmail API integration.
 */
@Component
public class GmailProviderStub implements MailProvider {

    private static final ProviderCapabilities CAPABILITIES = new ProviderCapabilities(
            false,
            "Phase 2 接入中",
            "Gmail",
            "通过 Google OAuth 2.0 与 Gmail API 接入个人或企业 Gmail 邮箱",
            true,
            false,
            false,
            true,
            true,
            true,
            false,
            true
    );

    @Override
    public MailProviderType getProviderType() {
        return MailProviderType.GMAIL;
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
        return new BusinessException(501, "Gmail Provider 将在 Phase 2 通过 OAuth 2.0 与 Gmail API 接入");
    }
}
