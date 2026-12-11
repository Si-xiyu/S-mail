package com.smartmail.mcp;

import com.fasterxml.jackson.databind.JsonNode;
import com.smartmail.agent.dto.AgentSendAcceptResponse;
import com.smartmail.agent.dto.AgentSendMailRequest;
import com.smartmail.agent.send.AgentSendService;
import com.smartmail.agentkey.service.AgentAccessAuditService;
import com.smartmail.agentkey.service.AgentKeyContext;
import com.smartmail.agentkey.service.AgentMailReadService;
import com.smartmail.common.exception.BusinessException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.ConstraintViolation;
import jakarta.validation.Validator;
import org.springframework.stereotype.Service;

import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Executes the MCP tool surface with the authenticated Agent Key. Tool arguments are
 * validated here so the JSON-RPC layer stays protocol-only. Mailbox scoping always
 * comes from the Key, never from tool arguments.
 */
@Service
public class McpToolService {

    private final AgentMailReadService read;
    private final AgentSendService sends;
    private final AgentAccessAuditService audit;
    private final Validator validator;

    public McpToolService(AgentMailReadService read, AgentSendService sends,
                          AgentAccessAuditService audit, Validator validator) {
        this.read = read;
        this.sends = sends;
        this.audit = audit;
        this.validator = validator;
    }

    public Map<String, Object> invoke(String name, JsonNode args, AgentKeyContext key,
                                      String rawKey, HttpServletRequest request) {
        JsonNode arguments = args == null || args.isNull() ? null : args;
        switch (name) {
            case "smail_whoami":
                // 走 read service 的 self 入口，保留 KEY_SELF 审计，而不是绕开审计直读 Key。
                return Map.of("key", read.describe(key, request));
            case "smail_list_messages": {
                String folder = stringArg(arguments, "folder", "INBOX");
                long page = longArg(arguments, "page", 1, 1, Long.MAX_VALUE);
                long pageSize = longArg(arguments, "pageSize", 20, 1, 50);
                Map<String, Object> output = new LinkedHashMap<>();
                output.put("mailbox", mailbox(key));
                output.put("page", read.list(key, key.mailbox(), folder, page, pageSize, request));
                return output;
            }
            case "smail_search_messages": {
                String keyword = stringArg(arguments, "keyword", "");
                String folder = stringArg(arguments, "folder", null);
                String sender = stringArg(arguments, "sender", null);
                Boolean readFlag = booleanArg(arguments, "read");
                Boolean starred = booleanArg(arguments, "starred");
                Long categoryId = nullableLong(arguments, "categoryId");
                LocalDate dateFrom = dateArg(arguments, "dateFrom");
                LocalDate dateTo = dateArg(arguments, "dateTo");
                long page = longArg(arguments, "page", 1, 1, Long.MAX_VALUE);
                long pageSize = longArg(arguments, "pageSize", 20, 1, 50);
                Map<String, Object> output = new LinkedHashMap<>();
                output.put("mailbox", mailbox(key));
                output.put("page", read.search(key, key.mailbox(), keyword, folder, categoryId,
                        starred, sender, readFlag, dateFrom, dateTo, page, pageSize, request));
                return output;
            }
            case "smail_get_message": {
                long itemId = longArg(arguments, "itemId", -1, 1, Long.MAX_VALUE);
                Map<String, Object> output = new LinkedHashMap<>();
                output.put("mailbox", mailbox(key));
                output.put("message", read.detail(key, key.mailbox(), itemId, request));
                return output;
            }
            case "smail_send_email": {
                AgentSendMailRequest sendRequest = new AgentSendMailRequest(
                        stringListArg(arguments, "to", true),
                        stringListArg(arguments, "cc", false),
                        stringListArg(arguments, "bcc", false),
                        requiredString(arguments, "subject"),
                        stringArg(arguments, "text", ""),
                        stringArg(arguments, "html", null),
                        List.of(),
                        stringArg(arguments, "clientRequestId", null)
                );
                validate(sendRequest);
                Map<String, Object> output = new LinkedHashMap<>();
                AgentSendAcceptResponse response;
                try {
                    response = sends.send(rawKey, sendRequest);
                } catch (BusinessException ex) {
                    audit.record(key, "SEND_MAIL", "mailbox:" + key.mailboxAddress(),
                            false, "SEND_REJECTED_" + ex.getCode(), request);
                    throw ex;
                }
                String status = response.status() == null ? "UNKNOWN" : response.status().toUpperCase(Locale.ROOT);
                boolean accepted = !Set.of("FORBIDDEN", "REJECTED", "CANCELLED", "FAILED", "UNKNOWN")
                        .contains(status);
                audit.record(key, "SEND_MAIL", "request:" + response.requestId(), accepted, status, request);
                if ("FAILED".equals(status) || "UNKNOWN".equals(status)) {
                    throw new BusinessException(502, "发信未成功，状态: " + response.status()
                            + (response.message() == null ? "" : "，" + response.message()));
                }
                output.put("sendRequest", response);
                return output;
            }
            default:
                throw new BusinessException(400, "未知工具: " + name);
        }
    }

    private void validate(AgentSendMailRequest request) {
        Set<ConstraintViolation<AgentSendMailRequest>> violations = validator.validate(request);
        if (!violations.isEmpty()) {
            ConstraintViolation<AgentSendMailRequest> first = violations.iterator().next();
            throw new BusinessException(400, "参数不合法: " + first.getPropertyPath() + " " + first.getMessage());
        }
    }

    private Map<String, Object> mailbox(AgentKeyContext key) {
        Map<String, Object> mailbox = new LinkedHashMap<>();
        mailbox.put("type", key.mailbox().type());
        mailbox.put("id", key.mailbox().id());
        mailbox.put("address", key.mailboxAddress());
        mailbox.put("provider", key.mailboxProvider());
        return mailbox;
    }

    private String requiredString(JsonNode args, String name) {
        String value = stringArg(args, name, null);
        if (value == null || value.isBlank()) {
            throw new BusinessException(400, "缺少必填参数: " + name);
        }
        return value;
    }

    private String stringArg(JsonNode args, String name, String fallback) {
        if (args == null || !args.hasNonNull(name)) {
            return fallback;
        }
        JsonNode value = args.get(name);
        if (!value.isTextual()) {
            throw new BusinessException(400, "参数 " + name + " 必须是字符串");
        }
        String text = value.asText();
        return text.isBlank() && fallback != null ? fallback : text;
    }

    private long longArg(JsonNode args, String name, long fallback, long min, long max) {
        Long value = nullableLong(args, name);
        if (value == null) {
            if (fallback < min) {
                throw new BusinessException(400, "缺少必填参数: " + name);
            }
            return fallback;
        }
        if (value < min || value > max) {
            throw new BusinessException(400, "参数 " + name + " 超出范围");
        }
        return value;
    }

    private Long nullableLong(JsonNode args, String name) {
        if (args == null || !args.hasNonNull(name)) {
            return null;
        }
        JsonNode value = args.get(name);
        if (!value.isIntegralNumber()) {
            throw new BusinessException(400, "参数 " + name + " 必须是整数");
        }
        return value.asLong();
    }

    private Boolean booleanArg(JsonNode args, String name) {
        if (args == null || !args.hasNonNull(name)) {
            return null;
        }
        JsonNode value = args.get(name);
        if (!value.isBoolean()) {
            throw new BusinessException(400, "参数 " + name + " 必须是布尔值");
        }
        return value.asBoolean();
    }

    private List<String> stringListArg(JsonNode args, String name, boolean required) {
        if (args == null || !args.hasNonNull(name)) {
            if (required) {
                throw new BusinessException(400, "缺少必填参数: " + name);
            }
            return List.of();
        }
        JsonNode value = args.get(name);
        List<String> result = new ArrayList<>();
        if (value.isTextual()) {
            for (String part : value.asText().split(",")) {
                if (!part.isBlank()) {
                    result.add(part.trim());
                }
            }
        } else if (value.isArray()) {
            for (JsonNode item : value) {
                if (!item.isTextual() || item.asText().isBlank()) {
                    throw new BusinessException(400, "参数 " + name + " 必须是非空字符串数组");
                }
                result.add(item.asText().trim());
            }
        } else {
            throw new BusinessException(400, "参数 " + name + " 必须是字符串或字符串数组");
        }
        if (required && result.isEmpty()) {
            throw new BusinessException(400, "参数 " + name + " 不能为空");
        }
        return result;
    }

    private LocalDate dateArg(JsonNode args, String name) {
        String value = stringArg(args, name, null);
        if (value == null || value.isBlank()) {
            return null;
        }
        try {
            return LocalDate.parse(value);
        } catch (DateTimeParseException ex) {
            throw new BusinessException(400, "参数 " + name + " 不是 ISO 日期");
        }
    }
}
