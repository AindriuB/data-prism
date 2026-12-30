package io.github.aindriub.dataprism.orchestration.bulk;

import java.time.Duration;
import java.util.Objects;

/**
 * The settings of {@code follow_bulk} ({@code dataprism.bulk.*}).
 *
 * @param maxLinks          the most links one call follows
 * @param maxExceptionLinks the most drill-in links one answer holds
 * @param deadline          the time allowed to the whole call, from the first link that reads; it bounds the
 *                          reads that are running as well as the starts
 */
public record BulkSettings(int maxLinks, int maxExceptionLinks, Duration deadline) {

    public static final int DEFAULT_MAX_LINKS = 100;
    public static final int DEFAULT_MAX_EXCEPTION_LINKS = 20;
    public static final Duration DEFAULT_DEADLINE = Duration.ofSeconds(30);

    public BulkSettings {
        Objects.requireNonNull(deadline, "deadline");
        if (maxLinks < 1 || maxExceptionLinks < 1 || maxExceptionLinks > maxLinks) {
            throw new IllegalArgumentException(
                    "bulk limits must be positive and max-exception-links at most max-links");
        }
        if (deadline.isZero() || deadline.isNegative()) {
            throw new IllegalArgumentException("the bulk deadline must be positive");
        }
    }

    public static BulkSettings defaults() {
        return new BulkSettings(DEFAULT_MAX_LINKS, DEFAULT_MAX_EXCEPTION_LINKS, DEFAULT_DEADLINE);
    }
}
