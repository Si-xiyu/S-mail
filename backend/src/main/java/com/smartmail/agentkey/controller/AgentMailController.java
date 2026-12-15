package com.smartmail.agentkey.controller;

import com.smartmail.agentkey.dto.AgentKeyResponse;
import com.smartmail.agentkey.security.AgentKeyContextHolder;
import com.smartmail.agentkey.service.AgentKeyContext;
import com.smartmail.agentkey.service.AgentMailReadService;
import com.smartmail.agentkey.service.MailboxRef;
import com.smartmail.attachment.service.AttachmentService;
import com.smartmail.common.response.ApiResponse;
import com.smartmail.common.response.PageResponse;
import com.smartmail.mailbox.dto.MailboxItemResponse;
import com.smartmail.search.dto.SearchResultResponse;
import com.smartmail.workspace.dto.MailItemDetailResponse;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.core.io.Resource;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.nio.charset.StandardCharsets;
import java.time.LocalDate;

/**
 * External Agent read API. Authentication uses X-SMail-Key or Authorization: Bearer
 * smk_...; the Key's mailbox is part of the path and must match the Key binding.
 */
@RestController
@RequestMapping("/api/v1/agent-api")
public class AgentMailController {

    private final AgentMailReadService readService;
    private final AttachmentService attachmentService;

    public AgentMailController(AgentMailReadService readService, AttachmentService attachmentService) {
        this.readService = readService;
        this.attachmentService = attachmentService;
    }

    @GetMapping("/key")
    public ApiResponse<AgentKeyResponse> self(HttpServletRequest request) {
        AgentKeyContext key = AgentKeyContextHolder.require();
        return ApiResponse.ok(readService.describe(key, request));
    }

    @GetMapping("/mailboxes/{mailboxType}/{mailboxId}/messages")
    public ApiResponse<PageResponse<MailboxItemResponse>> list(
            @PathVariable String mailboxType,
            @PathVariable Long mailboxId,
            @RequestParam(defaultValue = "INBOX") String folder,
            @RequestParam(defaultValue = "1") long page,
            @RequestParam(defaultValue = "20") long pageSize,
            HttpServletRequest request
    ) {
        AgentKeyContext key = AgentKeyContextHolder.require();
        return ApiResponse.ok(readService.list(key, MailboxRef.of(mailboxType, mailboxId),
                folder, page, pageSize, request));
    }

    @GetMapping("/mailboxes/{mailboxType}/{mailboxId}/search")
    public ApiResponse<PageResponse<SearchResultResponse>> search(
            @PathVariable String mailboxType,
            @PathVariable Long mailboxId,
            @RequestParam(required = false, defaultValue = "") String keyword,
            @RequestParam(required = false) String folder,
            @RequestParam(required = false) Long categoryId,
            @RequestParam(required = false) Boolean starred,
            @RequestParam(required = false) String sender,
            @RequestParam(required = false) Boolean read,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate dateFrom,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate dateTo,
            @RequestParam(defaultValue = "1") long page,
            @RequestParam(defaultValue = "20") long pageSize,
            HttpServletRequest request
    ) {
        AgentKeyContext key = AgentKeyContextHolder.require();
        return ApiResponse.ok(readService.search(key, MailboxRef.of(mailboxType, mailboxId),
                keyword, folder, categoryId, starred, sender, read, dateFrom, dateTo,
                page, pageSize, request));
    }

    @GetMapping("/mailboxes/{mailboxType}/{mailboxId}/messages/{itemId}")
    public ApiResponse<MailItemDetailResponse> detail(
            @PathVariable String mailboxType,
            @PathVariable Long mailboxId,
            @PathVariable Long itemId,
            HttpServletRequest request
    ) {
        AgentKeyContext key = AgentKeyContextHolder.require();
        return ApiResponse.ok(readService.detail(key, MailboxRef.of(mailboxType, mailboxId), itemId, request));
    }

    @GetMapping("/mailboxes/{mailboxType}/{mailboxId}/attachments/{attachmentId}")
    public ResponseEntity<Resource> attachment(
            @PathVariable String mailboxType,
            @PathVariable Long mailboxId,
            @PathVariable Long attachmentId,
            HttpServletRequest request
    ) {
        AgentKeyContext key = AgentKeyContextHolder.require();
        Resource resource = readService.attachment(key, MailboxRef.of(mailboxType, mailboxId), attachmentId, request);
        String mimeType = attachmentService.getMimeType(attachmentId);
        if (mimeType == null) {
            mimeType = "application/octet-stream";
        }
        String filename = resource.getFilename() != null ? resource.getFilename() : "attachment";
        return ResponseEntity.ok()
                .contentType(MediaType.parseMediaType(mimeType))
                .header(HttpHeaders.CONTENT_DISPOSITION,
                        ContentDisposition.attachment().filename(filename, StandardCharsets.UTF_8).build().toString())
                .body(resource);
    }
}
