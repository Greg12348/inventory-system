package com.libo.inventory.auth.config;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.oauth2.server.authorization.client.RegisteredClientRepository;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.security.authentication.TestingAuthenticationToken;
import org.springframework.security.oauth2.core.OAuth2AccessToken;
import org.springframework.security.oauth2.jose.jws.SignatureAlgorithm;
import org.springframework.security.oauth2.jwt.JwsHeader;
import org.springframework.security.oauth2.jwt.JwtClaimsSet;
import org.springframework.security.oauth2.server.authorization.OAuth2Authorization;
import org.springframework.security.oauth2.server.authorization.OAuth2AuthorizationService;
import org.springframework.security.oauth2.server.authorization.OAuth2TokenType;
import org.springframework.security.oauth2.server.authorization.token.JwtEncodingContext;
import org.springframework.security.oauth2.server.authorization.token.OAuth2TokenCustomizer;
import java.time.Instant;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.oauth2.core.AuthorizationGrantType;
import org.springframework.security.oauth2.core.ClientAuthenticationMethod;

import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest
@ActiveProfiles("test")
@Transactional
class OAuth2ServerConfigTest {
    @Autowired RegisteredClientRepository repository;
    @Autowired UserDetailsService users;
    @Autowired JdbcTemplate jdbc;
    @Autowired OAuth2AuthorizationService authorizations;
    @Autowired OAuth2TokenCustomizer<JwtEncodingContext> customizer;

    @Test
    void readsManagerClaimsBackFromJdbcForExchange() {
        var client = repository.findByClientId("inventory-postman");
        var scopes = Set.of("approval.access");
        var context = JwtEncodingContext.with(JwsHeader.with(SignatureAlgorithm.RS256), JwtClaimsSet.builder())
                .registeredClient(client).tokenType(OAuth2TokenType.ACCESS_TOKEN)
                .principal(new TestingAuthenticationToken("manager2001", null))
                .authorizationGrantType(AuthorizationGrantType.AUTHORIZATION_CODE).authorizedScopes(scopes).build();
        customizer.customize(context);
        var now = Instant.now();
        var token = new OAuth2AccessToken(OAuth2AccessToken.TokenType.BEARER, "test-token",
                now, now.plusSeconds(900), scopes);
        var authorization = OAuth2Authorization.withRegisteredClient(client).principalName("manager2001")
                .authorizationGrantType(AuthorizationGrantType.AUTHORIZATION_CODE).authorizedScopes(scopes)
                .token(token, metadata -> metadata.put(OAuth2Authorization.Token.CLAIMS_METADATA_NAME,
                        new java.util.HashMap<>(context.getClaims().build().getClaims()))).build();
        authorizations.save(authorization);
        var claims = authorizations.findByToken("test-token", OAuth2TokenType.ACCESS_TOKEN).getAccessToken().getClaims();
        assertEquals(List.of(1L), claims.get("storeIds"));
        assertEquals(List.of("MANAGER"), claims.get("roles"));
        assertEquals(List.of("approval-service"), claims.get("aud"));
    }

    @Test
    void publicClientRequiresPkceAndDoesNotEnablePasswordOrServiceGrants() {
        var client = repository.findByClientId("inventory-postman");
        assertNotNull(client);
        assertTrue(client.getClientSettings().isRequireProofKey());
        assertEquals(java.util.Set.of(AuthorizationGrantType.AUTHORIZATION_CODE),
                client.getAuthorizationGrantTypes());
        assertEquals(java.util.Set.of(ClientAuthenticationMethod.NONE), client.getClientAuthenticationMethods());
        assertTrue(client.getRedirectUris().contains("http://127.0.0.1:18086/callback"));
        assertEquals(900, client.getTokenSettings().getAccessTokenTimeToLive().toSeconds());
    }

    @Test
    void submissionCanOnlyExchangeForInventoryRead() {
        var client = repository.findByClientId("submission-service");
        assertNotNull(client);
        assertEquals(Set.of(AuthorizationGrantType.TOKEN_EXCHANGE), client.getAuthorizationGrantTypes());
        assertEquals(Set.of("inventory.read"), client.getScopes());
    }

    @Test
    void approvalUsesBasicAndOnlySubmissionDecisionScopes() {
        var encoder = new BCryptPasswordEncoder();
        var client = repository.findByClientId("approval-service");
        assertNotNull(client);
        assertEquals(java.util.Set.of(ClientAuthenticationMethod.CLIENT_SECRET_BASIC),
                client.getClientAuthenticationMethods());
        assertEquals(java.util.Set.of(AuthorizationGrantType.TOKEN_EXCHANGE, AuthorizationGrantType.CLIENT_CREDENTIALS),
                client.getAuthorizationGrantTypes());
        assertEquals(java.util.Set.of("submission.pending.read", "submission.approve", "submission.reject",
                "submission.operations.read"),
                client.getScopes());
        assertEquals(120, client.getTokenSettings().getAccessTokenTimeToLive().toSeconds());
        assertTrue(encoder.matches("test-only-secret", client.getClientSecret()));
        assertFalse(encoder.matches("wrong-secret", client.getClientSecret()));
        jdbc.update("DELETE FROM service_client_scopes WHERE scope='submission.approve'");
        assertFalse(repository.findById("approval-service").getScopes().contains("submission.approve"));
        jdbc.update("UPDATE service_clients SET enabled=FALSE WHERE client_id='approval-service'");
        assertNull(repository.findByClientId("approval-service"));
    }

    @Test
    void disabledUserCannotLogIn() {
        jdbc.update("UPDATE employee_accounts SET enabled=FALSE WHERE username='manager2001'");
        assertThrows(org.springframework.security.core.userdetails.UsernameNotFoundException.class,
                () -> users.loadUserByUsername("manager2001"));
    }

    @Test
    void existingTestAccountsWorkWithSpringUserDetailsService() {
        var encoder = new BCryptPasswordEncoder();
        for (String name : java.util.List.of("employee1001", "employee1002", "manager2001", "manager2002")) {
            var user = users.loadUserByUsername(name);
            assertTrue(encoder.matches("TestOnly123!", user.getPassword()));
            String role = name.startsWith("manager") ? "ROLE_MANAGER" : "ROLE_EMPLOYEE";
            assertTrue(user.getAuthorities().stream().anyMatch(authority -> role.equals(authority.getAuthority())));
        }
    }
}
