package com.libo.inventory.common.security.client;

import org.springframework.security.oauth2.client.endpoint.OAuth2ClientCredentialsGrantRequest;
import org.springframework.security.oauth2.client.endpoint.RestClientClientCredentialsTokenResponseClient;
import org.springframework.security.oauth2.client.registration.ClientRegistration;
import org.springframework.security.oauth2.core.AuthorizationGrantType;
import org.springframework.security.oauth2.core.ClientAuthenticationMethod;
import org.springframework.security.oauth2.core.OAuth2AccessToken;

/** One service identity and scope set. Each call requests a fresh access token. */
public final class ClientCredentialsTokenClient {
    private final RestClientClientCredentialsTokenResponseClient client =
            new RestClientClientCredentialsTokenResponseClient();
    private final ClientRegistration registration;

    public ClientCredentialsTokenClient(String tokenUri, String clientId, String secret, String... scopes) {
        registration = ClientRegistration.withRegistrationId(clientId)
                .clientId(clientId).clientSecret(secret)
                .clientAuthenticationMethod(ClientAuthenticationMethod.CLIENT_SECRET_BASIC)
                .authorizationGrantType(AuthorizationGrantType.CLIENT_CREDENTIALS)
                .scope(scopes).tokenUri(tokenUri).build();
    }

    public OAuth2AccessToken requestToken() {
        return client.getTokenResponse(new OAuth2ClientCredentialsGrantRequest(registration)).getAccessToken();
    }
}
