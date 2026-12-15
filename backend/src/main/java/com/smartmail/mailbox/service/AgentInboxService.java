package com.smartmail.mailbox.service;

import com.smartmail.common.response.PageResponse;
import com.smartmail.common.security.UserContext;
import com.smartmail.mailbox.dto.MailboxItemResponse;
import com.smartmail.mailbox.mapper.AgentInboxRepository;
import org.springframework.stereotype.Service;

/**
 * Read model for the Agent Mail "All" inbox. The whole page, including its total,
 * is produced by {@link AgentInboxRepository} from one scoped statement so the web
 * client no longer fans out one paged scan per native address. Records are mapped
 * through the existing mailbox list DTO by {@link MailboxService#toResponse}.
 */
@Service
public class AgentInboxService {

    static final long MAX_PAGE_SIZE = 50;

    private final AgentInboxRepository repository;
    private final MailboxService mailboxService;

    public AgentInboxService(AgentInboxRepository repository, MailboxService mailboxService) {
        this.repository = repository;
        this.mailboxService = mailboxService;
    }

    public PageResponse<MailboxItemResponse> list(Long accountId, long page, long pageSize) {
        long userId = UserContext.requireUserId();
        long size = Math.min(Math.max(pageSize, 1), MAX_PAGE_SIZE);
        long requestedPage = Math.max(page, 1);
        AgentInboxRepository.InboxPage result = repository.list(userId, accountId, size, offsetFor(requestedPage, size));
        var records = result.records().stream()
                .map(row -> mailboxService.toResponse(row.item(), row.message()))
                .toList();
        return new PageResponse<>(records, result.total(), requestedPage, size);
    }

    /** Keeps an absurd page number from overflowing the OFFSET argument. */
    static long offsetFor(long page, long size) {
        long pageIndex = page - 1;
        return pageIndex > Long.MAX_VALUE / size ? Long.MAX_VALUE : pageIndex * size;
    }
}
