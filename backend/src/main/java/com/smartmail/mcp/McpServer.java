package com.smartmail.mcp;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.smartmail.agentkey.service.AgentKeyContext;
import jakarta.servlet.http.HttpServletRequest;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Stateless MCP JSON-RPC 2.0 dispatcher. The protocol surface is deliberately small:
 * initialize / ping / tools list / tools call. Tool execution is delegated to
 * {@link McpToolService}, which applies the Agent Key's mailbox scope and permissions.
 */
@Component
public class McpServer {

    private static final Logger log = LoggerFactory.getLogger(McpServer.class);

    public static final String LATEST_PROTOCOL_VERSION = "2025-06-18";
    private static final Set<String> SUPPORTED_PROTOCOLS =
            Set.of("2024-11-05", "2025-03-26", "2025-06-18");

    private final McpToolService tools;
    private final ObjectMapper json;

    public McpServer(McpToolService tools, ObjectMapper json) {
        this.tools = tools;
        this.json = json;
    }

    public JsonNode handle(JsonNode root, AgentKeyContext key, String rawKey, HttpServletRequest request) {
        if (root.isArray()) {
            if (root.isEmpty()) {
                return error(null, -32600, "批量请求不能为空");
            }
            ArrayNode responses = json.createArrayNode();
            for (JsonNode item : root) {
                JsonNode response = handleOne(item, key, rawKey, request);
                if (response != null) {
                    responses.add(response);
                }
            }
            return responses.isEmpty() ? null : responses;
        }
        return handleOne(root, key, rawKey, request);
    }

    private JsonNode handleOne(JsonNode request, AgentKeyContext key, String rawKey, HttpServletRequest http) {
        if (request == null || !request.isObject()) {
            return error(null, -32600, "请求必须是 JSON-RPC 2.0 对象");
        }
        JsonNode id = request.get("id");
        boolean notification = id == null || id.isNull();
        String method = request.path("method").asText(null);
        if (method == null || method.isBlank()) {
            return notification ? null : error(id, -32600, "缺少 method");
        }
        JsonNode params = request.get("params");

        switch (method) {
            case "initialize":
                return notification ? null : result(id, initialize(params));
            case "notifications/initialized":
            case "notifications/cancelled":
                return null;
            case "ping":
                return notification ? null : result(id, json.createObjectNode());
            case "tools/list":
                return notification ? null : result(id, toolList());
            case "tools/call":
                return notification ? null : toolCall(id, params, key, rawKey, http);
            case "resources/list":
                ObjectNode resources = json.createObjectNode();
                resources.set("resources", json.createArrayNode());
                return notification ? null : result(id, resources);
            case "prompts/list":
                ObjectNode prompts = json.createObjectNode();
                prompts.set("prompts", json.createArrayNode());
                return notification ? null : result(id, prompts);
            default:
                return notification ? null : error(id, -32601, "不支持的方法: " + method);
        }
    }

    private ObjectNode initialize(JsonNode params) {
        String requested = params == null ? null : params.path("protocolVersion").asText(null);
        String version = requested != null && SUPPORTED_PROTOCOLS.contains(requested)
                ? requested : LATEST_PROTOCOL_VERSION;
        ObjectNode result = json.createObjectNode();
        result.put("protocolVersion", version);
        ObjectNode capabilities = result.putObject("capabilities");
        ObjectNode toolCapability = capabilities.putObject("tools");
        toolCapability.put("listChanged", false);
        ObjectNode serverInfo = result.putObject("serverInfo");
        serverInfo.put("name", "smail-core");
        serverInfo.put("title", "SMail Core");
        serverInfo.put("version", "1.0.0");
        result.put("instructions",
                "SMail Core 邮件工具。所有工具只操作当前 Agent Key 绑定的邮箱；"
                        + "读取需要 Key 的读取权限，发信遵守 Key 的 FORBIDDEN/APPROVAL_REQUIRED/ALLOWED 规则。");
        return result;
    }

    private ObjectNode toolList() {
        ObjectNode result = json.createObjectNode();
        ArrayNode list = result.putArray("tools");
        for (Map<String, Object> tool : toolDefinitions()) {
            list.add(json.valueToTree(tool));
        }
        return result;
    }

    private JsonNode toolCall(JsonNode id, JsonNode params, AgentKeyContext key, String rawKey,
                              HttpServletRequest request) {
        if (params == null || !params.isObject()) {
            return error(id, -32602, "tools/call 需要 params 对象");
        }
        String name = params.path("name").asText(null);
        if (name == null || name.isBlank()) {
            return error(id, -32602, "tools/call 缺少工具名");
        }
        if (!toolNames().contains(name)) {
            return error(id, -32602, "未知工具: " + name);
        }
        JsonNode arguments = params.get("arguments");
        if (arguments != null && !arguments.isNull() && !arguments.isObject()) {
            return error(id, -32602, "arguments 必须是对象");
        }
        ObjectNode result = json.createObjectNode();
        ArrayNode content = result.putArray("content");
        try {
            Map<String, Object> output = tools.invoke(name, arguments, key, rawKey, request);
            String text = json.writeValueAsString(output);
            ObjectNode textNode = content.addObject();
            textNode.put("type", "text");
            textNode.put("text", text);
            result.set("structuredContent", json.valueToTree(output));
            result.put("isError", false);
        } catch (com.smartmail.common.exception.BusinessException ex) {
            ObjectNode textNode = content.addObject();
            textNode.put("type", "text");
            textNode.put("text", "SMail 错误 " + ex.getCode() + ": " + ex.getMessage());
            result.put("isError", true);
        } catch (Exception ex) {
            // 只把稳定文案回给外部 Agent，异常细节留在服务端日志，避免泄露 SQL/列名/路径。
            log.warn("MCP 工具执行失败: tool={}", name, ex);
            ObjectNode textNode = content.addObject();
            textNode.put("type", "text");
            textNode.put("text", "SMail 工具执行失败，请稍后重试");
            result.put("isError", true);
        }
        return result(id, result);
    }

    private Set<String> toolNames() {
        Set<String> names = new java.util.LinkedHashSet<>();
        for (Map<String, Object> tool : toolDefinitions()) {
            names.add(String.valueOf(tool.get("name")));
        }
        return names;
    }

    private List<Map<String, Object>> toolDefinitions() {
        List<Map<String, Object>> tools = new ArrayList<>();
        tools.add(tool("smail_whoami",
                "Show the Agent Key identity, bound mailbox and permissions.",
                Map.of()));
        tools.add(tool("smail_list_messages",
                "List mailbox items in a folder. Requires the Key's read permission.",
                Map.of(
                        "folder", Map.of("type", "string",
                                "description", "INBOX, SENT, TRASH or JUNK",
                                "default", "INBOX"),
                        "page", Map.of("type", "integer", "minimum", 1, "default", 1),
                        "pageSize", Map.of("type", "integer", "minimum", 1, "maximum", 50, "default", 20)
                )));
        tools.add(tool("smail_search_messages",
                "Search mailbox items with keyword and filters. Requires read permission.",
                Map.of(
                        "keyword", Map.of("type", "string", "description", "Subject/body/sender keyword"),
                        "folder", Map.of("type", "string"),
                        "sender", Map.of("type", "string"),
                        "read", Map.of("type", "boolean"),
                        "starred", Map.of("type", "boolean"),
                        "categoryId", Map.of("type", "integer"),
                        "dateFrom", Map.of("type", "string", "description", "ISO date, e.g. 2026-01-31"),
                        "dateTo", Map.of("type", "string", "description", "ISO date, inclusive"),
                        "page", Map.of("type", "integer", "minimum", 1, "default", 1),
                        "pageSize", Map.of("type", "integer", "minimum", 1, "maximum", 50, "default", 20)
                )));
        tools.add(tool("smail_get_message",
                "Read one mailbox item, including body and attachment metadata. Requires read permission.",
                Map.of("itemId", Map.of("type", "integer", "description", "Mailbox item id")),
                List.of("itemId")));
        tools.add(tool("smail_send_email",
                "Send an email as the mailbox bound to this Key. The Key send policy decides direct send, "
                        + "pending approval or rejection; the sender address cannot be overridden. "
                        + "Attachments are not supported by this tool yet.",
                Map.of(
                        "to", Map.of("type", "array", "items", Map.of("type", "string"),
                                "description", "Recipient addresses"),
                        "cc", Map.of("type", "array", "items", Map.of("type", "string")),
                        "bcc", Map.of("type", "array", "items", Map.of("type", "string")),
                        "subject", Map.of("type", "string"),
                        "text", Map.of("type", "string", "description", "Plain text body"),
                        "html", Map.of("type", "string", "description", "Optional HTML body"),
                        "clientRequestId", Map.of("type", "string",
                                "description", "Idempotency key for retries")
                ),
                List.of("to", "subject")));
        return tools;
    }

    private Map<String, Object> tool(String name, String description, Map<String, Object> properties) {
        return tool(name, description, properties, List.of());
    }

    private Map<String, Object> tool(String name, String description, Map<String, Object> properties,
                                     List<String> required) {
        Map<String, Object> schema = new LinkedHashMap<>();
        schema.put("type", "object");
        schema.put("properties", properties);
        schema.put("required", required);
        schema.put("additionalProperties", false);
        Map<String, Object> tool = new LinkedHashMap<>();
        tool.put("name", name);
        tool.put("description", description);
        tool.put("inputSchema", schema);
        return tool;
    }

    private ObjectNode result(JsonNode id, JsonNode value) {
        ObjectNode response = json.createObjectNode();
        response.put("jsonrpc", "2.0");
        response.set("id", id);
        response.set("result", value);
        return response;
    }

    private ObjectNode error(JsonNode id, int code, String message) {
        ObjectNode response = json.createObjectNode();
        response.put("jsonrpc", "2.0");
        if (id == null) {
            response.putNull("id");
        } else {
            response.set("id", id);
        }
        ObjectNode error = response.putObject("error");
        error.put("code", code);
        error.put("message", message);
        return response;
    }
}
