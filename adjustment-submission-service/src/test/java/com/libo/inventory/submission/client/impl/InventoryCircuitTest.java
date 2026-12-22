package com.libo.inventory.submission.client.impl;

import com.libo.inventory.common.http.HttpCircuitBreakers;
import com.libo.inventory.common.http.HttpRetries;
import com.libo.inventory.submission.exception.InventoryQueryException;
import com.libo.inventory.submission.security.EmployeeSecurityExtension;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.http.HttpStatus;

import static org.junit.jupiter.api.Assertions.*;

@ExtendWith(EmployeeSecurityExtension.class)
class InventoryCircuitTest {
    @Test
    void onlyInventoryFailuresOpenTheCircuitAndOpenSkipsBothRequests() throws IOException {
        var authCalls = new AtomicInteger();
        var inventoryCalls = new AtomicInteger();
        var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/token", request -> {
            if (authCalls.incrementAndGet() <= 2) {
                reply(request, 503, "{\"error\":\"temporarily_unavailable\"}");
            } else {
                reply(request, 200, """
                        {"access_token":"delegated","token_type":"Bearer","expires_in":120}
                        """);
            }
        });
        server.createContext("/api/stores/1/products/101", request -> {
            int call = inventoryCalls.incrementAndGet();
            reply(request, call <= 2 ? 404 : 500, "{}");
        });
        server.start();
        try {
            String url = "http://127.0.0.1:" + server.getAddress().getPort();
            var client = client(url);
            for (int i = 1; i <= 7; i++) {
                var error = assertThrows(InventoryQueryException.class, () -> client.getProductById(1L, 101L));
                assertEquals(i == 3 || i == 4 ? HttpStatus.NOT_FOUND : HttpStatus.SERVICE_UNAVAILABLE,
                        error.getStatus());
            }
            assertEquals(6, authCalls.get());
            assertEquals(4, inventoryCalls.get());
        } finally {
            server.stop(0);
        }
    }

    private InventoryClientImpl client(String url) {
        var settings = new HttpCircuitBreakers.Settings(2, 2, 50, Duration.ofSeconds(30), 3);
        var retry = new HttpRetries.Settings(3, Duration.ofMillis(10), 2, 0.2, 20);
        return new InventoryClientImpl(url, url + "/token", "test-only",
                new HttpCircuitBreakers(Map.of("inventory-query", settings)),
                new HttpRetries(Map.of("inventory-query", retry)));
    }

    @Test
    void oneTokenAndOneCircuitOutcomePerQueryEvenWhenRetried() throws IOException {
        var authCalls = new AtomicInteger();
        var inventoryCalls = new AtomicInteger();
        var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/token", request -> {
            authCalls.incrementAndGet();
            reply(request, 200, """
                    {"access_token":"delegated","token_type":"Bearer","expires_in":120}
                    """);
        });
        server.createContext("/api/stores/1/products/101", request -> {
            int call = inventoryCalls.incrementAndGet();
            if (call == 3) {
                reply(request, 200, "{\"quantityOnHand\":42}");
            } else {
                reply(request, 503, "{}");
            }
        });
        server.start();
        try {
            var client = client("http://127.0.0.1:" + server.getAddress().getPort());
            assertEquals(42, client.getProductById(1L, 101L).getQuantityOnHand());
            assertEquals(1, authCalls.get());
            assertEquals(3, inventoryCalls.get());
            // A second query exhausts retries. One success and one failure now open the circuit.
            for (int i = 0; i < 2; i++) {
                var error = assertThrows(InventoryQueryException.class, () -> client.getProductById(1L, 101L));
                assertEquals(HttpStatus.SERVICE_UNAVAILABLE, error.getStatus());
                assertEquals(2, authCalls.get());
                assertEquals(6, inventoryCalls.get());
            }
        } finally {
            server.stop(0);
        }
    }

    @Test
    void retryBudgetRunsOutBeforeMaxAttempts() throws IOException {
        var calls = new AtomicInteger();
        var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/token", request -> reply(request, 200, """
                {"access_token":"delegated","token_type":"Bearer","expires_in":120}
                """));
        server.createContext("/api/stores/1/products/101", request -> {
            calls.incrementAndGet();
            reply(request, 503, "{}");
        });
        server.start();
        try {
            String url = "http://127.0.0.1:" + server.getAddress().getPort();
            var retries = new HttpRetries(Map.of("inventory-query",
                    new HttpRetries.Settings(3, Duration.ofMillis(10), 2, 0.2, 1)));
            var circuits = new HttpCircuitBreakers(Map.of("inventory-query",
                    new HttpCircuitBreakers.Settings(2, 2, 50, Duration.ofSeconds(30), 3)));
            var client = new InventoryClientImpl(url, url + "/token", "test-only", circuits, retries);
            var error = assertThrows(InventoryQueryException.class, () -> client.getProductById(1L, 101L));
            assertEquals(2, calls.get());
            assertEquals(HttpStatus.SERVICE_UNAVAILABLE, error.getStatus());
            assertEquals("INVENTORY_SERVICE_UNAVAILABLE", error.getCode());
            assertInstanceOf(org.springframework.web.client.HttpServerErrorException.ServiceUnavailable.class,
                    error.getCause());
        } finally {
            server.stop(0);
        }
    }

    private void reply(HttpExchange request, int status, String payload) throws IOException {
        try (request) {
            request.getRequestBody().readAllBytes();
            byte[] bytes = payload.getBytes(StandardCharsets.UTF_8);
            request.getResponseHeaders().set("Content-Type", "application/json");
            request.sendResponseHeaders(status, bytes.length);
            request.getResponseBody().write(bytes);
        }
    }
}
