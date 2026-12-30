package io.github.aindriub.dataprism.spring.boot;

import io.github.aindriub.dataprism.core.limits.RequestLimits;
import io.github.aindriub.dataprism.orchestration.bulk.BulkSettings;

/**
 * {@code dataprism.bulk.*}: the limits of {@code follow_bulk}. A refusal names the property, never the value.
 * Every key is bound as text, as in {@link BatchProperties}.
 */
public class BulkProperties {
    static final String CODE = "INVALID_BULK_SETTING";

    /** Most links one call follows. Positive. */
    private String maxLinks = "100";
    /** Most drill-in links one answer holds, at most max-links. Unset: 20, or max-links if smaller. */
    private String maxExceptionLinks;
    /** Time allowed to a whole call. Unset: PT30S, or per-source-timeout if longer. */
    private String deadline;

    public String getMaxLinks() {
        return maxLinks;
    }

    public void setMaxLinks(String v) {
        maxLinks = v;
    }

    public String getMaxExceptionLinks() {
        return maxExceptionLinks;
    }

    public void setMaxExceptionLinks(String v) {
        maxExceptionLinks = v;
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
     * @throws DataPrismConfigurationException {@code INVALID_BULK_SETTING}, naming the first offending property
     */
    BulkSettings toBulkSettings(RequestLimits limits) {
        int links = positive("dataprism.bulk.max-links", maxLinks);
        int exceptions = Math.min(BulkSettings.DEFAULT_MAX_EXCEPTION_LINKS, links);
        if (maxExceptionLinks != null) {
            exceptions = positive("dataprism.bulk.max-exception-links", maxExceptionLinks);
            if (exceptions > links) {
                throw new DataPrismConfigurationException(CODE,
                        "dataprism.bulk.max-exception-links must be at most dataprism.bulk.max-links");
            }
        }
        return new BulkSettings(links, exceptions, BatchProperties.deadline(CODE, "dataprism.bulk.deadline",
                deadline, BulkSettings.DEFAULT_DEADLINE, limits));
    }

    private static int positive(String property, String text) {
        int value = LimitsProperties.whole(CODE, property, text);
        if (value <= 0) {
            throw new DataPrismConfigurationException(CODE, property + " must be positive");
        }
        return value;
    }
}
