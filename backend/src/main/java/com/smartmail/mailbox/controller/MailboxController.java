package com.smartmail.mailbox.controller;

import com.smartmail.common.response.ApiResponse;
import com.smartmail.common.response.PageResponse;
import com.smartmail.mailbox.dto.BatchItemIdsRequest;
import com.smartmail.mailbox.dto.BatchMoveRequest;
import com.smartmail.mailbox.dto.BatchReadRequest;
import com.smartmail.mailbox.dto.BatchStarRequest;
import com.smartmail.mailbox.dto.CategoryChangeRequest;
import com.smartmail.mailbox.dto.MailboxItemResponse;
import com.smartmail.mailbox.dto.MailboxTreeResponse;
import com.smartmail.mailbox.dto.MoveRequest;
import com.smartmail.mailbox.dto.ReadRequest;
import com.smartmail.mailbox.dto.StarRequest;
import com.smartmail.mailbox.service.MailboxService;
import com.smartmail.mailbox.service.MailboxTreeService;
import com.smartmail.search.dto.SearchResultResponse;
import com.smartmail.search.service.SearchService;
import jakarta.validation.Valid;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.LocalDate;

@RestController
@RequestMapping("/api/v1/mailbox")
public class MailboxController {
    private final MailboxService mailboxService;
    private final MailboxTreeService mailboxTreeService;
    private final SearchService searchService;

    public MailboxController(MailboxService mailboxService, MailboxTreeService mailboxTreeService,
                             SearchService searchService) {
        this.mailboxService = mailboxService;
        this.mailboxTreeService = mailboxTreeService;
        this.searchService = searchService;
    }

    @GetMapping("/tree")
    public ApiResponse<MailboxTreeResponse> tree() {
        return ApiResponse.ok(mailboxTreeService.tree());
    }

    @GetMapping
    public ApiResponse<PageResponse<MailboxItemResponse>> list(
            @RequestParam(defaultValue = "INBOX") String folder,
            @RequestParam(required = false) Long accountId,
            @RequestParam(defaultValue = "1") long page,
            @RequestParam(defaultValue = "20") long pageSize
    ) {
        return ApiResponse.ok(accountId == null
                ? mailboxService.list(folder, page, pageSize)
                : mailboxService.list(folder, page, pageSize, accountId));
    }

    @PatchMapping("/items/{itemId}/read")
    public ApiResponse<Void> markRead(@PathVariable Long itemId, @RequestBody ReadRequest request) {
        mailboxService.markRead(itemId, Boolean.TRUE.equals(request.read()));
        return ApiResponse.ok();
    }

    @PatchMapping("/items/{itemId}/star")
    public ApiResponse<Void> star(@PathVariable Long itemId, @RequestBody StarRequest request) {
        mailboxService.star(itemId, Boolean.TRUE.equals(request.starred()));
        return ApiResponse.ok();
    }

    @DeleteMapping("/items/{itemId}")
    public ApiResponse<Void> delete(@PathVariable Long itemId) {
        mailboxService.delete(itemId);
        return ApiResponse.ok();
    }

    @GetMapping("/search")
    public ApiResponse<PageResponse<SearchResultResponse>> search(
            @RequestParam(required = false, defaultValue = "") String keyword,
            @RequestParam(required = false) String folder,
            @RequestParam(required = false) Long categoryId,
            @RequestParam(required = false) Boolean starred,
            @RequestParam(required = false) String sender,
            @RequestParam(required = false) Long accountId,
            @RequestParam(required = false) Boolean read,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate dateFrom,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate dateTo,
            @RequestParam(defaultValue = "1") long page,
            @RequestParam(defaultValue = "20") long pageSize
    ) {
        return ApiResponse.ok(searchService.search(
                keyword, folder, categoryId, starred, sender, read, dateFrom, dateTo, page, pageSize, accountId));
    }

    @PatchMapping("/items/{itemId}/category")
    public ApiResponse<Void> changeCategory(@PathVariable Long itemId,
                                             @Valid @RequestBody CategoryChangeRequest request) {
        mailboxService.changeCategory(itemId, request.categoryId());
        return ApiResponse.ok();
    }

    @DeleteMapping("/items/{itemId}/categories/{categoryId}")
    public ApiResponse<Void> removeCategory(@PathVariable Long itemId, @PathVariable Long categoryId) {
        mailboxService.removeCategory(itemId, categoryId);
        return ApiResponse.ok();
    }

    @PostMapping("/items/{itemId}/move")
    public ApiResponse<Void> move(@PathVariable Long itemId,
                                   @Valid @RequestBody MoveRequest request) {
        mailboxService.move(itemId, request.folder());
        return ApiResponse.ok();
    }

    @PostMapping("/items/batch/read")
    public ApiResponse<Void> batchRead(@Valid @RequestBody BatchReadRequest request) {
        mailboxService.batchRead(request.itemIds(), Boolean.TRUE.equals(request.read()));
        return ApiResponse.ok();
    }

    @PostMapping("/items/batch/star")
    public ApiResponse<Void> batchStar(@Valid @RequestBody BatchStarRequest request) {
        mailboxService.batchStar(request.itemIds(), Boolean.TRUE.equals(request.starred()));
        return ApiResponse.ok();
    }

    @PostMapping("/items/batch/delete")
    public ApiResponse<Void> batchDelete(@Valid @RequestBody BatchItemIdsRequest request) {
        mailboxService.batchDelete(request.itemIds());
        return ApiResponse.ok();
    }

    @PostMapping("/items/batch/move")
    public ApiResponse<Void> batchMove(@Valid @RequestBody BatchMoveRequest request) {
        mailboxService.batchMove(request.itemIds(), request.folder());
        return ApiResponse.ok();
    }
}
