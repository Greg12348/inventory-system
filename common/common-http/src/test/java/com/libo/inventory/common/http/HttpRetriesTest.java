package com.libo.inventory.common.http;

import java.net.ConnectException;
import java.net.http.HttpConnectTimeoutException;
import java.net.http.HttpTimeoutException;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.boot.context.properties.source.MapConfigurationPropertySource;
import org.springframework.http.HttpStatus;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.HttpServerErrorException;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClientException;

import static org.junit.jupiter.api.Assertions.*;

class HttpRetriesTest {
    private final HttpRetries retries = new Binder(new MapConfigurationPropertySource(
            Map.of("common.http.retries.lookup.initial-delay", "10ms")))
            .bind("common.http", HttpRetries.class).get();

    @Test
    void retriesConnectionFailuresAndTransientGatewayResponses() {
        checkAttempts(new ResourceAccessException("connection", new ConnectException()), 3);
        checkAttempts(new ResourceAccessException("connection", new HttpConnectTimeoutException("timeout")), 3);
        for (var status : new HttpStatus[]{HttpStatus.BAD_GATEWAY, HttpStatus.SERVICE_UNAVAILABLE,
                HttpStatus.GATEWAY_TIMEOUT}) {
            checkAttempts(new HttpServerErrorException(status), 3);
        }
    }

    @Test
    void skipsClientErrorsReadTimeoutsAndInvalidResponses() {
        for (var status : new HttpStatus[]{HttpStatus.BAD_REQUEST, HttpStatus.UNAUTHORIZED,
                HttpStatus.FORBIDDEN, HttpStatus.NOT_FOUND}) {
            checkAttempts(new HttpClientErrorException(status), 1);
        }
        checkAttempts(new HttpServerErrorException(HttpStatus.INTERNAL_SERVER_ERROR), 1);
        checkAttempts(new ResourceAccessException("read", new HttpTimeoutException("timeout")), 1);
        checkAttempts(new RestClientException("empty response"), 1);
    }

    private void checkAttempts(RuntimeException failure, int expected) {
        var calls = new AtomicInteger();
        var actual = assertThrows(RuntimeException.class, () -> retries.execute("lookup", () -> {
            calls.incrementAndGet();
            throw failure;
        }));
        assertSame(failure, actual);
        assertEquals(expected, calls.get());
    }
}
