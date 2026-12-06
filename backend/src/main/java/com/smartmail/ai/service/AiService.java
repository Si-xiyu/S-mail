package com.smartmail.ai.service;

import com.smartmail.ai.dto.AgentTaskRequest;
import com.smartmail.ai.dto.AgentTaskResponse;
import com.smartmail.common.exception.BusinessException;
import com.smartmail.common.security.UserContext;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.web.client.RestTemplateBuilder;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestTemplate;

import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

@Service
public class AiService {
    private final RestTemplate restTemplate;
    private final RestTemplate quickRestTemplate;
    private final String agentBaseUrl;
    private final boolean enabled;
    private final String pluginToken;

    public AiService(
            RestTemplateBuilder builder,
            @Value("${smartmail.ai.agent-base-url}") String agentBaseUrl,
            @Value("${smartmail.ai.enabled}") boolean enabled,
            @Value("${smartmail.ai.timeout-seconds}") long timeoutSeconds,
            @Value("${smartmail.ai.plugin-token:smartmail-agent-plugin-dev-token}") String pluginToken
    ) {
        this.restTemplate = builder
                .setConnectTimeout(Duration.ofSeconds(timeoutSeconds))
                .setReadTimeout(Duration.ofSeconds(timeoutSeconds))
                .build();
        this.quickRestTemplate = builder
                .setConnectTimeout(Duration.ofSeconds(3))
                .setReadTimeout(Duration.ofSeconds(6))
                .build();
        this.agentBaseUrl = agentBaseUrl.replaceAll("/+$", "");
        this.enabled = enabled;
        this.pluginToken = pluginToken;
    }

    public boolean isGloballyEnabled() {
        return enabled;
    }

    public AgentTaskResponse runMailTask(Long mailId, String task) {
        Long userId = UserContext.requireUserId();
        return runMailTask(mailId, userId, task);
    }

    public AgentTaskResponse runMailTask(Long mailId, Long userId, String task) {
        return runMailTask(mailId, userId, task, Map.of());
    }

    public AgentTaskResponse runMailTask(Long mailId, Long userId, String task, Map<String, Object> pluginConfig) {
        if (!enabled) {
            return disabledResponse(task);
        }
        try {
            Map<String, Object> safeConfig = pluginConfig == null ? Map.of() : pluginConfig;
            AgentTaskResponse response = restTemplate.postForObject(
                    agentBaseUrl + "/api/v1/agent/tasks",
                    new AgentTaskRequest(mailId, userId, task, safeConfig),
                    AgentTaskResponse.class
            );
            if (response == null) {
                throw new BusinessException(502, "Agent 返回为空");
            }
            return response;
        } catch (RestClientException ex) {
            Map<String, Object> result = new LinkedHashMap<>();
            result.put("message", "Agent 暂不可用，基础邮件功能不受影响");
            result.put("reason", ex.getMessage());
            return new AgentTaskResponse(task, "FALLBACK", result);
        }
    }

    public Map<String, Object> testLlmConnection(Map<String, Object> request) {
        try {
            @SuppressWarnings("unchecked")
            Map<String, Object> response = restTemplate.postForObject(
                    agentBaseUrl + "/plugin/v1/llm/test",
                    new HttpEntity<>(request, pluginHeaders()),
                    Map.class
            );
            if (response == null) {
                return Map.of("ok", false, "provider", "UNKNOWN", "model", "", "latencyMs", 0, "message", "Agent 返回为空");
            }
            return response;
        } catch (RestClientException ex) {
            Map<String, Object> result = new LinkedHashMap<>();
            result.put("ok", false);
            result.put("provider", String.valueOf(request.getOrDefault("provider", "UNKNOWN")));
            result.put("model", String.valueOf(request.getOrDefault("model", "")));
            result.put("latencyMs", 0);
            result.put("message", "无法连接到 Agent 服务: " + ex.getMessage());
            return result;
        }
    }

    public Map<String, Object> analyzeMail(Map<String, Object> request) {
        if (!enabled) {
            Map<String, Object> result = new LinkedHashMap<>();
            result.put("status", "DISABLED");
            result.put("message", "AI Plugin is disabled");
            return result;
        }
        try {
            @SuppressWarnings("unchecked")
            Map<String, Object> response = restTemplate.postForObject(
                    agentBaseUrl + "/plugin/v1/analysis/mail",
                    new HttpEntity<>(request, pluginHeaders()),
                    Map.class
            );
            if (response == null) {
                throw new BusinessException(502, "Agent Plugin 返回为空");
            }
            return response;
        } catch (RestClientException ex) {
            Map<String, Object> result = new LinkedHashMap<>();
            result.put("status", "FAILED");
            result.put("errorCode", "PLUGIN_UNAVAILABLE");
            result.put("message", ex.getMessage());
            result.put("fallbackAvailable", true);
            return result;
        }
    }

    public Map<String, Object> checkHealth() {
        try {
            @SuppressWarnings("unchecked")
            Map<String, Object> response = restTemplate.getForObject(
                    agentBaseUrl + "/plugin/v1/health",
                    Map.class
            );
            return response != null ? response : Map.of("status", "DOWN");
        } catch (RestClientException ex) {
            Map<String, Object> fallback = new LinkedHashMap<>();
            fallback.put("status", "DOWN");
            fallback.put("message", ex.getMessage());
            return fallback;
        }
    }

    public Map<String, Object> chat(Map<String, Object> request) {
        if (!enabled) {
            Map<String, Object> result = new LinkedHashMap<>();
            result.put("status", "DISABLED");
            result.put("answer", "AI Plugin is disabled.");
            return result;
        }
        try {
            @SuppressWarnings("unchecked")
            Map<String, Object> response = restTemplate.postForObject(
                    agentBaseUrl + "/plugin/v1/agent/chat",
                    new HttpEntity<>(request, pluginHeaders()),
                    Map.class
            );
            if (response == null) {
                throw new BusinessException(502, "Agent 返回为空");
            }
            return response;
        } catch (RestClientException ex) {
            Map<String, Object> result = new LinkedHashMap<>();
            result.put("status", "FAILED");
            result.put("answer", "AI 助手服务暂不可用，基础邮件功能不受影响。");
            result.put("message", ex.getMessage());
            return result;
        }
    }

    public Map<String, Object> executeAction(Map<String, Object> request) {
        if (!enabled) {
            Map<String, Object> result = new LinkedHashMap<>();
            result.put("status", "DISABLED");
            result.put("execution", "NONE");
            result.put("message", "AI Plugin is disabled.");
            return result;
        }
        try {
            @SuppressWarnings("unchecked")
            Map<String, Object> response = restTemplate.postForObject(
                    agentBaseUrl + "/plugin/v1/agent/actions/execute",
                    new HttpEntity<>(request, pluginHeaders()),
                    Map.class
            );
            if (response == null) {
                throw new BusinessException(502, "Agent 返回为空");
            }
            return response;
        } catch (RestClientException ex) {
            Map<String, Object> result = new LinkedHashMap<>();
            result.put("status", "FAILED");
            result.put("execution", "NONE");
            result.put("message", "AI 助手服务暂不可用: " + ex.getMessage());
            return result;
        }
    }

    public Map<String, Object> composeMail(Map<String, Object> request) {
        return postPlugin("/plugin/v1/writing/compose", request, restTemplate, "AI 写作服务暂不可用");
    }

    public Map<String, Object> rewriteMail(Map<String, Object> request) {
        return postPlugin("/plugin/v1/writing/rewrite", request, restTemplate, "AI 润色服务暂不可用");
    }

    public Map<String, Object> preSendCheck(Map<String, Object> request) {
        if (!enabled) {
            return Map.of("needsAttention", false, "issues", List.of(), "mode", "disabled");
        }
        try {
            @SuppressWarnings("unchecked")
            Map<String, Object> response = quickRestTemplate.postForObject(
                    agentBaseUrl + "/plugin/v1/writing/pre-send-check",
                    new HttpEntity<>(request, pluginHeaders()),
                    Map.class
            );
            return response != null ? response : Map.of("needsAttention", false, "issues", List.of(), "mode", "error-bypass");
        } catch (RestClientException ex) {
            return Map.of("needsAttention", false, "issues", List.of(), "mode", "error-bypass");
        }
    }

    public Map<String, Object> dailyBriefing(Map<String, Object> request) {
        return postPlugin("/plugin/v1/briefing/daily", request, restTemplate, "AI 简报服务暂不可用");
    }

    private Map<String, Object> postPlugin(String path, Map<String, Object> request, RestTemplate client, String errPrefix) {
        if (!enabled) {
            throw new BusinessException(400, "全局 AI 功能未开启");
        }
        try {
            @SuppressWarnings("unchecked")
            Map<String, Object> response = client.postForObject(
                    agentBaseUrl + path,
                    new HttpEntity<>(request, pluginHeaders()),
                    Map.class
            );
            if (response == null) {
                throw new BusinessException(502, "Agent 返回为空");
            }
            return response;
        } catch (RestClientException ex) {
            throw new BusinessException(502, errPrefix + ": " + ex.getMessage());
        }
    }

    private HttpHeaders pluginHeaders() {
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        headers.set("X-Plugin-Token", pluginToken);
        return headers;
    }

    private AgentTaskResponse disabledResponse(String task) {
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("message", "AI 功能未开启");
        return new AgentTaskResponse(task, "DISABLED", result);
    }
}
