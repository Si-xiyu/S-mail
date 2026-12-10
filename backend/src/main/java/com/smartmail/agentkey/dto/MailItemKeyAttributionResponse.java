package com.smartmail.agentkey.dto;

import java.time.LocalDateTime;
import java.util.List;

/**
 * 单封邮件的 Key 使用归因。只汇总当前用户、同一邮箱内且 resource 精确指向该 item
 * 的允许读取与精确匹配的已提交发信，不根据邮箱中唯一一把 Key 推断，也不包含
 * 拒绝原因或其他非必要字段。{@code bot} 只在签发时显式绑定且该 Key 有确切真实记录时出现。
 */
public record MailItemKeyAttributionResponse(
        Long itemId,
        Long accountId,
        List<Attribution> entries
) {
    public record Attribution(
            String operation,
            String maskedKey,
            LocalDateTime occurredAt,
            AgentKeyBotView bot
    ) {
    }
}
