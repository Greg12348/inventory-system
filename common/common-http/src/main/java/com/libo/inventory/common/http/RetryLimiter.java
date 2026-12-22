package com.libo.inventory.common.http;

import java.util.ArrayDeque;
import java.util.concurrent.TimeUnit;

/** One rolling retry budget per operation per JVM service instance. */
final class RetryLimiter {
    private final int limit;
    private final ArrayDeque<Long> attempts = new ArrayDeque<>();

    RetryLimiter(int limit) {
        if (limit <= 0) {
            throw new IllegalArgumentException("Retry limit must be positive");
        }
        this.limit = limit;
    }

    synchronized boolean tryAcquire() {
        long now = System.nanoTime();
        while (!attempts.isEmpty() && now - attempts.getFirst() >= TimeUnit.SECONDS.toNanos(1)) {
            attempts.removeFirst();
        }
        if (attempts.size() >= limit) {
            return false;
        }
        attempts.addLast(now);
        return true;
    }
}
