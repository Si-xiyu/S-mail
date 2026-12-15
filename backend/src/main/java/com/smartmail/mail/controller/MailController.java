package com.smartmail.mail.controller;

import com.smartmail.common.response.ApiResponse;
import com.smartmail.mail.dto.MailDetailResponse;
import com.smartmail.mail.dto.MailSendResponse;
import com.smartmail.mail.dto.SendMailRequest;
import com.smartmail.mail.dto.ThreadMessageResponse;
import com.smartmail.mail.service.MailService;
import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.GetMapping;
import com.smartmail.provider.ProviderMailService;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

@RestController
@RequestMapping("/api/v1/mails")
public class MailController {
    private final MailService mailService;

    private final ProviderMailService providerMail;

    public MailController(MailService mailService, ProviderMailService providerMail) {
        this.providerMail = providerMail;
        this.mailService = mailService;
    }

    @PostMapping
    public ApiResponse<MailSendResponse> send(@Valid @RequestBody SendMailRequest request) {
        return ApiResponse.ok(providerMail.sendIfConnected(request).orElseGet(() -> mailService.send(request)));
    }

    @PostMapping("/send")
    public ApiResponse<MailSendResponse> sendAlias(@Valid @RequestBody SendMailRequest request) {
        return send(request);
    }

    @GetMapping("/{mailId}")
    public ApiResponse<MailDetailResponse> detail(@PathVariable Long mailId,
                                                  @RequestParam(required = false) Long accountId) {
        return ApiResponse.ok(accountId == null ? mailService.detail(mailId) : mailService.detail(mailId, accountId));
    }

    @GetMapping("/items/{itemId}")
    public ApiResponse<MailDetailResponse> detailByItem(@PathVariable Long itemId,
                                                        @RequestParam(required = false) Long accountId) {
        return ApiResponse.ok(accountId == null
                ? mailService.detailByItemId(itemId)
                : mailService.detailByItemId(itemId, accountId));
    }

    @GetMapping("/{mailId}/thread")
    public ApiResponse<List<ThreadMessageResponse>> getThread(@PathVariable Long mailId,
                                                              @RequestParam(required = false) Long accountId) {
        return ApiResponse.ok(accountId == null
                ? mailService.getThread(mailId)
                : mailService.getThread(mailId, accountId));
    }

    @GetMapping("/{mailId}/path")
    public ApiResponse<List<ThreadMessageResponse>> getMailPath(@PathVariable Long mailId,
                                                                @RequestParam(required = false) Long accountId) {
        return ApiResponse.ok(accountId == null
                ? mailService.getMailPath(mailId)
                : mailService.getMailPath(mailId, accountId));
    }
}
