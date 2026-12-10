package com.smartmail.trigger;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;

import java.util.concurrent.Executor;

/**
 * 触发执行线程池。收信 hook 与定时 hook 都在这里异步执行，避免阻塞邮件同步事务，
 * 同时把并发限制在有界范围内，防止外部 Agent 的慢 Webhook 拖垮 Core。
 */
@Configuration
public class AgentTriggerConfig {

    @Bean(name = "agentTriggerExecutor", destroyMethod = "shutdown")
    public Executor agentTriggerExecutor() {
        ThreadPoolTaskExecutor executor = new ThreadPoolTaskExecutor();
        executor.setCorePoolSize(2);
        executor.setMaxPoolSize(4);
        executor.setQueueCapacity(100);
        executor.setThreadNamePrefix("agent-trigger-");
        executor.setWaitForTasksToCompleteOnShutdown(false);
        executor.initialize();
        return executor;
    }
}
