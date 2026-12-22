package com.libo.inventory.common.security.client;

import java.time.Duration;
import java.time.Instant;
import java.util.Objects;
import java.util.function.Supplier;

import org.springframework.security.oauth2.core.OAuth2AccessToken;

/** One cache per service identity and scope set. Refreshes only on demand. */
public final class CachedTokenProvider implements Supplier<OAuth2AccessToken> {
    private final Supplier<OAuth2AccessToken> source;
    private final Duration refreshAhead;
    private OAuth2AccessToken cached;

    public CachedTokenProvider(Supplier<OAuth2AccessToken> source, Duration refreshAhead) {
        this.source = Objects.requireNonNull(source);
        if (refreshAhead.isNegative()) {
            throw new IllegalArgumentException("refreshAhead must be non-negative");
        }
        this.refreshAhead = refreshAhead;
    }

    @Override
    public synchronized OAuth2AccessToken get() {
        if (cached == null || cached.getExpiresAt() == null
                || !cached.getExpiresAt().isAfter(Instant.now().plus(refreshAhead))) {
            cached = Objects.requireNonNull(source.get(), "Token source returned null");
        }
        return cached;
    }
}
