package com.smartmail.provider;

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

import java.util.List;

/**
 * Unified mail provider boundary across SmartMail, Gmail, and IMAP/SMTP backends.
 */
public interface MailProvider {

    MailProviderType getProviderType();

    ProviderCapabilities getCapabilities();

    MessagePage listMessages(AccountRef account, ListMessagesQuery query);

    MailDetailResponse getMessage(MessageRef ref);

    List<ThreadMessageResponse> getThread(ThreadRef ref);

    SearchResult searchMessages(AccountRef account, SearchQuery query);

    SyncResult sync(AccountRef account, SyncCursor cursor);

    SendResult sendMessage(AccountRef account, MailDraft draft);

    OperationResult updateMessage(MessageRef ref, MessageUpdate update);
}
