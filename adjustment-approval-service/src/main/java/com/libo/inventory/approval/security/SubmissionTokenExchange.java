package com.libo.inventory.approval.security;

import com.libo.inventory.common.security.client.TokenExchangeClient;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.security.oauth2.core.OAuth2AccessToken;
import org.springframework.security.oauth2.core.OAuth2AuthorizationException;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestClientException;
import org.springframework.web.server.ResponseStatusException;

@Service
public class SubmissionTokenExchange {
    // TODO: 为 Approval → Auth 的令牌请求增加熔断，覆盖此处的 Token Exchange 和 ServiceTokens 的 Client Credentials。
    public enum Operation {
        PENDING("submission.pending.read"), APPROVE("submission.approve"), DENY("submission.reject");

        private final String scope;

        Operation(String scope) {
            this.scope = scope;
        }
    }

    private final TokenExchangeClient client;

    public SubmissionTokenExchange(@Value("${approval.oauth2.client-secret}") String secret,
                                   @Value("${approval.oauth2.token-uri}") String tokenUri,
                                   @Value("${approval.oauth2.audience}") String audience) {
        client = new TokenExchangeClient(tokenUri, "approval-service", secret, audience);
    }

    public OAuth2AccessToken exchange(Jwt manager, Operation operation) {
        try {
            return client.exchange(manager, operation.scope);
        } catch (OAuth2AuthorizationException ex) {
            if ("invalid_grant".equals(ex.getError().getErrorCode())
                    || "invalid_scope".equals(ex.getError().getErrorCode())) {
                throw new ResponseStatusException(HttpStatus.FORBIDDEN);
            }
            throw new ResponseStatusException(HttpStatus.BAD_GATEWAY, "Token exchange failed");
        } catch (RestClientException ex) {
            throw new ResponseStatusException(HttpStatus.BAD_GATEWAY, "Authorization server unavailable");
        }
    }
}
