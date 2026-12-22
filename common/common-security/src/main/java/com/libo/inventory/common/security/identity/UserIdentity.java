package com.libo.inventory.common.security.identity;

import org.springframework.security.oauth2.jwt.Jwt;

import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** Reads claims from an already authenticated user JWT, never a service credential. */
public record UserIdentity(Long userId, Set<String> roles, Set<Long> storeIds) {
    private static final String STORES = "storeIds";

    public UserIdentity {
        roles = Set.copyOf(roles);
        storeIds = Set.copyOf(storeIds);
    }

    public boolean hasRole(String role) {
        return roles.contains(role);
    }

    public boolean hasStore(Long storeId) {
        return storeIds.contains(storeId);
    }

    public static Long userIdFrom(Jwt jwt) {
        return positiveId(jwt.getSubject());
    }

    /** Check the raw list before deduplication for endpoints requiring one numeric store. */
    public static long singleNumericStoreId(Jwt jwt) {
        if (jwt.getClaims().get(STORES) instanceof List<?> stores && stores.size() == 1
                && stores.getFirst() instanceof Number id) {
            return positiveId(id);
        }
        throw new IllegalArgumentException("需要唯一的数字门店 ID");
    }

    public static UserIdentity fromJwt(Jwt jwt) {
        Long userId = userIdFrom(jwt);
        if (!(jwt.getClaims().get("roles") instanceof Collection<?> roles) || roles.isEmpty()
                || !(jwt.getClaims().get(STORES) instanceof Collection<?> stores) || stores.isEmpty()) {
            throw new IllegalArgumentException("缺少有效的角色或门店");
        }
        var roleSet = new HashSet<String>();
        for (Object role : roles) {
            if (!(role instanceof String name) || name.isBlank()) {
                throw new IllegalArgumentException("角色格式不正确");
            }
            roleSet.add(name);
        }
        var storeSet = new HashSet<Long>();
        for (Object store : stores) {
            storeSet.add(positiveId(store));
        }
        return new UserIdentity(userId, roleSet, storeSet);
    }

    private static Long positiveId(Object value) {
        if (value == null || !value.toString().matches("[1-9][0-9]*")) {
            throw new IllegalArgumentException("身份ID必须为正整数");
        }
        return Long.valueOf(value.toString());
    }
}
