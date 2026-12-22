package com.libo.inventory.auth.repository.impl;

import com.libo.inventory.auth.config.KafkaClients;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.oauth2.core.AuthorizationGrantType;
import org.springframework.security.oauth2.core.ClientAuthenticationMethod;
import org.springframework.security.oauth2.server.authorization.client.JdbcRegisteredClientRepository;
import org.springframework.security.oauth2.server.authorization.client.RegisteredClient;
import org.springframework.security.oauth2.server.authorization.client.RegisteredClientRepository;
import org.springframework.security.oauth2.server.authorization.settings.TokenSettings;
import org.springframework.stereotype.Repository;

import java.time.Duration;

@Repository
@Profile("dev | test")
public class AuthClientRepository implements RegisteredClientRepository {
    private final JdbcTemplate jdbc;
    private final JdbcRegisteredClientRepository publicClients;
    private final Duration kafkaLifetime;

    public AuthClientRepository(JdbcTemplate jdbc, @Value("${auth.kafka.ttl-seconds:900}") int ttlSeconds) {
        if (ttlSeconds < 30 || ttlSeconds > 900) {
            throw new IllegalArgumentException("Kafka token lifetime must be between 30 and 900 seconds");
        }
        this.kafkaLifetime = Duration.ofSeconds(ttlSeconds);
        this.jdbc = jdbc;
        this.publicClients = new JdbcRegisteredClientRepository(jdbc);
    }

    @Override
    public void save(RegisteredClient client) {
        if (!"inventory-postman".equals(client.getClientId())) {
            throw new IllegalArgumentException("Service registrations belong in service_clients");
        }
        publicClients.save(client);
    }

    @Override
    public RegisteredClient findById(String id) {
        return service(id) ? registration(id) : publicClients.findById(id);
    }

    @Override
    public RegisteredClient findByClientId(String clientId) {
        return service(clientId) ? registration(clientId) : publicClients.findByClientId(clientId);
    }

    private boolean service(String id) {
        return KafkaClients.SCOPES.containsKey(id)
                || java.util.Set.of("approval-service", "approval-admin", "approval-invalidator", "submission-service").contains(id);
    }

    private RegisteredClient registration(String id) {
        return jdbc.query("""
                SELECT c.client_secret_hash, c.display_name, s.scope
                FROM service_clients c JOIN service_client_scopes s ON s.service_client_id = c.id
                WHERE c.client_id = ? AND c.enabled = TRUE
                """, rs -> {
            if (!rs.next()) {
                return null;
            }
            var client = RegisteredClient.withId(id)
                    .clientId(id).clientName(rs.getString("display_name"))
                    .clientSecret(rs.getString("client_secret_hash"))
                    .clientAuthenticationMethod(ClientAuthenticationMethod.CLIENT_SECRET_BASIC)
                    .authorizationGrantType("submission-service".equals(id)
                            ? AuthorizationGrantType.TOKEN_EXCHANGE : AuthorizationGrantType.CLIENT_CREDENTIALS)
                    .tokenSettings(TokenSettings.builder().accessTokenTimeToLive(
                            KafkaClients.SCOPES.containsKey(id) ? kafkaLifetime : Duration.ofMinutes(2)).build());
            if ("approval-service".equals(id)) {
                client.authorizationGrantType(AuthorizationGrantType.TOKEN_EXCHANGE);
            }
            do {
                client.scope(rs.getString("scope"));
            } while (rs.next());
            return client.build();
        }, id);
    }
}
