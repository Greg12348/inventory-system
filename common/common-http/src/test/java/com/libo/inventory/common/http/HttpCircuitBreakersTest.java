package com.libo.inventory.common.http;

import io.github.resilience4j.circuitbreaker.CallNotPermittedException;
import java.time.Duration;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.boot.context.properties.source.MapConfigurationPropertySource;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.http.HttpStatus;

import static org.junit.jupiter.api.Assertions.*;

class HttpCircuitBreakersTest {
    @Test
    void opensAtFiftyPercentAfterTenCallsAndIgnoresClientErrors() {
        var source = new MapConfigurationPropertySource(Map.of(
                "common.http.circuits.inventory-query.sliding-window-size", "20"));
        var circuits = new Binder(source).bind("common.http", HttpCircuitBreakers.class).get();
        for (int i = 0; i < 5; i++) {
            assertEquals("offline", circuits.execute("inventory-query", () -> {
                throw new ResourceAccessException("timeout");
            }, ex -> "offline"));
        }
        for (var status : new HttpStatus[]{HttpStatus.BAD_REQUEST, HttpStatus.UNAUTHORIZED,
                HttpStatus.FORBIDDEN, HttpStatus.NOT_FOUND}) {
            assertThrows(HttpClientErrorException.class, () -> circuits.execute("inventory-query",
                    () -> { throw new HttpClientErrorException(status); }, ex -> "offline"));
        }
        for (int i = 0; i < 5; i++) {
            assertEquals("ok", circuits.execute("inventory-query", () -> "ok", ex -> "offline"));
        }
        assertEquals("open", circuits.execute("inventory-query", () -> fail("must not call Inventory"), ex -> {
            assertInstanceOf(CallNotPermittedException.class, ex);
            return "open";
        }));
    }

    @Test
    void successfulProbesResetTheWindowAndOtherCircuitsStayIndependent() throws Exception {
        var settings = new HttpCircuitBreakers.Settings(2, 2, 50, Duration.ofMillis(10), 3);
        var circuits = new HttpCircuitBreakers(Map.of("a", settings, "b", settings));
        for (int i = 0; i < 2; i++) {
            circuits.execute("a", () -> { throw new ResourceAccessException("offline"); }, ex -> "fallback");
        }
        assertEquals("ok", circuits.execute("b", () -> "ok", ex -> "fallback"));
        Thread.sleep(50);
        for (int i = 0; i < 4; i++) {
            assertEquals("ok", circuits.execute("a", () -> "ok", ex -> "fallback"));
        }
    }
}
