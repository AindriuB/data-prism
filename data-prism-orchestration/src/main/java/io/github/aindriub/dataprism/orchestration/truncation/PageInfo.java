package io.github.aindriub.dataprism.orchestration.truncation;

import java.util.Objects;

/**
 * The {@code _page} of a result that continues a cut array.
 *
 * @param offset the position of the first record returned, in the source's order
 * @param kept   records returned
 * @param last   whether no record of the array at {@code path} remains
 */
public record PageInfo(String path, int offset, int kept, boolean last) {

    public PageInfo {
        Objects.requireNonNull(path, "path");
        if (offset < 0 || kept < 0) {
            throw new IllegalArgumentException("offset and kept are never negative");
        }
    }
}
