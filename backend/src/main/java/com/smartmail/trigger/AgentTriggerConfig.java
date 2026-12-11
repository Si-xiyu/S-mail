package com.smartmail.trigger;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;

import java.util.concurrent.Executor;
import java.util.concurrent.ThreadPoolExecutor;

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
        // 队列满时由提交线程（邮件同步线程/定时线程）直接执行，避免拒绝异常
        // 从 AFTER_COMMIT 回调冒泡，把已经提交的邮件同步改判为失败。
        executor.setRejectedExecutionHandler(new ThreadPoolExecutor.CallerRunsPolicy());
        executor.setWaitForTasksToCompleteOnShutdown(false);
        executor.initialize();
        return executor;
    }
}
