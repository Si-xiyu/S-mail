package com.smartmail.internal.controller;

import com.smartmail.common.exception.BusinessException;
import com.smartmail.common.response.ApiResponse;
import com.smartmail.internal.dto.InternalMailActionRequest;
import com.smartmail.internal.dto.InternalMailResponse;
import com.smartmail.internal.dto.InternalMailSearchResponse;
import com.smartmail.internal.dto.SaveAiResultRequest;
import com.smartmail.internal.dto.SetPriorityRequest;
import com.smartmail.internal.service.InternalToolService;
import jakarta.validation.Valid;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/internal/v1/tools")
public class InternalToolController {
    private final InternalToolService internalToolService;
    private final String internalToken;

    public InternalToolController(InternalToolService internalToolService, @Value("${smartmail.internal-token}") String internalToken) {
        this.internalToolService = internalToolService;
        this.internalToken = internalToken;
    }

    @GetMapping("/mails/{mailId}")
    public ApiResponse<InternalMailResponse> getMail(
            @RequestHeader("X-Internal-Token") String token,
            @PathVariable Long mailId,
            @RequestParam Long userId
    ) {
        verify(token);
        return ApiResponse.ok(internalToolService.getMail(mailId, userId));
    }

    @GetMapping("/mail-items/{itemId}/context")
    public ApiResponse<InternalMailResponse> getMailContext(
            @RequestHeader("X-Internal-Token") String token,
            @PathVariable Long itemId,
            @RequestParam Long userId
    ) {
        verify(token);
        return ApiResponse.ok(internalToolService.getMailContext(itemId, userId));
    }

    @GetMapping("/accounts")
    public ApiResponse<List<Map<String, Object>>> listAccounts(
            @RequestHeader("X-Internal-Token") String token,
            @RequestParam Long userId
    ) {
        verify(token);
        return ApiResponse.ok(internalToolService.listAccounts(userId));
    }

    @GetMapping("/accounts/{accountId}/folders")
    public ApiResponse<List<Map<String, Object>>> listFolders(
            @RequestHeader("X-Internal-Token") String token,
            @PathVariable Long accountId,
            @RequestParam Long userId
    ) {
        verify(token);
        return ApiResponse.ok(internalToolService.listFolders(userId, accountId));
    }

    @GetMapping("/mail-items")
    public ApiResponse<List<InternalMailSearchResponse>> listMessages(
            @RequestHeader("X-Internal-Token") String token,
            @RequestParam Long userId,
            @RequestParam(required = false) Long accountId,
            @RequestParam(required = false) String folder,
            @RequestParam(required = false) Boolean unreadOnly,
            @RequestParam(defaultValue = "10") long limit
    ) {
        verify(token);
        return ApiResponse.ok(internalToolService.listMessages(userId, accountId, folder, unreadOnly, limit));
    }

    @GetMapping("/mails/{mailId}/thread")
    public ApiResponse<List<Map<String, Object>>> getThread(
            @RequestHeader("X-Internal-Token") String token,
            @PathVariable Long mailId,
            @RequestParam Long userId
    ) {
        verify(token);
        return ApiResponse.ok(internalToolService.getThread(mailId, userId));
    }

    @GetMapping("/mail-search")
    public ApiResponse<List<InternalMailSearchResponse>> search(
            @RequestHeader("X-Internal-Token") String token,
            @RequestParam Long userId,
            @RequestParam(required = false) String keyword,
            @RequestParam(required = false) String folder,
            @RequestParam(required = false) Long accountId,
            @RequestParam(required = false) String sender,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate dateFrom,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate dateTo,
            @RequestParam(defaultValue = "10") long limit
    ) {
        verify(token);
        return ApiResponse.ok(internalToolService.search(userId, keyword, folder, accountId, sender, dateFrom, dateTo, limit));
    }

    @PostMapping("/mails/{mailId}/priority")
    public ApiResponse<Void> setPriority(
            @RequestHeader("X-Internal-Token") String token,
            @PathVariable Long mailId,
            @Valid @RequestBody SetPriorityRequest request
    ) {
        verify(token);
        internalToolService.setPriority(mailId, request);
        return ApiResponse.ok();
    }

    @PostMapping("/ai-results")
    public ApiResponse<Void> saveAiResult(
            @RequestHeader("X-Internal-Token") String token,
            @Valid @RequestBody SaveAiResultRequest request
    ) {
        verify(token);
        internalToolService.saveAiResult(request);
        return ApiResponse.ok();
    }

    @PostMapping("/analysis-results")
    public ApiResponse<Void> saveAnalysisResult(
            @RequestHeader("X-Internal-Token") String token,
            @Valid @RequestBody SaveAiResultRequest request
    ) {
        verify(token);
        internalToolService.saveAiResult(request);
        return ApiResponse.ok();
    }

    @PostMapping("/mail-actions")
    public ApiResponse<Void> mailAction(
            @RequestHeader("X-Internal-Token") String token,
            @Valid @RequestBody InternalMailActionRequest request
    ) {
        verify(token);
        internalToolService.executeAction(request);
        return ApiResponse.ok();
    }

    @PostMapping("/mail-actions/execute")
    public ApiResponse<Void> executeMailAction(
            @RequestHeader("X-Internal-Token") String token,
            @Valid @RequestBody InternalMailActionRequest request
    ) {
        verify(token);
        internalToolService.executeAction(request);
        return ApiResponse.ok();
    }

    private void verify(String token) {
        if (!internalToken.equals(token)) {
            throw new BusinessException(403, "无效 internal token");
        }
    }
}
