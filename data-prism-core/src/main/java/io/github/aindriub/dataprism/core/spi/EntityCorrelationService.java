package io.github.aindriub.dataprism.core.spi;

import io.github.aindriub.dataprism.core.model.ConsistencyFinding;
import io.github.aindriub.dataprism.core.model.PrivacyContext;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/**
 * Compares what the sources said about one subject.
 *
 * <p>Runs on the trusted side, on raw records, before anything is scrubbed. It
 * has to: the pseudonym for a subject is keyed on the subject, so once the
 * records are scrubbed every source's version of a name is the same string and
 * there is nothing left to compare. Correlation after scrubbing would report
 * perfect agreement about data that agrees on nothing.
 *
 * <p>Fields are matched across sources by {@link
 * io.github.aindriub.dataprism.annotations.PrivacyNamespace}, not by name. That
 * is what the namespace is for — {@code customerName} in one system and
 * {@code holderName} in another are the same fact — and it is also why a field
 * with no namespace is not correlated at all: two fields both called
 * {@code status} in different systems are usually not the same fact, and
 * comparing them would manufacture findings rather than report them.
 */
public interface EntityCorrelationService {

    List<ConsistencyFinding> correlate(List<SourceRecord> records, PrivacyContext context);

    /**
     * One source's raw record, before scrubbing. A reader uses {@code view} when there is one, and the record's
     * class otherwise. {@code requestedId} is the raw id the source was asked for, empty where the caller does not
     * say: it never belongs in a finding, a log line or an exception.
     */
    record SourceRecord(String sourceName, Object record, Optional<RecordView> view,
                        Optional<String> requestedId) {

        public SourceRecord {
            Objects.requireNonNull(view, "view");
            requestedId = Objects.requireNonNull(requestedId, "requestedId").filter(id -> !id.isBlank());
        }

        public SourceRecord(String sourceName, Object record, Optional<RecordView> view) {
            this(sourceName, record, view, Optional.empty());
        }

        public SourceRecord(String sourceName, Object record) {
            this(sourceName, record, Optional.empty());
        }

        /** Holds neither the requested id nor the record, which are raw. */
        @Override
        public final String toString() {
            return "SourceRecord[sourceName=" + sourceName + "]";
        }
    }
}
