package com.smartmail.common.config;

import com.smartmail.agentkey.security.AgentKeyAuthFilter;
import com.smartmail.common.security.AuthTokenFilter;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter;

@Configuration
@EnableWebSecurity
public class SecurityConfig {
    @Bean
    SecurityFilterChain securityFilterChain(HttpSecurity http, AuthTokenFilter authTokenFilter,
                                              ObjectProvider<AgentKeyAuthFilter> agentKeyAuthFilter) throws Exception {
        http.csrf(AbstractHttpConfigurer::disable)
                .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .authorizeHttpRequests(auth -> auth.anyRequest().permitAll())
                .addFilterBefore(authTokenFilter, UsernamePasswordAuthenticationFilter.class);
        AgentKeyAuthFilter keyFilter = agentKeyAuthFilter.getIfAvailable();
        if (keyFilter != null) {
            http.addFilterAfter(keyFilter, AuthTokenFilter.class);
        }
        return http.build();
    }

    /**
     * The filter is used explicitly in the security chain. Disable the servlet-container
     * auto-registration so its ordering has a single, explicit source.
     */
    @Bean
    FilterRegistrationBean<AgentKeyAuthFilter> agentKeyAuthFilterRegistration(
            ObjectProvider<AgentKeyAuthFilter> keyFilter) {
        AgentKeyAuthFilter filter = keyFilter.getIfAvailable();
        FilterRegistrationBean<AgentKeyAuthFilter> registration = filter == null
                ? new FilterRegistrationBean<>() : new FilterRegistrationBean<>(filter);
        registration.setEnabled(false);
        return registration;
    }

    @Bean
    PasswordEncoder passwordEncoder() {
        return new BCryptPasswordEncoder();
    }
}
