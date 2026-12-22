package com.libo.inventory.auth.config;

import com.libo.inventory.auth.enums.EmployeeRole;
import com.libo.inventory.auth.model.EmployeeAccount;
import org.springframework.security.oauth2.core.OAuth2AuthenticationException;
import org.springframework.security.oauth2.server.authorization.authentication.OAuth2TokenExchangeAuthenticationToken;
import org.springframework.security.oauth2.server.authorization.token.JwtEncodingContext;

import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

final class UserDelegation {
    private static final String ACCESS_TOKEN = "urn:ietf:params:oauth:token-type:access_token";

    private UserDelegation() {}

    // Spring has authenticated the client and loaded the active subject token from its authorization store.
    static void customize(JwtEncodingContext context, EmployeeAccount account, String submissionAudience) {
        OAuth2TokenExchangeAuthenticationToken request = context.getAuthorizationGrant();
        var client = context.getRegisteredClient();
        boolean inventory = "submission-service".equals(client.getClientId());
        if ((!inventory && !"approval-service".equals(client.getClientId())) || request.getActorToken() != null
                || !ACCESS_TOKEN.equals(request.getSubjectTokenType())
                || !ACCESS_TOKEN.equals(request.getRequestedTokenType())) {
            throw new OAuth2AuthenticationException("invalid_request");
        }
        String audience = inventory ? "inventory-service" : submissionAudience;
        if (!request.getAudiences().equals(Set.of(audience)) || !request.getResources().isEmpty()) {
            throw new OAuth2AuthenticationException("invalid_target");
        }
        var allowed = inventory ? Set.of("inventory.read")
                : Set.of("submission.pending.read", "submission.approve", "submission.reject");
        if (request.getScopes().size() != 1 || !allowed.containsAll(request.getScopes())
                || !client.getScopes().containsAll(request.getScopes())) {
            throw new OAuth2AuthenticationException("invalid_scope");
        }

        var source = context.getAuthorization().getAccessToken();
        var claims = source.getClaims();
        var expires = source.getToken().getExpiresAt();
        EmployeeRole requiredRole = inventory ? EmployeeRole.EMPLOYEE : EmployeeRole.MANAGER;
        if (account.getRole() != requiredRole || claims == null || claims.containsKey("act")
                || !List.of(inventory ? submissionAudience : "approval-service").equals(claims.get("aud"))
                || !source.getToken().getScopes().contains(inventory ? "submission.access" : "approval.access")
                || !account.getEmployeeId().toString().equals(claims.get("sub"))
                || !List.of(requiredRole.name()).equals(claims.get("roles"))
                || !(claims.get("storeIds") instanceof List<?> stores) || stores.size() != 1
                || !(stores.getFirst() instanceof Number store)
                || !account.getStoreId().toString().equals(store.toString())
                || expires == null || !expires.isAfter(Instant.now())) {
            throw new OAuth2AuthenticationException("invalid_grant");
        }
        var limit = context.getClaims().build().getExpiresAt();
        context.getClaims().audience(new ArrayList<>(List.of(audience)))
                .expiresAt(expires.isBefore(limit) ? expires : limit)
                .claim("client_id", client.getClientId())
                .claim("act", new HashMap<>(Map.of("sub", client.getClientId())));
    }
}
