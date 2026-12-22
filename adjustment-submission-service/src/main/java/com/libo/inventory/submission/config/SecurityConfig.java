package com.libo.inventory.submission.config;

import com.libo.inventory.common.security.BearerSecurity;
import jakarta.servlet.http.HttpServletResponse;
import com.libo.inventory.submission.security.ApprovalAccess;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.web.SecurityFilterChain;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Collection;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.oauth2.jwt.Jwt;

@Configuration
@EnableWebSecurity
@EnableMethodSecurity
public class SecurityConfig {
    @Bean
    SecurityFilterChain securityFilterChain(HttpSecurity http) throws Exception {
        return BearerSecurity.withAuthorities(http, SecurityConfig::approvalAuthorities)
                .authorizeHttpRequests(authorize -> authorize
                        .requestMatchers(HttpMethod.GET, "/internal/adjustment-requests/{id}/operations/{op}")
                            .hasAuthority(ApprovalAccess.READ_OPERATION)
                        .requestMatchers(HttpMethod.POST, "/internal/adjustment-requests/{id}/operations/{op}/invalidate")
                            .hasAuthority(ApprovalAccess.INVALIDATE)
                        .requestMatchers(HttpMethod.GET, "/api/adjustment-requests/pending",
                                "/api/adjustment-requests/{id}/approval-snapshot")
                            .hasAuthority(ApprovalAccess.READ_PENDING)
                        .requestMatchers(HttpMethod.POST, "/api/adjustment-requests/{requestId}/approve")
                            .hasAuthority(ApprovalAccess.APPROVE)
                        .requestMatchers(HttpMethod.POST, "/api/adjustment-requests/{requestId}/reject")
                            .hasAuthority(ApprovalAccess.REJECT)
                        .requestMatchers(HttpMethod.GET, "/api/test-data/adjustment-requests").hasRole("EMPLOYEE")
                        .requestMatchers(HttpMethod.DELETE, "/api/test-data/adjustment-requests/{requestId}").hasRole("EMPLOYEE")
                        .requestMatchers(HttpMethod.GET, "/api/adjustment-requests",
                                "/api/adjustment-templates", "/api/adjustment-templates/{requestType}",
                                "/api/adjustment-requests/{requestId}", "/api/notifications",
                                "/api/notifications/unread-count",
                                "/api/stores/{storeId}/products/{productId}/inventory").hasRole("EMPLOYEE")
                        .requestMatchers(HttpMethod.POST, "/api/adjustment-requests",
                                "/api/adjustment-requests/{requestId}/cancel").hasRole("EMPLOYEE")
                        .requestMatchers(HttpMethod.PATCH, "/api/notifications/read-all",
                                "/api/notifications/{notificationId}/read").hasRole("EMPLOYEE")
                        .anyRequest().denyAll())
                .exceptionHandling(errors -> errors
                        .authenticationEntryPoint((request, response, exception) -> unauthorized(response))
                        .accessDeniedHandler((request, response, exception) -> forbidden(response)))
                .oauth2ResourceServer(resource -> resource
                        .authenticationEntryPoint((request, response, exception) -> unauthorized(response))
                        .accessDeniedHandler((request, response, exception) -> forbidden(response)))
                .build();
    }

    private static Collection<GrantedAuthority> approvalAuthorities(Jwt jwt) {
        var granted = new ArrayList<GrantedAuthority>();
        ApprovalAccess.SCOPES.stream().filter(scope -> ApprovalAccess.permits(jwt, scope))
                .map(SimpleGrantedAuthority::new).forEach(granted::add);
        for (String scope : java.util.List.of(ApprovalAccess.READ_OPERATION, ApprovalAccess.INVALIDATE)) {
            if (ApprovalAccess.service(jwt, scope)) {
                granted.add(new SimpleGrantedAuthority(scope));
            }
        }
        return granted;
    }

    private static void unauthorized(HttpServletResponse response) throws IOException {
        response.setHeader("WWW-Authenticate", "Bearer");
        writeError(response, 401, "Unauthorized", "UNAUTHORIZED");
    }

    private static void forbidden(HttpServletResponse response) throws IOException {
        writeError(response, 403, "Forbidden", "FORBIDDEN");
    }

    private static void writeError(HttpServletResponse response, int status, String title, String code)
            throws IOException {
        response.setStatus(status);
        response.setContentType("application/problem+json");
        response.setCharacterEncoding("UTF-8");
        response.getWriter().write("{\"status\":" + status + ",\"title\":\"" + title
                + "\",\"code\":\"" + code + "\"}");
    }
}
