package com.libo.inventory.approval.security;

import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.util.Base64;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.junit.jupiter.api.Assertions.*;

class ServiceTokensTest {
    private HttpServer server;
    private String uri;
    private final List<String> requests = new CopyOnWriteArrayList<>();

    @BeforeEach
    void start() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/token", exchange -> {
            try (exchange) {
                var auth = exchange.getRequestHeaders().getFirst("Authorization");
                var form = new String(exchange.getRequestBody().readAllBytes(), UTF_8);
                requests.add(auth + " " + form);
                var response = """
                        {"access_token":"test-%d","token_type":"Bearer","expires_in":300}
                        """.formatted(requests.size()).getBytes(UTF_8);
                exchange.getResponseHeaders().set("Content-Type", "application/json");
                exchange.sendResponseHeaders(200, response.length);
                exchange.getResponseBody().write(response);
            }
        });
        server.start();
        uri = "http://127.0.0.1:" + server.getAddress().getPort() + "/token";
    }

    @AfterEach
    void stop() {
        server.stop(0);
    }

    @Test
    void onlyReadTokensAreCachedAndEachIdentityUsesItsOwnScope() {
        var tokens = new ServiceTokens(uri, "reader", "admin");
        var read = tokens.read();
        assertEquals("test-2", tokens.invalidate().getTokenValue());
        assertEquals("test-3", tokens.invalidate().getTokenValue());
        assertSame(read, tokens.read());
        assertEquals(3, requests.size());
        checkRequest(0, "approval-service:reader", "submission.operations.read");
        checkRequest(1, "approval-invalidator:admin", "submission.operations.invalidate");
        checkRequest(2, "approval-invalidator:admin", "submission.operations.invalidate");
    }

    private void checkRequest(int index, String credentials, String scope) {
        String[] parts = requests.get(index).split(" ", 3);
        assertEquals("Basic", parts[0]);
        assertEquals(credentials, new String(Base64.getDecoder().decode(parts[1]), UTF_8));
        var fields = List.of(parts[2].split("&"));
        assertTrue(fields.contains("grant_type=client_credentials"));
        assertTrue(fields.contains("scope=" + scope));
    }

    @Test
    void disabledInvalidationAndTokenEndpointErrorsRetainTheirHttpStatus() {
        var tokens = new ServiceTokens(uri.replace("/token", "/missing"), "reader", "");
        assertEquals(HttpStatus.SERVICE_UNAVAILABLE,
                assertThrows(ResponseStatusException.class, tokens::invalidate).getStatusCode());
        assertTrue(requests.isEmpty());
        assertEquals(HttpStatus.BAD_GATEWAY,
                assertThrows(ResponseStatusException.class, tokens::read).getStatusCode());
    }
}
