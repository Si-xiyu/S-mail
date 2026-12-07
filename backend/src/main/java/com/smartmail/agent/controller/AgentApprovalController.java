package com.smartmail.agent.controller;

import com.smartmail.agent.approval.AgentApprovalService;
import com.smartmail.agent.dto.AgentApprovalDetail;
import com.smartmail.agent.dto.AgentApprovalSummary;
import com.smartmail.agent.dto.CancelByMailboxRequest;
import com.smartmail.agent.dto.RejectApprovalRequest;
import com.smartmail.agent.dto.RetryApprovalRequest;
import com.smartmail.common.response.ApiResponse;
import com.smartmail.common.response.PageResponse;
import com.smartmail.common.security.UserContext;
import jakarta.validation.Valid;
import org.springframework.core.io.Resource;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.nio.charset.StandardCharsets;
import java.util.Map;

/**
 * 工作台发信审批接口。用户会话决定可见范围，所有查询都按 userId 过滤。
 */
@RestController
@RequestMapping("/api/v1/agent/approvals")
public class AgentApprovalController {

    private final AgentApprovalService approvals;

    public AgentApprovalController(AgentApprovalService approvals) {
        this.approvals = approvals;
    }

    @GetMapping
    public ApiResponse<PageResponse<AgentApprovalSummary>> list(
            @RequestParam(required = false) Long mailboxId,
            @RequestParam(required = false) String status,
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "20") int pageSize) {
        return ApiResponse.ok(approvals.list(UserContext.requireUserId(), mailboxId, status, page, pageSize));
    }

    @GetMapping("/{requestId}")
    public ApiResponse<AgentApprovalDetail> detail(@PathVariable String requestId) {
        return ApiResponse.ok(approvals.detail(UserContext.requireUserId(), requestId));
    }

    @PostMapping("/{requestId}/approve")
    public ApiResponse<AgentApprovalDetail> approve(@PathVariable String requestId) {
        return ApiResponse.ok(approvals.approve(UserContext.requireUserId(), requestId));
    }

    @PostMapping("/{requestId}/reject")
    public ApiResponse<AgentApprovalDetail> reject(
            @PathVariable String requestId,
            @Valid @RequestBody(required = false) RejectApprovalRequest request) {
        return ApiResponse.ok(approvals.reject(UserContext.requireUserId(), requestId,
                request == null ? null : request.reason()));
    }

    @PostMapping("/{requestId}/retry")
    public ApiResponse<AgentApprovalDetail> retry(
            @PathVariable String requestId,
            @Valid @RequestBody(required = false) RetryApprovalRequest request) {
        return ApiResponse.ok(approvals.retry(UserContext.requireUserId(), requestId,
                request != null && request.confirmed()));
    }

    @PostMapping("/{requestId}/cancel")
    public ApiResponse<AgentApprovalDetail> cancel(
            @PathVariable String requestId,
            @Valid @RequestBody(required = false) RejectApprovalRequest request) {
        return ApiResponse.ok(approvals.cancel(UserContext.requireUserId(), requestId,
                request == null ? null : request.reason()));
    }

    /** 邮箱删除/停用时取消该邮箱下所有 PENDING / APPROVED 审批。 */
    @PostMapping("/cancel-by-mailbox")
    public ApiResponse<Map<String, Integer>> cancelByMailbox(@Valid @RequestBody CancelByMailboxRequest request) {
        int cancelled = approvals.cancelByMailbox(UserContext.requireUserId(), request.mailboxId(), request.reason());
        return ApiResponse.ok(Map.of("cancelled", cancelled));
    }

    @GetMapping("/{requestId}/attachments/{attachmentId}")
    public ResponseEntity<Resource> downloadAttachment(@PathVariable String requestId,
                                                       @PathVariable Long attachmentId) {
        AgentApprovalService.AttachmentDownload download = approvals.downloadAttachment(
                UserContext.requireUserId(), requestId, attachmentId);
        MediaType mediaType;
        try {
            mediaType = MediaType.parseMediaType(download.mimeType());
        } catch (RuntimeException ex) {
            mediaType = MediaType.APPLICATION_OCTET_STREAM;
        }
        return ResponseEntity.ok()
                .contentType(mediaType)
                .header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.attachment()
                        .filename(download.filename(), StandardCharsets.UTF_8).build().toString())
                .body(download.resource());
    }
}
