package com.libo.inventory.approval.security;

import com.libo.inventory.common.security.client.CachedTokenProvider;
import com.libo.inventory.common.security.client.ClientCredentialsTokenClient;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.security.oauth2.core.OAuth2AccessToken;
import org.springframework.security.oauth2.core.OAuth2AuthorizationException;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

import java.time.Duration;

@Component
public class ServiceTokens {
    private final CachedTokenProvider reader;
    private final ClientCredentialsTokenClient invalidator;

    public ServiceTokens(@Value("${approval.oauth2.token-uri}") String uri,
                         @Value("${approval.oauth2.client-secret}") String secret,
                         @Value("${APPROVAL_INVALIDATOR_SECRET:}") String adminSecret) {
        var readClient = new ClientCredentialsTokenClient(uri, "approval-service", secret, "submission.operations.read");
        reader = new CachedTokenProvider(() -> request(readClient), Duration.ofSeconds(10));
        invalidator = adminSecret.isBlank() ? null :
                new ClientCredentialsTokenClient(uri, "approval-invalidator", adminSecret,
                        "submission.operations.invalidate");
    }

    public OAuth2AccessToken read() {
        return reader.get();
    }

    public OAuth2AccessToken invalidate() {
        if (invalidator == null) {
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "Invalidation disabled");
        }
        return request(invalidator);
    }

    private static OAuth2AccessToken request(ClientCredentialsTokenClient client) {
        try {
            return client.requestToken();
        } catch (OAuth2AuthorizationException | org.springframework.web.client.RestClientException ex) {
            throw new ResponseStatusException(HttpStatus.BAD_GATEWAY, "Service authorization failed");
        }
    }
}
