package com.libo.inventory.common.http;

import com.libo.inventory.common.exception.RateLimitExceededException;
import java.util.ArrayDeque;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.TimeUnit;
import java.util.function.LongSupplier;
import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties("common.http")
public final class HttpRateLimiters {
    private final Map<String, Window> windows = new HashMap<>();

    public record Settings(int apiPerSecond, int userPerMinute, boolean apiManagedByGateway) {
        public Settings {
            if (apiPerSecond <= 0 || userPerMinute <= 0) {
                throw new IllegalArgumentException("Both HTTP rate limits must be positive");
            }
        }
    }

    public HttpRateLimiters(Map<String, Settings> rateLimits) {
        if (rateLimits != null) {
            rateLimits.forEach((name, settings) -> windows.put(name, new Window(settings, System::nanoTime)));
        }
    }

    public void acquire(String operation, String userId) {
        Window window = windows.get(operation);
        if (window == null) {
            throw new IllegalArgumentException("Unknown HTTP rate limit " + operation);
        }
        window.acquire(Objects.requireNonNull(userId));
    }

    // Keep the employee window even when the gateway owns the aggregate quota.
    static final class Window {
        private record Call(long time, String user) {}
        private final Settings settings;
        private final LongSupplier clock;
        private final ArrayDeque<Call> second = new ArrayDeque<>();
        private final ArrayDeque<Call> minute = new ArrayDeque<>();
        private final Map<String, Integer> counts = new HashMap<>();

        Window(Settings settings, LongSupplier clock) {
            this.settings = settings;
            this.clock = clock;
        }

        synchronized void acquire(String user) {
            long now = clock.getAsLong();
            while (!second.isEmpty() && now - second.getFirst().time() >= TimeUnit.SECONDS.toNanos(1)) {
                second.removeFirst();
            }
            while (!minute.isEmpty() && now - minute.getFirst().time() >= TimeUnit.MINUTES.toNanos(1)) {
                counts.computeIfPresent(minute.removeFirst().user(), (key, n) -> n == 1 ? null : n - 1);
            }
            if ((!settings.apiManagedByGateway() && second.size() >= settings.apiPerSecond())
                    || counts.getOrDefault(user, 0) >= settings.userPerMinute()) {
                throw new RateLimitExceededException();
            }
            Call call = new Call(now, user);
            if (!settings.apiManagedByGateway()) {
                second.addLast(call);
            }
            minute.addLast(call);
            counts.merge(user, 1, Integer::sum);
        }
    }
}
