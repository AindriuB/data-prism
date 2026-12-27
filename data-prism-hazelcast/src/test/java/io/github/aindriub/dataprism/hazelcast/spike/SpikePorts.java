package io.github.aindriub.dataprism.hazelcast.spike;

import io.github.aindriub.dataprism.hazelcast.FreePorts;

/**
 * The module's port helper on 14000 to 18999, so it never overlaps the ports that helper hands out (20000 and up) in
 * the same test JVM.
 */
final class SpikePorts {

    private static final FreePorts.Claims CLAIMS = new FreePorts.Claims(14000, 5000);

    private SpikePorts() {
    }

    /** The first of {@code count} consecutive ports, all claimed; the caller may bind them on 127.0.0.1. */
    static int consecutive(int count) {
        return CLAIMS.consecutive(count);
    }
}
