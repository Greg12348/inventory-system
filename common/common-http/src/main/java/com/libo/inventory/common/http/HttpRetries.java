package com.libo.inventory.common.http;

import io.github.resilience4j.core.IntervalFunction;
import io.github.resilience4j.retry.RetryConfig;
import io.github.resilience4j.retry.RetryRegistry;
import java.net.SocketException;
import java.net.http.HttpConnectTimeoutException;
import java.time.Duration;
import java.util.HashMap;
import java.util.Map;
import java.util.function.Supplier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClientResponseException;

/** Opt in per idempotent HTTP operation. Keep credentials and circuit accounting outside the supplier. */
@ConfigurationProperties("common.http")
public final class HttpRetries {
    private static final Logger log = LoggerFactory.getLogger(HttpRetries.class);
    private final RetryRegistry registry = RetryRegistry.ofDefaults();
    private final Map<String, RetryLimiter> budgets = new HashMap<>();

    public record Settings(@DefaultValue("3") int maxAttempts,
                           @DefaultValue("200ms") Duration initialDelay,
                           @DefaultValue("2") double multiplier,
                           @DefaultValue("0.2") double jitter,
                           Integer retryLimitPerSecond) {}

    public HttpRetries(Map<String, Settings> retries) {
        if (retries != null) {
            retries.forEach(this::register);
        }
    }

    private void register(String name, Settings settings) {
        if (settings.retryLimitPerSecond() != null) {
            budgets.put(name, new RetryLimiter(settings.retryLimitPerSecond()));
        }
        var intervals = IntervalFunction.ofExponentialRandomBackoff(
                settings.initialDelay().toMillis(), settings.multiplier(), settings.jitter());
        var config = RetryConfig.custom()
                .maxAttempts(settings.maxAttempts())
                .intervalFunction(intervals)
                .retryOnException(HttpRetries::retryable)
                .build();
        registry.retry(name, config).getEventPublisher().onRetry(event ->
                log.warn("HTTP retry scheduled operation={} retry={} delayMs={} cause={}", name,
                        event.getNumberOfRetryAttempts(), event.getWaitInterval().toMillis(),
                        event.getLastThrowable().getClass().getSimpleName()));
    }

    private static boolean retryable(Throwable failure) {
        if (Thread.currentThread().isInterrupted()) {
            return false;
        }
        if (failure instanceof RestClientResponseException response) {
            return switch (response.getStatusCode().value()) {
                case 502, 503, 504 -> true;
                default -> false;
            };
        }
        if (failure instanceof ResourceAccessException) {
            for (var cause = failure.getCause(); cause != null; cause = cause.getCause()) {
                if (cause instanceof HttpConnectTimeoutException || cause instanceof SocketException) {
                    return true;
                }
            }
        }
        return false;
    }

    public <T> T execute(String name, Supplier<T> request) {
        var retry = registry.find(name)
                .orElseThrow(() -> new IllegalArgumentException("Unknown HTTP retry policy " + name));
        var budget = budgets.get(name);
        if (budget == null) {
            return retry.executeSupplier(request);
        }
        var context = retry.<T>context();
        while (true) {
            T result;
            try {
                result = request.get();
            } catch (RuntimeException failure) {
                // Resilience4j throws on terminal failures and waits before eligible retries.
                context.onRuntimeError(failure);
                if (!budget.tryAcquire()) {
                    throw failure;
                }
                continue;
            }
            context.onComplete();
            return result;
        }
    }
}
