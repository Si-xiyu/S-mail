package com.smartmail.agent.key;

/**
 * 每把 Agent API Key 的发信规则。签发 Key 时选定，审批执行前会再次读取。
 */
public enum SendPolicy {
    /** 禁止发信：Agent 调用发信接口直接拒绝。 */
    FORBIDDEN,
    /** 逐封审批：先持久化待审批请求，用户批准后才提交。 */
    APPROVAL_REQUIRED,
    /** 允许直接发信：Core 校验后立即提交。 */
    DIRECT;

    public static SendPolicy parse(String value) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException("发信权限不能为空");
        }
        String normalized = value.trim().toUpperCase(java.util.Locale.ROOT);
        for (SendPolicy policy : values()) {
            if (policy.name().equals(normalized)) {
                return policy;
            }
        }
        throw new IllegalArgumentException("未知发信权限: " + value);
    }
}
