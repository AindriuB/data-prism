package io.github.aindriub.dataprism.orchestration.batch;

import io.github.aindriub.dataprism.orchestration.catalog.RealNamesPolicy;

import java.time.Duration;
import java.util.List;
import java.util.Objects;
import java.util.OptionalInt;

/**
 * The settings of {@code get_entity_contexts} ({@code dataprism.batch.*}, bound in a later task).
 *
 * @param defaultSize      the most items of a batch in a scope no pattern names
 * @param ceiling          no size may be above it
 * @param scopeSizes       sizes by scope pattern; the first pattern that matches wins
 * @param maxResponseBytes the cap on the whole batch body; empty means the single call's response cap
 * @param deadline         the time allowed to the whole batch, from the start of its first fan-out
 */
public record BatchSettings(int defaultSize, int ceiling, List<ScopeSize> scopeSizes, OptionalInt maxResponseBytes,
                            Duration deadline) {

    public static final int DEFAULT_SIZE = 16;
    public static final int DEFAULT_CEILING = 64;
    public static final Duration DEFAULT_DEADLINE = Duration.ofSeconds(30);

    /**
     * One scope pattern, an exact scope id or a prefix with a single trailing {@code *}, and the size of the
     * scopes it matches.
     */
    public record ScopeSize(String scopePattern, int size) {

        public ScopeSize {
            Objects.requireNonNull(scopePattern, "scopePattern");
            matcher(scopePattern);
            if (size < 1) {
                throw new IllegalArgumentException("a batch scope size must be positive");
            }
        }

        private static RealNamesPolicy matcher(String pattern) {
            try {
                return new RealNamesPolicy(List.of(pattern));
            } catch (IllegalArgumentException malformed) {
                throw new IllegalArgumentException("a batch scope pattern may have one '*', only at the end, "
                        + "and must not be blank");
            }
        }
    }

    public BatchSettings {
        scopeSizes = List.copyOf(scopeSizes);
        Objects.requireNonNull(maxResponseBytes, "maxResponseBytes");
        Objects.requireNonNull(deadline, "deadline");
        if (defaultSize < 1 || ceiling < 1 || defaultSize > ceiling) {
            throw new IllegalArgumentException("batch sizes must be positive and the default at most the ceiling");
        }
        for (ScopeSize scope : scopeSizes) {
            if (scope.size() > ceiling) {
                throw new IllegalArgumentException("a batch scope size must be at most the ceiling");
            }
        }
        if (maxResponseBytes.isPresent() && maxResponseBytes.getAsInt() < 1) {
            throw new IllegalArgumentException("the batch response cap must be positive");
        }
        if (deadline.isZero() || deadline.isNegative()) {
            throw new IllegalArgumentException("the batch deadline must be positive");
        }
    }

    public static BatchSettings defaults() {
        return new BatchSettings(DEFAULT_SIZE, DEFAULT_CEILING, List.of(), OptionalInt.empty(), DEFAULT_DEADLINE);
    }

    /** The batch size of a scope. */
    public int sizeFor(String scopeId) {
        return scopeSizes.stream()
                .filter(scope -> ScopeSize.matcher(scope.scopePattern()).permits(scopeId))
                .mapToInt(ScopeSize::size)
                .findFirst()
                .orElse(defaultSize);
    }
}
