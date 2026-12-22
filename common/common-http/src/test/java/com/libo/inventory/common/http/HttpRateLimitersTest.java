package com.libo.inventory.common.http;

import com.libo.inventory.common.exception.RateLimitExceededException;
import java.util.concurrent.atomic.AtomicLong;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class HttpRateLimitersTest {
    @Test
    void rejectsWithoutChargingEitherWindowAndExpiresAtBoundary() {
        var time = new AtomicLong();
        var window = new HttpRateLimiters.Window(new HttpRateLimiters.Settings(2, 1, false), time::get);
        window.acquire("A");
        assertThrows(RateLimitExceededException.class, () -> window.acquire("A"));
        window.acquire("B");
        assertThrows(RateLimitExceededException.class, () -> window.acquire("C"));
        time.set(1_000_000_000L);
        window.acquire("C");
        assertThrows(RateLimitExceededException.class, () -> window.acquire("A"));
        time.set(60_000_000_000L);
        window.acquire("A");
        assertThrows(RateLimitExceededException.class, () -> window.acquire("C"));
    }

    @Test
    void concurrentUsersShareApiCapacity() {
        var window = new HttpRateLimiters.Window(new HttpRateLimiters.Settings(100, 30, false), () -> 0L);
        long accepted = IntStream.range(0, 1000).parallel().filter(i -> {
            try {
                window.acquire(Integer.toString(i));
                return true;
            } catch (RateLimitExceededException denied) {
                return false;
            }
        }).count();
        assertEquals(100, accepted);
    }

    @Test
    void gatewayOwnsOnlyTheApiQuota() {
        var window = new HttpRateLimiters.Window(new HttpRateLimiters.Settings(1, 1, true), () -> 0L);
        window.acquire("A");
        window.acquire("B");
        assertThrows(RateLimitExceededException.class, () -> window.acquire("A"));
    }
}
