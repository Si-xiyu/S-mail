package com.smartmail.agentkey.controller;

import com.smartmail.agentkey.dto.MailItemKeyAttributionResponse;
import com.smartmail.agentkey.service.MailItemKeyAttributionService;
import com.smartmail.common.response.ApiResponse;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 工作台只读入口：读取一封邮件的外部 Key 使用归因。数据只来自真实的读取审计和
 * 已提交的发信记录，不新增 Bot 配置，也不迁移或推断任何全局关系。
 */
@RestController
@RequestMapping("/api/v1/mailbox/items")
public class MailItemKeyAttributionController {

    private final MailItemKeyAttributionService attributionService;

    public MailItemKeyAttributionController(MailItemKeyAttributionService attributionService) {
        this.attributionService = attributionService;
    }

    @GetMapping("/{itemId}/key-attribution")
    public ApiResponse<MailItemKeyAttributionResponse> attribution(@PathVariable Long itemId) {
        return ApiResponse.ok(attributionService.forItem(itemId));
    }
}
