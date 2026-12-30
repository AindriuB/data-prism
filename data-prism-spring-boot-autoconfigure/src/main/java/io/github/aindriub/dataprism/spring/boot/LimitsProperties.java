package io.github.aindriub.dataprism.spring.boot;

import io.github.aindriub.dataprism.core.limits.RequestLimits;
import org.springframework.boot.convert.DurationStyle;
import org.springframework.util.unit.DataSize;

import java.time.Duration;

/**
 * {@code dataprism.limits.*}: the ten {@link RequestLimits} fields. Every default is the value of the framework
 * defaults; only a positive value is accepted, and a refusal names the property, never the value.
 *
 * <p>{@code per-source-timeout} is the time one call may take, measured from when that call starts, not from the
 * start of the request. {@code request-timeout} is the deadline for the whole request and may not be shorter.
 */
public class LimitsProperties {
    static final String CODE = "INVALID_REQUEST_LIMITS";

    /** Most sources one request may call. A request that selects more is refused, not silently cut short. */
    private int maxSources = 8;
    /** Most records one request may take from sources. */
    private int maxRecords = 500;
    /** Largest compact body returned to the client for one request, not one source's response. Must fit in an int number of bytes. */
    private DataSize maxResponseSize = DataSize.ofKilobytes(512);
    /** Time allowed to the sources of one request, measured from the start of the fan-out and not per call. */
    private Duration perSourceTimeout = Duration.ofSeconds(3);
    /** Most downstream calls in flight at once across one request. */
    private int maxConcurrency = 4;
    /** Reads of one subject allowed within one privacy scope before further reads are refused. */
    private int scopeReadBudget = 100;
    /** The deadline for the whole of one request, from its start; it may not be shorter than per-source-timeout. */
    private Duration requestTimeout = Duration.ofSeconds(10);
    /** Source reads allowed within one privacy scope across all subjects before further reads are refused. */
    private int scopeTotalReadBudget = 50_000;
    /** Most records one source may contribute before it is cut: 2 to max-records. Unset: 60, or max-records if smaller. */
    private String maxRecordsPerSource;
    /** Largest body one source may contribute before it is cut, at most max-response-size. Unset: 64KB, or that if smaller. */
    private String maxSourceResponseSize;

    public int getMaxSources() {
        return maxSources;
    }

    public void setMaxSources(int v) {
        maxSources = v;
    }

    public int getMaxRecords() {
        return maxRecords;
    }

    public void setMaxRecords(int v) {
        maxRecords = v;
    }

    public DataSize getMaxResponseSize() {
        return maxResponseSize;
    }

    public void setMaxResponseSize(DataSize v) {
        maxResponseSize = v;
    }

    public Duration getPerSourceTimeout() {
        return perSourceTimeout;
    }

    public void setPerSourceTimeout(Duration v) {
        perSourceTimeout = v;
    }

    public int getMaxConcurrency() {
        return maxConcurrency;
    }

    public void setMaxConcurrency(int v) {
        maxConcurrency = v;
    }

    public int getScopeReadBudget() {
        return scopeReadBudget;
    }

    public void setScopeReadBudget(int v) {
        scopeReadBudget = v;
    }

    public Duration getRequestTimeout() {
        return requestTimeout;
    }

    public void setRequestTimeout(Duration v) {
        requestTimeout = v;
    }

    public int getScopeTotalReadBudget() {
        return scopeTotalReadBudget;
    }

    public void setScopeTotalReadBudget(int v) {
        scopeTotalReadBudget = v;
    }

    public String getMaxRecordsPerSource() {
        return maxRecordsPerSource;
    }

    /** Bound as text so that a value that is not a whole number refuses with the stable code. */
    public void setMaxRecordsPerSource(String v) {
        maxRecordsPerSource = v;
    }

    public String getMaxSourceResponseSize() {
        return maxSourceResponseSize;
    }

    /** Bound as text, as {@link #setMaxRecordsPerSource}. */
    public void setMaxSourceResponseSize(String v) {
        maxSourceResponseSize = v;
    }

    /**
     * The validated limits.
     *
     * @throws DataPrismConfigurationException {@code INVALID_REQUEST_LIMITS}, naming the first offending property only
     */
    RequestLimits toRequestLimits() {
        positive(maxSources, "max-sources");
        positive(maxRecords, "max-records");
        if (maxResponseSize == null || maxResponseSize.toBytes() <= 0 || maxResponseSize.toBytes() > Integer.MAX_VALUE) {
            throw refusal("max-response-size", "must be positive and fit in an int number of bytes");
        }
        if (perSourceTimeout == null || perSourceTimeout.isZero() || perSourceTimeout.isNegative()) {
            throw refusal("per-source-timeout", "must be positive");
        }
        positive(maxConcurrency, "max-concurrency");
        positive(scopeReadBudget, "scope-read-budget");
        if (requestTimeout == null || requestTimeout.isZero() || requestTimeout.isNegative()) {
            throw refusal("request-timeout", "must be positive");
        }
        if (requestTimeout.compareTo(perSourceTimeout) < 0) {
            throw refusal("request-timeout", "must not be shorter than dataprism.limits.per-source-timeout");
        }
        positive(scopeTotalReadBudget, "scope-total-read-budget");
        int maxBytes = (int) maxResponseSize.toBytes();
        // An unset per-source cap follows a smaller whole-call cap; the record fills it that way.
        RequestLimits unset = new RequestLimits(maxSources, maxRecords, maxBytes, perSourceTimeout, maxConcurrency,
                scopeReadBudget, requestTimeout, scopeTotalReadBudget);
        return new RequestLimits(maxSources, maxRecords, maxBytes, perSourceTimeout, maxConcurrency, scopeReadBudget,
                requestTimeout, scopeTotalReadBudget,
                maxRecordsPerSource == null ? unset.maxRecordsPerSource() : sourceRecords(),
                maxSourceResponseSize == null ? unset.maxSourceResponseBytes() : sourceBytes(maxBytes));
    }

    private int sourceRecords() {
        String property = "dataprism.limits.max-records-per-source";
        int records = whole(CODE, property, maxRecordsPerSource);
        // With 1, every next page of a cut source is refused.
        if (records < 2 || records > maxRecords) {
            throw new DataPrismConfigurationException(CODE,
                    property + " must be at least 2 and at most dataprism.limits.max-records");
        }
        return records;
    }

    private int sourceBytes(int maxBytes) {
        String property = "dataprism.limits.max-source-response-size";
        long bytes = bytes(CODE, property, maxSourceResponseSize);
        if (bytes <= 0 || bytes > maxBytes) {
            throw new DataPrismConfigurationException(CODE,
                    property + " must be positive and at most dataprism.limits.max-response-size");
        }
        return (int) bytes;
    }

    // The settings bound as text. A parser's exception repeats the value, so none is kept as a cause.

    static int whole(String code, String property, String text) {
        try {
            return Integer.parseInt(text.strip());
        } catch (NumberFormatException notAWholeNumber) {
            throw new DataPrismConfigurationException(code, property + " must be a whole number");
        }
    }

    static long bytes(String code, String property, String text) {
        try {
            return DataSize.parse(text.strip()).toBytes();
        } catch (RuntimeException notASize) {
            throw new DataPrismConfigurationException(code, property + " must be a size such as 64KB");
        }
    }

    static Duration duration(String code, String property, String text) {
        try {
            return DurationStyle.detectAndParse(text.strip());
        } catch (RuntimeException notADuration) {
            throw new DataPrismConfigurationException(code, property + " must be a duration such as PT30S");
        }
    }

    private static void positive(int value, String name) {
        if (value <= 0) {
            throw refusal(name, "must be positive");
        }
    }

    private static DataPrismConfigurationException refusal(String name, String rule) {
        return new DataPrismConfigurationException(CODE, "dataprism.limits." + name + " " + rule);
    }
}
