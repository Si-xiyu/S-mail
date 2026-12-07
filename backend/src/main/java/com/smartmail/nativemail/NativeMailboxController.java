package com.smartmail.nativemail;

import com.smartmail.common.response.ApiResponse;
import com.smartmail.provider.ProviderMailService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;

/**
 * 工作台与外部 Agent 共用的原生邮箱管理入口。读取正文/附件和发信沿用现有工作台接口，
 * 由 accountId 定位到同一个 Core 邮箱身份。
 */
@RestController
@RequestMapping("/api/v1/native-mailboxes")
public class NativeMailboxController {
    private final NativeMailboxService mailboxes;
    private final ProviderMailService providerMail;

    public NativeMailboxController(NativeMailboxService mailboxes, ProviderMailService providerMail) {
        this.mailboxes = mailboxes;
        this.providerMail = providerMail;
    }

    @PostMapping
    public ApiResponse<NativeMailboxService.MailboxView> create(@Valid @RequestBody CreateRequest request) {
        return ApiResponse.ok(mailboxes.create(request.localPart(), request.displayName()));
    }

    @GetMapping
    public ApiResponse<List<NativeMailboxService.MailboxView>> list() {
        return ApiResponse.ok(mailboxes.list());
    }

    @GetMapping("/{id}")
    public ApiResponse<NativeMailboxService.MailboxView> get(@PathVariable long id) {
        return ApiResponse.ok(mailboxes.get(id));
    }

    @DeleteMapping("/{id}")
    public ApiResponse<NativeMailboxService.DeleteView> delete(@PathVariable long id,
                                                               @Valid @RequestBody DeleteRequest request) {
        return ApiResponse.ok(mailboxes.delete(id, request.confirmAddress()));
    }

    @PostMapping("/{id}/sync")
    public ApiResponse<Map<String, Integer>> sync(@PathVariable long id) {
        return ApiResponse.ok(Map.of("imported", providerMail.sync(id)));
    }

    @GetMapping("/{id}/messages/{mailId}/delivery")
    public ApiResponse<NativeMailboxService.DeliveryView> delivery(@PathVariable long id,
                                                                   @PathVariable long mailId) {
        return ApiResponse.ok(mailboxes.delivery(id, mailId));
    }

    public record CreateRequest(@NotBlank @Size(max = 64) String localPart,
                                @Size(max = 128) String displayName) {
    }

    public record DeleteRequest(@NotBlank @Size(max = 190) String confirmAddress) {
    }
}
