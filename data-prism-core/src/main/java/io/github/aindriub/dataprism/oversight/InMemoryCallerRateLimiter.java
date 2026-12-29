package io.github.aindriub.dataprism.oversight;

import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/** Per-instance fixed-window counter, windows aligned to the epoch. */
public final class InMemoryCallerRateLimiter implements CallerRateLimiter {

    private record Window(long index, int count) { }

    private final Map<String, Window> windows = new ConcurrentHashMap<>();

    @Override
    public boolean tryAcquire(String principalId, int limit, Duration window, Instant now) {
        return tryAcquire(principalId, limit, window, now, 1);
    }

    @Override
    public boolean tryAcquire(String principalId, int limit, Duration window, Instant now, int permits) {
        if (permits <= 0) {
            throw new IllegalArgumentException("permits must be positive");
        }
        long index = Math.floorDiv(now.toEpochMilli(), Math.max(1L, window.toMillis()));
        boolean[] admitted = {false};
        windows.compute(principalId, (k, current) -> {
            int count = current != null && current.index() == index ? current.count() : 0;
            if ((long) count + permits > limit) {
                admitted[0] = false;
                return current;
            }
            admitted[0] = true;
            return new Window(index, count + permits);
        });
        return admitted[0];
    }
}
