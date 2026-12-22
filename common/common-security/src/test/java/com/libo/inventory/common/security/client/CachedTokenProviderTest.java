package com.libo.inventory.common.security.client;

import java.time.Duration;
import java.time.Instant;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.IntStream;

import org.junit.jupiter.api.Test;
import org.springframework.security.oauth2.core.OAuth2AccessToken;

import static org.junit.jupiter.api.Assertions.assertEquals;

class CachedTokenProviderTest {
    @Test
    void concurrentReadersRefreshExpiringTokenOnce() {
        var calls = new AtomicInteger();
        var provider = new CachedTokenProvider(() -> {
            int call = calls.incrementAndGet();
            var now = Instant.now();
            return new OAuth2AccessToken(OAuth2AccessToken.TokenType.BEARER, "token-" + call,
                    now, now.plusSeconds(call == 1 ? 5 : 300));
        }, Duration.ofSeconds(10));

        assertEquals("token-1", provider.get().getTokenValue());
        IntStream.range(0, 32).parallel().forEach(i -> assertEquals("token-2", provider.get().getTokenValue()));
        assertEquals(2, calls.get());
    }
}
