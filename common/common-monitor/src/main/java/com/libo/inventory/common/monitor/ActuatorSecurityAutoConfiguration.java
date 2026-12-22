package com.libo.inventory.common.monitor;

import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.boot.security.autoconfigure.actuate.web.servlet.ManagementWebSecurityAutoConfiguration;
import org.springframework.boot.security.autoconfigure.web.servlet.ServletWebSecurityAutoConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.core.annotation.Order;
import org.springframework.core.env.Environment;
import org.springframework.http.HttpMethod;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.web.SecurityFilterChain;

// Preserve Boot's fallback security for services without a business filter chain.
@AutoConfiguration(after = {ManagementWebSecurityAutoConfiguration.class, ServletWebSecurityAutoConfiguration.class})
@ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
public class ActuatorSecurityAutoConfiguration {
    @Bean
    @Order(0)
    SecurityFilterChain monitoringFilterChain(HttpSecurity http, Environment environment) throws Exception {
        return http
                .securityMatcher(request -> request.getLocalPort() ==
                        environment.getProperty("local.management.port", Integer.class, -1)
                        && request.getLocalPort() != environment.getProperty("local.server.port", Integer.class, -1))
                .authorizeHttpRequests(auth -> auth
                        .requestMatchers(HttpMethod.GET, "/actuator/health", "/actuator/health/liveness",
                                "/actuator/health/readiness", "/actuator/info", "/actuator/metrics",
                                "/actuator/metrics/{name}", "/actuator/prometheus").permitAll()
                        .anyRequest().denyAll())
                .build();
    }
}
