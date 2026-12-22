package com.libo.inventory.approval.config;

import com.libo.inventory.common.security.BearerSecurity;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.web.SecurityFilterChain;

import static org.springframework.security.authorization.AuthorityAuthorizationManager.hasAuthority;
import static org.springframework.security.authorization.AuthorityAuthorizationManager.hasRole;
import static org.springframework.security.authorization.AuthorizationManagers.allOf;

@Configuration
public class SecurityConfig {
    @Bean
    SecurityFilterChain securityFilterChain(HttpSecurity http) throws Exception {
        return BearerSecurity.withStandardScopes(http)
                .authorizeHttpRequests(auth -> auth
                        .dispatcherTypeMatchers(jakarta.servlet.DispatcherType.ERROR).permitAll()
                        .requestMatchers(HttpMethod.POST, "/api/approvals/operations/{id}/invalidate")
                        .hasAuthority("SCOPE_approval.operations.invalidate")
                        .requestMatchers(HttpMethod.GET, "/api/approvals/pending", "/api/approvals/operations/{id}",
                                "/api/approvals/{requestId}")
                        .access(allOf(hasRole("MANAGER"), hasAuthority("SCOPE_approval.access")))
                        .requestMatchers(HttpMethod.POST, "/api/approvals/{requestId}/approve",
                                "/api/approvals/{requestId}/deny", "/api/approvals/operations/resume")
                        .access(allOf(hasRole("MANAGER"), hasAuthority("SCOPE_approval.access")))
                        .anyRequest().denyAll())
                .build();
    }
}
