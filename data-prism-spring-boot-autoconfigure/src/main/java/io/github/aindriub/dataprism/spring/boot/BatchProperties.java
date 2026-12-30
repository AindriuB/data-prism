package io.github.aindriub.dataprism.spring.boot;

import io.github.aindriub.dataprism.core.limits.RequestLimits;
import io.github.aindriub.dataprism.orchestration.batch.BatchSettings;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.OptionalInt;

/**
 * {@code dataprism.batch.*}: the limits of {@code get_entity_contexts}. A refusal names the property, never the
 * value. Every key is bound as text, so that a value that cannot be read refuses with the same code.
 */
public class BatchProperties {
    static final String CODE = "INVALID_BATCH_SETTING";

    /** A longer deadline cannot be counted in nanoseconds, and every call would then fail. */
    private static final Duration LONGEST_DEADLINE = Duration.ofDays(365);

    /** Most items of a batch in a scope that no scope-sizes pattern names. Positive and at most ceiling. */
    private String defaultSize = "16";
    /** No batch size may be above this. Positive. */
    private String ceiling = "64";
    /** Batch sizes by scope, each {@code <scope pattern>=<size>}; the first pattern that matches wins. */
    private List<String> scopeSizes = new ArrayList<>();
    /** Largest body of a whole batch, at least dataprism.limits.max-response-size, which it is when unset. */
    private String maxResponseSize;
    /** Time allowed to a whole batch. Unset: PT30S, or per-source-timeout if longer. */
    private String deadline;

    public String getDefaultSize() {
        return defaultSize;
    }

    public void setDefaultSize(String v) {
        defaultSize = v;
    }

    public String getCeiling() {
        return ceiling;
    }

    public void setCeiling(String v) {
        ceiling = v;
    }

    public List<String> getScopeSizes() {
        return scopeSizes;
    }

    public void setScopeSizes(List<String> v) {
        scopeSizes = v == null ? new ArrayList<>() : new ArrayList<>(v);
    }

    public String getMaxResponseSize() {
        return maxResponseSize;
    }

    public void setMaxResponseSize(String v) {
        maxResponseSize = v;
    }

    public String getDeadline() {
        return deadline;
    }

    public void setDeadline(String v) {
        deadline = v;
    }

    /**
     * The validated settings.
     *
     * @throws DataPrismConfigurationException {@code INVALID_BATCH_SETTING}, naming the first offending property
     */
    BatchSettings toBatchSettings(RequestLimits limits) {
        int most = positive("dataprism.batch.ceiling", ceiling);
        int usual = positive("dataprism.batch.default-size", defaultSize);
        if (usual > most) {
            throw refusal("dataprism.batch.default-size must be at most dataprism.batch.ceiling");
        }
        List<BatchSettings.ScopeSize> sizes = scopeSizes.stream().map(entry -> scopeSize(entry, most)).toList();
        return new BatchSettings(usual, most, sizes, responseBytes(limits), deadline(limits));
    }

    private static int positive(String property, String text) {
        int value = LimitsProperties.whole(CODE, property, text);
        if (value <= 0) {
            throw refusal(property + " must be positive");
        }
        return value;
    }

    private static BatchSettings.ScopeSize scopeSize(String entry, int most) {
        // At the last '=': a scope id may hold one.
        int at = entry.lastIndexOf('=');
        if (at < 0) {
            throw refusal("dataprism.batch.scope-sizes: each entry is <scope pattern>=<size>");
        }
        int size = positive("dataprism.batch.scope-sizes: each size", entry.substring(at + 1));
        if (size > most) {
            throw refusal("dataprism.batch.scope-sizes: each size must be at most dataprism.batch.ceiling");
        }
        try {
            return new BatchSettings.ScopeSize(entry.substring(0, at).strip(), size);
        } catch (IllegalArgumentException malformed) {
            // The rule, not the pattern.
            throw refusal("dataprism.batch.scope-sizes: a scope pattern may have one '*', only at the end, "
                    + "and must not be blank");
        }
    }

    private OptionalInt responseBytes(RequestLimits limits) {
        if (maxResponseSize == null) {
            return OptionalInt.empty();
        }
        String property = "dataprism.batch.max-response-size";
        long bytes = LimitsProperties.bytes(CODE, property, maxResponseSize);
        if (bytes < limits.maxResponseBytes() || bytes > Integer.MAX_VALUE) {
            throw refusal(property + " must be at least dataprism.limits.max-response-size and fit in an int "
                    + "number of bytes");
        }
        return OptionalInt.of((int) bytes);
    }

    private Duration deadline(RequestLimits limits) {
        return deadline(CODE, "dataprism.batch.deadline", deadline, BatchSettings.DEFAULT_DEADLINE, limits);
    }

    /** The one rule of both deadlines: unset follows a longer per-source-timeout; set may not be below it. */
    static Duration deadline(String code, String property, String text, Duration usual, RequestLimits limits) {
        Duration shortest = limits.perSourceTimeout();
        Duration value;
        if (text == null) {
            value = usual.compareTo(shortest) < 0 ? shortest : usual;
        } else {
            value = LimitsProperties.duration(code, property, text);
            if (value.compareTo(shortest) < 0) {
                throw new DataPrismConfigurationException(code,
                        property + " must not be shorter than dataprism.limits.per-source-timeout");
            }
        }
        return value.compareTo(LONGEST_DEADLINE) > 0 ? LONGEST_DEADLINE : value;
    }

    private static DataPrismConfigurationException refusal(String message) {
        return new DataPrismConfigurationException(CODE, message);
    }
}
