package com.libo.inventory.common.monitor;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.annotation.Order;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.web.SecurityFilterChain;

import static org.junit.jupiter.api.Assertions.*;

class ActuatorSecurityTest {
    @Configuration
    @EnableAutoConfiguration
    static class App {}

    @Configuration
    static class BusinessSecurity {
        @Bean
        @Order(1)
        SecurityFilterChain business(HttpSecurity http) throws Exception {
            return http.authorizeHttpRequests(auth -> auth.anyRequest().denyAll()).build();
        }
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void onlyManagementReadsAreAnonymous(boolean customSecurity) throws Exception {
        var app = new SpringApplication(App.class);
        if (customSecurity) app.addPrimarySources(java.util.List.of(BusinessSecurity.class));
        var args = new java.util.ArrayList<>(java.util.List.of("--spring.config.import=classpath:inventory/actuator.properties",
                "--spring.application.name=test", "--server.port=0", "--management.server.port=0"));
        // Exercise the real exposure list as well as an accidentally exposed sensitive endpoint.
        if (customSecurity) args.add("--management.endpoints.web.exposure.include=health,info,metrics,prometheus,env");
        try (var context = app.run(args.toArray(String[]::new));
             var client = HttpClient.newHttpClient()) {
            var env = context.getEnvironment();
            String monitor = env.getRequiredProperty("local.management.port");
            String business = env.getRequiredProperty("local.server.port");
            assertNotEquals(business, monitor);
            for (String path : java.util.List.of("health", "health/liveness", "health/readiness",
                    "info", "metrics", "metrics/jvm.memory.used")) {
                assertEquals(200, status(client, monitor, path), path);
            }
            assertEquals(403, status(client, monitor, "env"));
            assertEquals(403, status(client, monitor, "health/diskSpace"));
            assertEquals(customSecurity ? 403 : 401, status(client, business, "metrics"));
            assertEquals(customSecurity ? 403 : 401, status(client, business, "prometheus"));
            var uri = URI.create("http://localhost:" + monitor + "/actuator/prometheus");
            var scrape = client.send(HttpRequest.newBuilder(uri).build(), HttpResponse.BodyHandlers.ofString());
            assertEquals(200, scrape.statusCode());
            assertTrue(scrape.body().lines().anyMatch(line -> line.startsWith("jvm_memory_used_bytes{")
                    && line.contains("application=\"test\"")));
        }
    }

    private int status(HttpClient client, String port, String path) throws Exception {
        var uri = URI.create("http://localhost:" + port + "/actuator/" + path);
        return client.send(HttpRequest.newBuilder(uri).build(), HttpResponse.BodyHandlers.discarding()).statusCode();
    }
}
