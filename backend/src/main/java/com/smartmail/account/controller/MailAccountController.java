package com.smartmail.account.controller;

import com.smartmail.account.dto.DisconnectAccountResponse;
import com.smartmail.account.dto.ImapSmtpConnectRequest;
import com.smartmail.account.dto.ImapSmtpTestResponse;
import com.smartmail.account.dto.MailAccountFolderResponse;
import com.smartmail.account.dto.MailAccountResponse;
import com.smartmail.account.dto.ProviderDescriptorResponse;
import com.smartmail.account.dto.ProvisionSmartMailAccountRequest;
import com.smartmail.account.dto.SyncAccountResponse;
import com.smartmail.account.service.MailAccountService;
import com.smartmail.common.response.ApiResponse;
import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

@RestController
@RequestMapping("/api/v1/accounts")
public class MailAccountController {

    private final MailAccountService mailAccountService;

    public MailAccountController(MailAccountService mailAccountService) {
        this.mailAccountService = mailAccountService;
    }

    @GetMapping
    public ApiResponse<List<MailAccountResponse>> listAccounts() {
        return ApiResponse.ok(mailAccountService.listForCurrentUser());
    }

    @GetMapping("/providers")
    public ApiResponse<List<ProviderDescriptorResponse>> listProviders() {
        return ApiResponse.ok(mailAccountService.listProviderDescriptors());
    }

    @PostMapping("/smartmail/provision")
    public ApiResponse<MailAccountResponse> provisionSmartMail(@Valid @RequestBody ProvisionSmartMailAccountRequest request) {
        return ApiResponse.ok(mailAccountService.provisionSmartMailAccount(request));
    }

    @PostMapping("/imap/test")
    public ApiResponse<ImapSmtpTestResponse> testImapSmtp(@Valid @RequestBody ImapSmtpConnectRequest request) {
        return ApiResponse.ok(mailAccountService.testImapSmtpConnection(request));
    }

    @PostMapping("/imap/connect")
    public ApiResponse<MailAccountResponse> connectImapSmtp(@Valid @RequestBody ImapSmtpConnectRequest request) {
        return ApiResponse.ok(mailAccountService.connectImapSmtpAccount(request));
    }

    @GetMapping("/{accountId}/folders")
    public ApiResponse<List<MailAccountFolderResponse>> listFolders(@PathVariable Long accountId) {
        return ApiResponse.ok(mailAccountService.listFolders(accountId));
    }

    @PutMapping("/{accountId}/default")
    public ApiResponse<MailAccountResponse> setDefault(@PathVariable Long accountId) {
        return ApiResponse.ok(mailAccountService.setDefaultAccount(accountId));
    }

    @DeleteMapping("/{accountId}")
    public ApiResponse<DisconnectAccountResponse> disconnect(
            @PathVariable Long accountId,
            @RequestParam(defaultValue = "false") boolean purgeData
    ) {
        return ApiResponse.ok(mailAccountService.disconnectAccount(accountId, purgeData));
    }

    @PostMapping("/{accountId}/sync")
    public ApiResponse<SyncAccountResponse> sync(@PathVariable Long accountId) {
        return ApiResponse.ok(mailAccountService.syncAccount(accountId));
    }
}
