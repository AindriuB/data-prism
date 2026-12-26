package io.github.aindriub.dataprism.core.link;

import java.time.Instant;
import java.util.Arrays;
import java.util.Objects;

/**
 * The payload of a collection page link (relation {@code COLLECTION_PAGE}, batch-and-bulk-follow.md 3.2): what
 * a re-read of one source needs to return the next slice of one array. The target label is carried in the
 * header, as for a follow link. An empty key namespace means a root read: the key is the caller's
 * {@code subjectId}, still to be expanded by the identity resolver. The boundary fingerprint is all zero when
 * there is no boundary record.
 *
 * <p>{@code toString} shows no value: the key is a real identifier.
 */
public record CollectionPagePayload(
        byte[] linkId,
        Instant issueTime,
        String target,
        String entityType,
        byte[] key,
        String keyNamespace,
        String collectionPath,
        int offset,
        byte[] boundaryFingerprint,
        int pageRecords) implements LinkPayload {

    public CollectionPagePayload {
        linkId = PayloadCheck.linkId(linkId);
        issueTime = PayloadCheck.seconds(issueTime, "issueTime");
        PayloadCheck.text(target, 1, Integer.MAX_VALUE, "target"); // over 64 bytes: the codec omits the link
        PayloadCheck.text(entityType, 1, LinkLayout.MAX_ENTITY_TYPE, "entityType");
        Objects.requireNonNull(key, "key");
        if (key.length == 0) {
            throw new IllegalArgumentException("the key is empty"); // over 256 bytes: the codec omits the link
        }
        key = key.clone();
        PayloadCheck.text(keyNamespace, 0, LinkLayout.MAX_NAMESPACE, "keyNamespace");
        PayloadCheck.text(collectionPath, 1, LinkLayout.MAX_PATH, "collectionPath");
        if (offset < 0) {
            throw new IllegalArgumentException("offset is negative");
        }
        Objects.requireNonNull(boundaryFingerprint, "boundaryFingerprint");
        if (boundaryFingerprint.length != LinkLayout.FINGERPRINT_BYTES) {
            throw new IllegalArgumentException("a boundary fingerprint is 12 bytes");
        }
        boundaryFingerprint = boundaryFingerprint.clone();
        if (pageRecords < 1 || pageRecords > 0xFFFF) {
            throw new IllegalArgumentException("pageRecords is outside 1 to 65535");
        }
    }

    @Override
    public LinkRelation relation() {
        return LinkRelation.COLLECTION_PAGE;
    }

    @Override
    public byte[] linkId() {
        return linkId.clone();
    }

    @Override
    public byte[] key() {
        return key.clone();
    }

    @Override
    public byte[] boundaryFingerprint() {
        return boundaryFingerprint.clone();
    }

    @Override
    public boolean equals(Object other) {
        return other instanceof CollectionPagePayload that
                && Arrays.equals(linkId, that.linkId)
                && issueTime.equals(that.issueTime)
                && target.equals(that.target)
                && entityType.equals(that.entityType)
                && Arrays.equals(key, that.key)
                && keyNamespace.equals(that.keyNamespace)
                && collectionPath.equals(that.collectionPath)
                && offset == that.offset
                && Arrays.equals(boundaryFingerprint, that.boundaryFingerprint)
                && pageRecords == that.pageRecords;
    }

    @Override
    public int hashCode() {
        return Objects.hash(Arrays.hashCode(linkId), issueTime, target, entityType, Arrays.hashCode(key),
                keyNamespace, collectionPath, offset, Arrays.hashCode(boundaryFingerprint), pageRecords);
    }

    @Override
    public String toString() {
        return "CollectionPagePayload[redacted]";
    }
}
