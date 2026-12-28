package io.github.aindriub.dataprism.audit;

import java.util.Map;
import java.util.Set;

/**
 * The bytes {@code audit.format.AuditRecordFormat} and a file sink would write for a current-version event:
 * its line in UTF-8, newline included. Counted here because this package may not depend on the format;
 * {@code AuditEntrySizeTest} holds the two together, so a change to the format must be made here too.
 */
final class AuditEntrySize {

    private static final int FIELDS = 25;
    private static final int NEWLINE_BYTES = 1;
    /** The null token and the empty-set token are two characters each. */
    private static final int TOKEN_BYTES = 2;

    private AuditEntrySize() {
    }

    static long of(AuditEvent event) {
        return (FIELDS - 1) + NEWLINE_BYTES
                + field(event.eventId())
                + field(event.timestamp() == null ? null : event.timestamp().toString())
                + field(event.principalId())
                + field(event.clientId())
                + field(event.tool())
                + field(event.entityType())
                + field(event.subjectPseudonym())
                + field(event.parameterFingerprint())
                + field(event.privacyProfile())
                + field(event.scopeId())
                + field(event.purpose())
                + field(event.caseId())
                + field(event.policyDecision())
                + set(event.sourceSystems())
                + set(event.rejectedArguments())
                + field(event.correlationId())
                + field(event.instanceId())
                + field(Long.toString(event.sequence()))
                + field(event.previousHash())
                + field(event.eventHash())
                + field(Integer.toString(event.recordVersion()))
                + dispositions(event.fieldDispositions())
                + field(event.approvalId())
                + field(event.approverId())
                + field(event.externalCorrelationId());
    }

    private static long field(String value) {
        return value == null ? TOKEN_BYTES : escaped(value);
    }

    /** Members are separated by one byte. */
    private static long set(Set<String> values) {
        if (values.isEmpty()) {
            return TOKEN_BYTES;
        }
        long bytes = values.size() - 1;
        for (String value : values) {
            bytes += escaped(value);
        }
        return bytes;
    }

    private static long dispositions(Map<String, String> dispositions) {
        if (dispositions.isEmpty()) {
            return TOKEN_BYTES;
        }
        long bytes = dispositions.size() - 1;
        for (Map.Entry<String, String> entry : dispositions.entrySet()) {
            bytes += escaped(entry.getKey()) + 1 + escaped(entry.getValue());
        }
        return bytes;
    }

    /** UTF-8 length after escaping. An unpaired surrogate is written as one byte. */
    private static long escaped(String value) {
        long bytes = 0;
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            if (c == '\\' || c == '\n' || c == '\r' || c == 0x1E || c == 0x1F) {
                bytes += 2;
            } else if (c < 0x80) {
                bytes += 1;
            } else if (c < 0x800) {
                bytes += 2;
            } else if (!Character.isSurrogate(c)) {
                bytes += 3;
            } else if (Character.isHighSurrogate(c) && i + 1 < value.length()
                    && Character.isLowSurrogate(value.charAt(i + 1))) {
                bytes += 4;
                i++;
            } else {
                bytes += 1;
            }
        }
        return bytes;
    }
}
