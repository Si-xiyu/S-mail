package com.smartmail.agentkey.service;

import com.smartmail.agentkey.dto.AgentKeyResponse;
import com.smartmail.attachment.dto.AttachmentResponse;
import com.smartmail.attachment.service.AttachmentService;
import com.smartmail.common.exception.BusinessException;
import com.smartmail.common.response.PageResponse;
import com.smartmail.mailbox.dto.MailboxItemResponse;
import com.smartmail.mailbox.service.MailboxService;
import com.smartmail.search.dto.SearchResultResponse;
import com.smartmail.search.service.SearchService;
import com.smartmail.workspace.dto.MailItemDetailResponse;
import com.smartmail.workspace.service.WorkspaceService;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.core.io.Resource;
import org.springframework.stereotype.Service;

import java.time.LocalDate;
import java.util.List;
import java.util.function.Supplier;

/**
 * Read-only facade for external Agents. Every call is checked against the Key's
 * mailbox and read permission, then recorded as ALLOW or DENY with the Key principal.
 * It reuses the same mailbox-scoped services as the web workspace.
 */
@Service
public class AgentMailReadService {

    private final MailboxService mailboxService;
    private final SearchService searchService;
    private final WorkspaceService workspaceService;
    private final AttachmentService attachmentService;
    private final AgentKeyService keyService;
    private final AgentAccessAuditService auditService;

    public AgentMailReadService(MailboxService mailboxService,
                                SearchService searchService,
                                WorkspaceService workspaceService,
                                AttachmentService attachmentService,
                                AgentKeyService keyService,
                                AgentAccessAuditService auditService) {
        this.mailboxService = mailboxService;
        this.searchService = searchService;
        this.workspaceService = workspaceService;
        this.attachmentService = attachmentService;
        this.keyService = keyService;
        this.auditService = auditService;
    }

    public AgentKeyResponse describe(AgentKeyContext key, HttpServletRequest request) {
        // Self introspection does not read mailbox content, so a read-disabled Key may
        // still learn its own identity and permissions.
        return execute(key, key.mailbox(), "KEY_SELF", "key:" + key.keyId(), request, false,
                () -> keyService.describe(key));
    }

    public PageResponse<MailboxItemResponse> list(AgentKeyContext key, MailboxRef target,
                                                  String folder, long page, long pageSize,
                                                  HttpServletRequest request) {
        String resource = "mailbox:" + target.resource() + "/folder:" + normalize(folder);
        return execute(key, target, "READ_LIST", resource, request,
                () -> mailboxService.list(folder, page, pageSize, target.id()));
    }

    public PageResponse<SearchResultResponse> search(AgentKeyContext key, MailboxRef target,
                                                     String keyword, String folder, Long categoryId,
                                                     Boolean starred, String sender, Boolean read,
                                                     LocalDate dateFrom, LocalDate dateTo,
                                                     long page, long pageSize,
                                                     HttpServletRequest request) {
        String resource = "mailbox:" + target.resource() + "/search:"
                + (keyword == null || keyword.isBlank() ? "*" : keyword.trim());
        return execute(key, target, "READ_SEARCH", resource, request,
                () -> searchService.search(keyword, folder, categoryId, starred, sender, read,
                        dateFrom, dateTo, page, pageSize, target.id()));
    }

    public MailItemDetailResponse detail(AgentKeyContext key, MailboxRef target, Long itemId,
                                         HttpServletRequest request) {
        String resource = "mailbox:" + target.resource() + "/item:" + itemId;
        return execute(key, target, "READ_DETAIL", resource, request, () -> {
            MailItemDetailResponse detail = workspaceService.getMailItemDetail(itemId, target.id());
            List<AttachmentResponse> attachments = detail.attachments() == null
                    ? List.of()
                    : detail.attachments().stream()
                            .map(a -> new AttachmentResponse(
                                    a.id(),
                                    a.fileName(),
                                    a.mimeType(),
                                    a.fileSize(),
                                    "/api/v1/agent-api/mailboxes/" + target.type() + "/" + target.id()
                                            + "/attachments/" + a.id()))
                            .toList();
            return new MailItemDetailResponse(
                    detail.itemId(),
                    detail.mailId(),
                    detail.folder(),
                    detail.senderEmail(),
                    detail.recipients(),
                    detail.subject(),
                    detail.contentText(),
                    detail.contentHtml(),
                    detail.read(),
                    detail.starred(),
                    detail.priority(),
                    detail.analysis(),
                    attachments,
                    detail.agent(),
                    detail.sentAt(),
                    detail.accountId(),
                    detail.accountEmail(),
                    detail.replyTo()
            );
        });
    }

    public Resource attachment(AgentKeyContext key, MailboxRef target, Long attachmentId,
                               HttpServletRequest request) {
        String resource = "mailbox:" + target.resource() + "/attachment:" + attachmentId;
        return execute(key, target, "READ_ATTACHMENT", resource, request,
                () -> attachmentService.download(attachmentId, target.id()));
    }

    private <T> T execute(AgentKeyContext key, MailboxRef target, String action, String resource,
                          HttpServletRequest request, Supplier<T> supplier) {
        return execute(key, target, action, resource, request, true, supplier);
    }

    private <T> T execute(AgentKeyContext key, MailboxRef target, String action, String resource,
                          HttpServletRequest request, boolean requireRead, Supplier<T> supplier) {
        String auditReason = null;
        try {
            if (!key.mailbox().equals(target)) {
                auditReason = "MAILBOX_MISMATCH";
                throw new BusinessException(403, "Agent Key 无权访问该邮箱");
            }
            if (requireRead && !key.readAllowed()) {
                auditReason = "READ_FORBIDDEN";
                throw new BusinessException(403, "该 Agent Key 未被授予读取权限");
            }
            T result = supplier.get();
            auditService.record(key, target, action, resource, true, null, request);
            return result;
        } catch (BusinessException ex) {
            String reason = auditReason != null
                    ? auditReason
                    : (ex.getCode() == 404 ? "RESOURCE_NOT_FOUND" : "ACCESS_DENIED");
            auditService.record(key, target, action, resource, false, reason, request);
            throw ex;
        } catch (RuntimeException ex) {
            auditService.record(key, target, action, resource, false, "UNEXPECTED_ERROR", request);
            throw ex;
        }
    }

    private String normalize(String folder) {
        return folder == null || folder.isBlank() ? "INBOX" : folder.trim().toUpperCase();
    }
}
