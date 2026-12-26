package io.github.aindriub.dataprism.hazelcast;

import java.util.Random;
import java.util.Set;
import java.util.List;
import java.util.ArrayList;
import java.util.HashSet;
import java.nio.file.StandardOpenOption;
import java.nio.file.Path;
import java.nio.file.Files;
import java.nio.channels.FileChannel;
import java.io.IOException;
import java.net.InetAddress;
import java.net.ServerSocket;

/**
 * Hands out loopback ports that no other build on this machine is given. Never derived from a clock.
 */
public final class FreePorts {

    private FreePorts() {
    }

    /** The first of {@code count} consecutive ports, all claimed; the caller may bind them on 127.0.0.1. */
    public static int consecutive(int count) {
        return CLAIMS.consecutive(count);
    }

    // Ports below the OS ephemeral range (no outgoing connection or port-0 bind takes one), probed on
    // loopback and wildcard, then claimed with a FileLock that every test JVM on this machine honours
    // and that is held until this JVM exits. A port is therefore never handed out twice, in this build
    // or in a concurrent one. The run is drawn only among ports this JVM has not claimed (a second channel
    // on a file it holds would drop our own lock), and that never costs an attempt. An attempt is spent on
    // a failed probe or a lock held by another JVM only.
    private static final Path PORT_CLAIMS = Path.of(System.getProperty("java.io.tmpdir"), "dataprism-test-ports");
    // After PORT_CLAIMS: static fields initialise in the order written.
    private static final Claims CLAIMS = new Claims(20000, 12000);

    // High enough that another JVM's claims do not use them up: with a quarter of the range held, a run of two
    // is refused 44 times in 100, so 3 attempts failed often and 100 do not.
    private static final int ATTEMPTS = 100;

    /**
     * The first of {@code count} consecutive ports inside {@code [low, low + range)} that this JVM has not claimed. A
     * random start, then a scan that wraps once round the range, so a run that overlaps this JVM's own claims is
     * skipped and never costs an attempt. Opens no socket. Throws when no unclaimed run is left.
     */
    static int pick(Set<Integer> claimed, int low, int range, int count, Random random) {
        int bases = range - count + 1;
        if (bases > 0) {
            int start = random.nextInt(bases);
            for (int i = 0; i < bases; i++) {
                int base = low + (start + i) % bases;
                boolean free = true;
                for (int port = base; port < base + count && free; port++) {
                    free = !claimed.contains(port);
                }
                if (free) {
                    return base;
                }
            }
        }
        throw new IllegalStateException("no unclaimed run of " + count + " ports left in this JVM");
    }

    /** The ports this JVM has claimed from one range. Two instances must not share a range and a directory. */
    public static final class Claims implements AutoCloseable {

        private final Path directory;
        private final int low;
        private final int range;
        private final List<FileChannel> channels = new ArrayList<>();
        private final Set<Integer> claimed = new HashSet<>();
        private final Random choice = new Random();

        /** Claims from {@code [low, low + range)}, shared with every test JVM on this machine. */
        public Claims(int low, int range) {
            this(PORT_CLAIMS, low, range);
        }

        Claims(Path directory, int low, int range) {
            this.directory = directory;
            this.low = low;
            this.range = range;
        }

        /** As {@link FreePorts#consecutive(int)}, from this range. */
        public synchronized int consecutive(int count) {
            IOException last = null;
            for (int attempt = 0; attempt < ATTEMPTS; attempt++) {
                int base = pick(claimed, low, range, count, choice);
                List<FileChannel> got = new ArrayList<>();
                try {
                    Files.createDirectories(directory);
                    for (int port = base; port < base + count; port++) {
                        // One after the other: Linux refuses a wildcard bind while a loopback one is open. A
                        // foreign loopback listener fails the first probe; a foreign wildcard one (which on
                        // macOS the loopback probe cannot see) fails the second.
                        try (ServerSocket loopback = new ServerSocket(port, 1, InetAddress.getLoopbackAddress())) {
                            // free on loopback
                        }
                        try (ServerSocket wildcard = new ServerSocket(port, 1)) {
                            // free on every address
                        }
                        FileChannel channel = FileChannel.open(directory.resolve("port-" + port),
                                StandardOpenOption.CREATE, StandardOpenOption.WRITE);
                        got.add(channel);
                        if (channel.tryLock() == null) {
                            throw new IOException("port " + port + " claimed by another build");
                        }
                    }
                    channels.addAll(got);
                    for (int port = base; port < base + count; port++) {
                        claimed.add(port);
                    }
                    return base;
                } catch (IOException e) {
                    last = e;
                    close(got);
                }
            }
            throw new IllegalStateException("no free loopback ports after " + ATTEMPTS + " attempts", last);
        }

        /** Gives up every claim. For a test's own instance; the shared one is held until the JVM exits. */
        @Override
        public synchronized void close() {
            close(channels);
            channels.clear();
            claimed.clear();
        }

        private static void close(List<FileChannel> open) {
            for (FileChannel channel : open) {
                try {
                    channel.close();
                } catch (IOException ignored) {
                    // best effort
                }
            }
        }
    }
}
