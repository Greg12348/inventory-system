package com.libo.inventory.common.http;

import io.github.resilience4j.circuitbreaker.CallNotPermittedException;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import io.github.resilience4j.circuitbreaker.CircuitBreakerConfig;
import io.github.resilience4j.circuitbreaker.CircuitBreakerRegistry;
import java.time.Duration;
import java.util.Map;
import java.util.function.Function;
import java.util.function.Supplier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestClientResponseException;

/** Opt in with EnableConfigurationProperties. Each named circuit is local to one service instance. */
@ConfigurationProperties("common.http")
public final class HttpCircuitBreakers {
    private static final Logger log = LoggerFactory.getLogger(HttpCircuitBreakers.class);
    private final CircuitBreakerRegistry registry = CircuitBreakerRegistry.ofDefaults();

    public record Settings(@DefaultValue("20") int slidingWindowSize,
                           @DefaultValue("10") int minimumNumberOfCalls,
                           @DefaultValue("50") float failureRateThreshold,
                           @DefaultValue("30s") Duration waitDurationInOpenState,
                           @DefaultValue("3") int permittedNumberOfCallsInHalfOpenState) {}

    public HttpCircuitBreakers(Map<String, Settings> circuits) {
        if (circuits != null) {
            circuits.forEach(this::register);
        }
    }

    private void register(String name, Settings settings) {
        if (settings.minimumNumberOfCalls() > settings.slidingWindowSize()) {
            throw new IllegalArgumentException("Minimum calls exceed circuit window for " + name);
        }
        var config = CircuitBreakerConfig.custom()
                .slidingWindowType(CircuitBreakerConfig.SlidingWindowType.COUNT_BASED)
                .slidingWindowSize(settings.slidingWindowSize())
                .minimumNumberOfCalls(settings.minimumNumberOfCalls())
                .failureRateThreshold(settings.failureRateThreshold())
                .waitDurationInOpenState(settings.waitDurationInOpenState())
                .permittedNumberOfCallsInHalfOpenState(settings.permittedNumberOfCallsInHalfOpenState())
                // Unrelated failures should not dilute the failure rate by counting as successes.
                .ignoreException(error -> !isDownstreamFailure(error))
                .build();
        registry.circuitBreaker(name, config).getEventPublisher().onStateTransition(event ->
                log.info("HTTP circuit {} changed state {}", name, event.getStateTransition()));
    }

    private static boolean isDownstreamFailure(Throwable error) {
        if (error instanceof RestClientResponseException response) {
            return response.getStatusCode().is5xxServerError();
        }
        return error instanceof RestClientException;
    }

    public <T> T execute(String name, Supplier<T> request, Function<RuntimeException, T> fallback) {
        var circuit = registry.find(name).orElseThrow(() ->
                new IllegalArgumentException("Unknown HTTP circuit " + name));
        try {
            return circuit.executeSupplier(request);
        } catch (CallNotPermittedException rejected) {
            return fallback.apply(rejected);
        } catch (RestClientException failure) {
            if (!isDownstreamFailure(failure)) {
                throw failure;
            }
            return fallback.apply(failure);
        }
    }
}
