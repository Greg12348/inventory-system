package com.libo.inventory.auth.config;

import org.apache.catalina.connector.Connector;
import org.apache.coyote.http11.Http11NioProtocol;
import org.apache.tomcat.util.net.SSLHostConfig;
import org.apache.tomcat.util.net.SSLHostConfigCertificate;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.tomcat.servlet.TomcatServletWebServerFactory;
import org.springframework.boot.web.server.WebServerFactoryCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.Map;

@Configuration
@Profile("dev")
@ConditionalOnProperty(name = "auth.kafka.enabled", havingValue = "true")
public class KafkaClients {
    public static final String PRODUCER = "approval-kafka-producer";
    public static final String CONSUMER = "aggregation-kafka-consumer";
    public static final String DLT = "aggregation-kafka-dlt";
    public static final String AGGREGATE = "aggregation-kafka-producer";
    public static final Map<String, String> SCOPES = Map.of(
            PRODUCER, "kafka.adjustment.write", CONSUMER, "kafka.adjustment.read",
            DLT, "kafka.adjustment.dlt.write", AGGREGATE, "kafka.adjustment.aggregated.write");

    @Bean
    WebServerFactoryCustomizer<TomcatServletWebServerFactory> kafkaHttps(
            @Value("${auth.kafka.keystore}") String file,
            @Value("${auth.kafka.password}") String password,
            @Value("${auth.kafka.port:8445}") int port) {
        return factory -> {
            var protocol = new Http11NioProtocol();
            protocol.setSSLEnabled(true);
            var connector = new Connector(protocol);
            connector.setPort(port);
            connector.setScheme("https");
            connector.setSecure(true);
            var host = new SSLHostConfig();
            var certificate = new SSLHostConfigCertificate(host, SSLHostConfigCertificate.Type.RSA);
            certificate.setCertificateKeystoreFile(file);
            certificate.setCertificateKeystoreType("PKCS12");
            certificate.setCertificateKeystorePassword(password);
            host.addCertificate(certificate);
            connector.addSslHostConfig(host);
            factory.addAdditionalConnectors(connector);
        };
    }

    // Separate from the one-time employee bootstrap so existing dev databases can upgrade.
    @Bean
    ApplicationRunner registerKafkaClients(JdbcTemplate jdbc, TransactionTemplate tx, PasswordEncoder encoder,
            @Value("${auth.kafka.producer-secret}") String producer,
            @Value("${auth.kafka.consumer-secret}") String consumer,
            @Value("${auth.kafka.dlt-secret}") String dlt,
            @Value("${auth.kafka.aggregate-secret:}") String aggregate) {
        return args -> tx.executeWithoutResult(status -> {
            var credentials = new java.util.HashMap<>(Map.of(PRODUCER, producer, CONSUMER, consumer, DLT, dlt));
            if (!aggregate.isBlank()) {
                credentials.put(AGGREGATE, aggregate);
            }
            if (credentials.values().stream().anyMatch(value -> value.length() < 32)
                    || credentials.values().stream().distinct().count() != credentials.size()) {
                throw new IllegalArgumentException("Kafka clients need distinct high-entropy credentials");
            }
            credentials.forEach((id, secret) -> {
                var hashes = jdbc.queryForList("SELECT client_secret_hash FROM service_clients WHERE client_id=?",
                        String.class, id);
                if (hashes.isEmpty()) {
                    jdbc.update("INSERT INTO service_clients(client_id,client_secret_hash,display_name,enabled) VALUES(?,?,?,TRUE)",
                            id, encoder.encode(secret), id);
                    jdbc.update("""
                            INSERT INTO service_client_scopes(service_client_id,scope)
                            SELECT id,? FROM service_clients WHERE client_id=?
                            """, SCOPES.get(id), id);
                } else if (!encoder.matches(secret, hashes.getFirst())) {
                    throw new IllegalStateException("Configured secret differs from registered client " + id);
                }
            });
        });
    }
}
