package com.libo.inventory.auth.config;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationRunner;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.oauth2.core.AuthorizationGrantType;
import org.springframework.security.oauth2.core.ClientAuthenticationMethod;
import org.springframework.security.oauth2.core.oidc.OidcScopes;
import org.springframework.security.oauth2.server.authorization.client.RegisteredClient;
import org.springframework.security.oauth2.server.authorization.client.RegisteredClientRepository;
import org.springframework.security.oauth2.server.authorization.settings.ClientSettings;
import org.springframework.security.oauth2.server.authorization.settings.TokenSettings;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Duration;
import java.util.List;

@Configuration
@Profile("dev | test")
public class DevAccounts {
    // Existing dev databases already have auth_bootstrap version 1.
    @Bean
    ApplicationRunner registerSubmission(JdbcTemplate jdbc, TransactionTemplate tx, PasswordEncoder encoder,
            @Value("${auth.clients.submission.secret:}") String secret) {
        return args -> {
            if (secret.isBlank()) {
                return;
            }
            tx.executeWithoutResult(status -> {
                var hashes = jdbc.queryForList(
                        "SELECT client_secret_hash FROM service_clients WHERE client_id='submission-service'",
                        String.class);
                if (!hashes.isEmpty()) {
                    if (!encoder.matches(secret, hashes.getFirst())) {
                        throw new IllegalStateException("Submission client secret does not match registration");
                    }
                    return;
                }
                jdbc.update("""
                        INSERT INTO service_clients(client_id, client_secret_hash, display_name, enabled)
                        VALUES ('submission-service', ?, 'Submission Service', TRUE)
                        """, encoder.encode(secret));
                jdbc.update("""
                        INSERT INTO service_client_scopes(service_client_id, scope)
                        SELECT id, 'inventory.read' FROM service_clients WHERE client_id='submission-service'
                        """);
            });
        };
    }

    @Bean
    ApplicationRunner initializeAccounts(JdbcTemplate jdbc, TransactionTemplate tx, PasswordEncoder encoder,
            RegisteredClientRepository clients, JwtProperties properties,
            @Value("${auth.clients.approval.secret}") String secret) {
        return args -> tx.executeWithoutResult(status -> {
            if (!jdbc.queryForList("SELECT version_id FROM auth_bootstrap WHERE version_id=1").isEmpty()) {
                return;
            }
            jdbc.update("INSERT INTO auth_bootstrap (version_id) VALUES (1)");
            if (jdbc.queryForObject("SELECT COUNT(*) FROM employee_accounts", Long.class) == 0) {
                for (int id : List.of(1001, 1002, 2001, 2002)) {
                    String role = id < 2000 ? "EMPLOYEE" : "MANAGER";
                    jdbc.update("""
                            INSERT INTO employee_accounts (employee_id, username, role_name, store_id, password_hash)
                            VALUES (?, ?, ?, ?, ?)
                            """, id, role.toLowerCase(java.util.Locale.ROOT) + id, role, id == 2002 ? 2 : 1,
                            encoder.encode("TestOnly123!"));
                }
            }
            if (clients.findByClientId("inventory-postman") == null) {
                clients.save(postman(properties));
            }
            if (jdbc.queryForList("SELECT id FROM service_clients WHERE client_id='approval-service'").isEmpty()) {
                if (secret.isBlank()) {
                    throw new IllegalArgumentException("APPROVAL_CLIENT_SECRET is required for initial registration");
                }
                jdbc.update("""
                        INSERT INTO service_clients (client_id, client_secret_hash, display_name, enabled)
                        VALUES ('approval-service', ?, 'Approval Service', TRUE)
                        """, encoder.encode(secret));
                for (String scope : List.of("submission.pending.read", "submission.approve", "submission.reject",
                        "submission.operations.read")) {
                    jdbc.update("""
                            INSERT INTO service_client_scopes (service_client_id, scope)
                            SELECT id, ? FROM service_clients WHERE client_id='approval-service'
                            """, scope);
                }
            }
        });
    }

    private RegisteredClient postman(JwtProperties properties) {
        return RegisteredClient.withId("inventory-postman")
                .clientId("inventory-postman")
                .clientName("Inventory Postman development client")
                .clientAuthenticationMethod(ClientAuthenticationMethod.NONE)
                .authorizationGrantType(AuthorizationGrantType.AUTHORIZATION_CODE)
                .redirectUri("https://oauth.pstmn.io/v1/callback")
                .redirectUri("https://oauth.pstmn.io/v1/browser-callback")
                .redirectUri("http://127.0.0.1:18086/callback")
                .scope(OidcScopes.OPENID).scope(OidcScopes.PROFILE).scope("submission.access")
                .scope("approval.access")
                .clientSettings(ClientSettings.builder().requireProofKey(true)
                        .requireAuthorizationConsent(false).build())
                .tokenSettings(TokenSettings.builder()
                        .accessTokenTimeToLive(Duration.ofSeconds(properties.ttlSeconds())).build())
                .build();
    }
}
