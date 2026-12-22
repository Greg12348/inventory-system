package com.libo.inventory.submission.security;

import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;

import java.time.Instant;
import java.util.Collection;
import java.util.Map;
import java.util.Set;

public final class ApprovalAccess {
    public static final String READ_PENDING = "submission.pending.read";
    public static final String APPROVE = "submission.approve";
    public static final String REJECT = "submission.reject";
    public static final Set<String> SCOPES = Set.of(READ_PENDING, APPROVE, REJECT);
    private static final String CLIENT = "approval-service";

    private ApprovalAccess() {}

    public static boolean permits(Jwt jwt, String scope) {
        return CLIENT.equals(jwt.getClaims().get("client_id"))
                && Map.of("sub", CLIENT).equals(jwt.getClaims().get("act"))
                && jwt.getExpiresAt() != null && jwt.getExpiresAt().isAfter(Instant.now())
                && jwt.getClaims().get("scope") instanceof Collection<?> scopes
                && scopes.size() == 1 && scopes.contains(scope)
                && java.util.List.of("MANAGER").equals(jwt.getClaims().get("roles"));
    }

    public static final String READ_OPERATION = "submission.operations.read";
    public static final String INVALIDATE = "submission.operations.invalidate";

    public static boolean service(Jwt jwt, String scope) {
        String client = READ_OPERATION.equals(scope) ? CLIENT : "approval-invalidator";
        return (READ_OPERATION.equals(scope) || INVALIDATE.equals(scope))
                && client.equals(jwt.getSubject()) && client.equals(jwt.getClaimAsString("client_id"))
                && "client_credentials".equals(jwt.getClaims().get("grant_type"))
                && !jwt.hasClaim("act") && !jwt.hasClaim("roles") && !jwt.hasClaim("storeIds")
                && jwt.getExpiresAt() != null && jwt.getExpiresAt().isAfter(Instant.now())
                && jwt.getClaims().get("scope") instanceof Collection<?> scopes
                && scopes.size() == 1 && scopes.contains(scope);
    }

    public static long managerId() {
        var token = (JwtAuthenticationToken) SecurityContextHolder.getContext().getAuthentication();
        return CurrentEmployee.fromJwt(token.getToken()).userId();
    }

    public static Set<Long> pendingStores(Long requested) {
        return authorizedStores(READ_PENDING, requested);
    }

    public static Set<Long> authorizedStores(String scope, Long requested) {
        var authentication = SecurityContextHolder.getContext().getAuthentication();
        if (!(authentication instanceof JwtAuthenticationToken token) || !token.isAuthenticated()
                || !permits(token.getToken(), scope)) {
            throw new AccessDeniedException("需要审批服务委托权限");
        }
        var stores = CurrentEmployee.fromJwt(token.getToken()).storeIds();
        if (requested == null) {
            return stores;
        }
        if (!stores.contains(requested)) {
            throw new AccessDeniedException("不能访问其他门店");
        }
        return Set.of(requested);
    }
}
