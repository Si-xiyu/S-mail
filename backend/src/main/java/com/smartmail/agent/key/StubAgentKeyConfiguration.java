package com.smartmail.agent.key;

import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * 默认不启用替身。开发环境通过 smartmail.agent-keys.stub.enabled 打开；
 * A03.2 合入真实 AgentKeyAuthorizer 后关闭替身即可。
 */
@Configuration
@EnableConfigurationProperties(StubAgentKeyProperties.class)
@ConditionalOnProperty(prefix = "smartmail.agent-keys.stub", name = "enabled", havingValue = "true")
public class StubAgentKeyConfiguration {

    @Bean
    @ConditionalOnMissingBean(AgentKeyAuthorizer.class)
    AgentKeyAuthorizer stubAgentKeyAuthorizer(StubAgentKeyProperties properties) {
        return new StubAgentKeyAuthorizer(properties.getKeys().stream()
                .map(StubAgentKeyAuthorizer.KeySpec::from)
                .toList());
    }
}
