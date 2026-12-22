package com.libo.inventory.submission.security;

import org.junit.jupiter.api.extension.AfterEachCallback;
import org.junit.jupiter.api.extension.BeforeEachCallback;
import org.junit.jupiter.api.extension.ExtensionContext;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;

import java.time.Instant;
import java.util.List;

/** 为独立Service/MVC测试建立请求身份；这些测试不负责密码学验签。 */
public class EmployeeSecurityExtension implements BeforeEachCallback, AfterEachCallback {
    public static Jwt managerToken() {
        return managerToken(ApprovalAccess.READ_PENDING);
    }

    public static Jwt managerToken(String scope) {
        return Jwt.withTokenValue("delegated").header("alg", "RS256").subject("2001")
                .issuedAt(Instant.now()).expiresAt(Instant.now().plusSeconds(120))
                .claim("roles", List.of("MANAGER")).claim("storeIds", List.of(1L, 3L))
                .claim("client_id", "approval-service")
                .claim("act", java.util.Map.of("sub", "approval-service"))
                .claim("scope", List.of(scope)).build();
    }

    public static void loginManager() {
        loginManager(ApprovalAccess.READ_PENDING);
    }

    public static void loginManager(String scope) {
        SecurityContextHolder.getContext().setAuthentication(new JwtAuthenticationToken(managerToken(scope),
                List.of(new SimpleGrantedAuthority(scope))));
    }

    public static void login(long employeeId) {
        var now = Instant.now();
        var jwt = Jwt.withTokenValue("test-only").header("alg", "RS256")
                .subject(Long.toString(employeeId)).issuedAt(now).expiresAt(now.plusSeconds(900))
                .claim("roles", List.of("EMPLOYEE")).claim("storeIds", List.of(1L, 2L)).build();
        SecurityContextHolder.getContext().setAuthentication(new JwtAuthenticationToken(jwt,
                List.of(new SimpleGrantedAuthority("ROLE_EMPLOYEE"))));
    }

    @Override
    public void beforeEach(ExtensionContext context) { login(1001); }

    @Override
    public void afterEach(ExtensionContext context) { SecurityContextHolder.clearContext(); }
}
