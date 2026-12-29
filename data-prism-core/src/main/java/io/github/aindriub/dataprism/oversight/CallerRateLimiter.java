package io.github.aindriub.dataprism.oversight;

import java.time.Duration;
import java.time.Instant;

/** Per-caller request counter. Any {@link RuntimeException} means "unavailable"; callers fail closed. */
public interface CallerRateLimiter {

    /** @return whether this call is within the limit. A refused acquire is not counted. */
    boolean tryAcquire(String principalId, int limit, Duration window, Instant now);

    /**
     * Takes {@code permits} together or none. An implementation that does not override this cannot count
     * several in one step, so more than one is refused rather than charged as one.
     *
     * @throws IllegalArgumentException if {@code permits} is zero or negative
     */
    default boolean tryAcquire(String principalId, int limit, Duration window, Instant now, int permits) {
        if (permits <= 0) {
            throw new IllegalArgumentException("permits must be positive");
        }
        return permits == 1 && tryAcquire(principalId, limit, window, now);
    }
}
