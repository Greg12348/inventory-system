package com.libo.inventory.common.security.client;

import org.springframework.security.oauth2.client.endpoint.RestClientTokenExchangeTokenResponseClient;
import org.springframework.security.oauth2.client.endpoint.TokenExchangeGrantRequest;
import org.springframework.security.oauth2.client.registration.ClientRegistration;
import org.springframework.security.oauth2.core.AuthorizationGrantType;
import org.springframework.security.oauth2.core.ClientAuthenticationMethod;
import org.springframework.security.oauth2.core.OAuth2AccessToken;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.util.Assert;

/** Exchanges a user's access token for one audience. Delegated tokens are never shared across calls. */
public final class TokenExchangeClient {
    private final ClientRegistration registration;
    private final RestClientTokenExchangeTokenResponseClient client = new RestClientTokenExchangeTokenResponseClient();

    public TokenExchangeClient(String tokenUri, String clientId, String secret, String audience) {
        Assert.hasText(audience, "Token exchange requires an audience");
        registration = ClientRegistration.withRegistrationId(clientId)
                .clientId(clientId).clientSecret(secret)
                .clientAuthenticationMethod(ClientAuthenticationMethod.CLIENT_SECRET_BASIC)
                .authorizationGrantType(AuthorizationGrantType.TOKEN_EXCHANGE)
                .tokenUri(tokenUri).build();
        client.setParametersCustomizer(parameters -> {
            parameters.set("audience", audience);
            parameters.set("subject_token_type", "urn:ietf:params:oauth:token-type:access_token");
        });
    }

    public OAuth2AccessToken exchange(Jwt subject, String scope) {
        Assert.hasText(scope, "Token exchange requires a scope");
        var scoped = ClientRegistration.withClientRegistration(registration).scope(scope).build();
        var request = new TokenExchangeGrantRequest(scoped, subject, null);
        return client.getTokenResponse(request).getAccessToken();
    }
}
