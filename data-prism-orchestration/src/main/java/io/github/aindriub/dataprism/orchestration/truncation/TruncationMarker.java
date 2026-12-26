package io.github.aindriub.dataprism.orchestration.truncation;

import io.github.aindriub.dataprism.orchestration.links.IssuedLink;

import java.util.Objects;

/**
 * One entry of {@code _truncated}. {@code next} is required: an array is only ever cut together with the link
 * that continues it.
 *
 * @param path    where the array is in the source's record, such as {@code routes[2].stops}
 * @param kept    records of this array that are in the result
 * @param omitted records of this array that are not
 */
public record TruncationMarker(String path, int kept, int omitted, TruncationReason reason, IssuedLink next) {

    public TruncationMarker {
        Objects.requireNonNull(path, "path");
        Objects.requireNonNull(reason, "reason");
        Objects.requireNonNull(next, "next");
        if (kept < 0 || omitted < 1) {
            throw new IllegalArgumentException("a marker keeps at least 0 records and omits at least 1");
        }
    }
}
