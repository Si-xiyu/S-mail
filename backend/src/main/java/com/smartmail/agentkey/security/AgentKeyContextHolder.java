package com.smartmail.agentkey.security;

import com.smartmail.agentkey.service.AgentKeyContext;
import com.smartmail.common.exception.BusinessException;

/**
 * Request-scoped authenticated Agent Key. Populated by AgentKeyAuthFilter.
 */
public final class AgentKeyContextHolder {

    private static final ThreadLocal<AgentKeyContext> HOLDER = new ThreadLocal<>();

    private AgentKeyContextHolder() {
    }

    public static void set(AgentKeyContext context) {
        HOLDER.set(context);
    }

    public static AgentKeyContext get() {
        return HOLDER.get();
    }

    public static AgentKeyContext require() {
        AgentKeyContext context = HOLDER.get();
        if (context == null) {
            throw new BusinessException(401, "缺少有效的 Agent Key");
        }
        return context;
    }

    public static void clear() {
        HOLDER.remove();
    }
}
