package com.libo.inventory.submission.security;

import com.libo.inventory.common.security.identity.UserIdentity;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.AuthenticationCredentialsNotFoundException;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;

/** 员工角色、本人和门店的业务权限检查。 */
public final class CurrentEmployee {
    private CurrentEmployee() { }

    public static Jwt currentJwt() {
        var authentication = SecurityContextHolder.getContext().getAuthentication();
        if (!(authentication instanceof JwtAuthenticationToken token) || !token.isAuthenticated()) {
            throw new AuthenticationCredentialsNotFoundException("需要有效的员工登录身份");
        }
        return token.getToken();
    }

    public static UserIdentity require() {
        UserIdentity employee = fromJwt(currentJwt());
        if (!employee.hasRole("EMPLOYEE")) {
            throw new AccessDeniedException("仅员工可访问");
        }
        return employee;
    }

    public static Long id() {
        return require().userId();
    }

    public static void requireSelf(Long employeeId) {
        if (!id().equals(employeeId)) {
            throw new AccessDeniedException("不能操作其他员工的数据");
        }
    }

    public static void requireStore(Long storeId) {
        if (!require().hasStore(storeId)) {
            throw new AccessDeniedException("不能访问其他门店");
        }
    }

    public static UserIdentity fromJwt(Jwt jwt) {
        return UserIdentity.fromJwt(jwt);
    }
}
