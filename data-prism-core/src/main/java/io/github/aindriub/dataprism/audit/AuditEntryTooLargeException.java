package io.github.aindriub.dataprism.audit;

/**
 * {@link AuditRecorder} refused an entry whose line would be larger than its cap. Nothing was written and no
 * sequence number was used. Carries the two sizes and nothing of the entry, so it is safe to log.
 */
public final class AuditEntryTooLargeException extends RuntimeException {

    private final long size;
    private final long cap;

    AuditEntryTooLargeException(long size, long cap) {
        super("the audit entry is " + size + " bytes, over the cap of " + cap + " bytes");
        this.size = size;
        this.cap = cap;
    }

    /** The size the entry's line would have had, in bytes, newline included. */
    public long size() {
        return size;
    }

    /** The cap it was checked against, in bytes. */
    public long cap() {
        return cap;
    }
}
