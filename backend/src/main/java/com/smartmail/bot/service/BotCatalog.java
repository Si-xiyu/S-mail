package com.smartmail.bot.service;

import com.smartmail.bot.dto.BotSummary;
import com.smartmail.common.exception.BusinessException;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Optional;

/**
 * 内置 Bot 目录。V1 只有一个稳定标识的内置 Bot，列表结构预留以后增加更多 Bot。
 */
@Component
public class BotCatalog {

    public static final String BUILTIN_BOT_ID = "builtin-assistant";

    private static final BotSummary BUILTIN_BOT = new BotSummary(
            BUILTIN_BOT_ID,
            "SMail 助手",
            "内置邮件助手，可检索和整理当前账户的邮箱内容"
    );

    public List<BotSummary> list() {
        return List.of(BUILTIN_BOT);
    }

    public Optional<BotSummary> find(String botId) {
        if (botId == null || botId.isBlank()) {
            return Optional.empty();
        }
        return BUILTIN_BOT_ID.equals(botId.trim()) ? Optional.of(BUILTIN_BOT) : Optional.empty();
    }

    public BotSummary require(String botId) {
        return find(botId).orElseThrow(() -> new BusinessException(404, "Bot 不存在"));
    }
}
