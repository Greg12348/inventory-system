package com.libo.inventory.submission.security;

import org.springframework.security.oauth2.core.OAuth2Error;
import org.springframework.security.oauth2.core.OAuth2TokenValidator;
import org.springframework.security.oauth2.core.OAuth2TokenValidatorResult;
import org.springframework.security.oauth2.jwt.Jwt;

/** 除标准校验外，要求明确的到期时间、正确受众和可映射的员工身份。 */
public class EmployeeTokenValidator implements OAuth2TokenValidator<Jwt> {
    private final String audience;

    public EmployeeTokenValidator(String audience) {
        this.audience = audience;
    }

    @Override
    public OAuth2TokenValidatorResult validate(Jwt token) {
        try {
            if (token.getExpiresAt() == null || token.getAudience() == null
                    || !token.getAudience().contains(audience)) {
                throw new IllegalArgumentException("缺少有效期或目标受众不匹配");
            }
            if (!ApprovalAccess.service(token, ApprovalAccess.READ_OPERATION)
                    && !ApprovalAccess.service(token, ApprovalAccess.INVALIDATE)) {
                CurrentEmployee.fromJwt(token);
            }
            return OAuth2TokenValidatorResult.success();
        } catch (RuntimeException exception) {
            return OAuth2TokenValidatorResult.failure(new OAuth2Error("invalid_token", "Token身份或受众无效", null));
        }
    }
}
