package com.libo.inventory.config;

import com.libo.inventory.common.security.BearerSecurity;
import com.libo.inventory.common.security.identity.UserIdentity;
import java.util.List;
import java.util.Map;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.security.authorization.AuthorizationDecision;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.security.web.SecurityFilterChain;

@Configuration
public class InventorySecurity {
    @Bean
    SecurityFilterChain inventoryFilterChain(HttpSecurity http) throws Exception {
        return BearerSecurity.withStandardScopes(http)
                .authorizeHttpRequests(auth -> auth
                        .dispatcherTypeMatchers(jakarta.servlet.DispatcherType.ERROR).permitAll()
                        .requestMatchers(HttpMethod.GET, "/api/stores/{storeId}/products/{productId}")
                        .access((authentication, context) -> new AuthorizationDecision(
                                authentication.get() instanceof JwtAuthenticationToken token
                                && canRead(token, context.getVariables().get("storeId"))))
                        .anyRequest().denyAll())
                .build();
    }

    private static boolean canRead(JwtAuthenticationToken token, String storeId) {
        var jwt = token.getToken();
        if (!token.isAuthenticated() || jwt.getExpiresAt() == null
                || !"submission-service".equals(jwt.getClaims().get("client_id"))
                || !Map.of("sub", "submission-service").equals(jwt.getClaims().get("act"))
                || !List.of("EMPLOYEE").equals(jwt.getClaims().get("roles"))
                || !List.of("inventory.read").equals(jwt.getClaims().get("scope"))) {
            return false;
        }
        try {
            return UserIdentity.fromJwt(jwt).hasStore(Long.valueOf(storeId));
        } catch (IllegalArgumentException invalidClaims) {
            return false;
        }
    }
}
