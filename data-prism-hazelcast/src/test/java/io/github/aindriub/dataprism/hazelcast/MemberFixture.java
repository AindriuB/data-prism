package io.github.aindriub.dataprism.hazelcast;

import com.hazelcast.config.Config;
import com.hazelcast.core.Hazelcast;
import com.hazelcast.core.HazelcastInstance;
import com.hazelcast.map.IMap;
import io.github.aindriub.dataprism.core.metrics.Metric;
import io.github.aindriub.dataprism.core.metrics.PrivacyMetrics;
import io.github.aindriub.dataprism.hazelcast.ClusterSecuritySettings.UnverifiedMemberAction;
import io.github.aindriub.dataprism.hazelcast.seal.ClusterKeys;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.OptionalInt;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.locks.LockSupport;
import java.util.function.BooleanSupplier;
import java.util.function.DoubleSupplier;

import static org.assertj.core.api.Assertions.assertThat;

/** What the member-card tests and their neighbours share: a movable clock, recorded signals, members. */
final class MemberFixture {

    static final Duration LEASE = Duration.ofSeconds(60);
    static final Duration GRACE = Duration.ofSeconds(30);

    /** A clock that only moves when a test says so. */
    static final class TestClock extends Clock {
        private volatile Instant now = Instant.parse("2030-01-01T00:00:00Z");

        @Override
        public ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return now;
        }

        void advance(Duration by) {
            now = now.plus(by);
        }
    }

    /** Counts and gauges, safe to read from a test thread while a card thread writes. */
    static final class Metrics implements PrivacyMetrics {
        private final Map<Metric, AtomicInteger> counts = new ConcurrentHashMap<>();
        private final Map<Metric, DoubleSupplier> gauges = new ConcurrentHashMap<>();

        @Override
        public void increment(Metric metric) {
            counts.computeIfAbsent(metric, m -> new AtomicInteger()).incrementAndGet();
        }

        @Override
        public void increment(Metric metric, String sourceName) {
            increment(metric);
        }

        @Override
        public void record(Metric metric, String sourceName, Duration duration) {
            increment(metric);
        }

        @Override
        public void gauge(Metric metric, DoubleSupplier supplier) {
            gauges.put(metric, supplier);
        }

        int count(Metric metric) {
            AtomicInteger count = counts.get(metric);
            return count == null ? 0 : count.get();
        }

        double gauge(Metric metric) {
            DoubleSupplier supplier = gauges.get(metric);
            return supplier == null ? Double.NaN : supplier.getAsDouble();
        }
    }

    final TestClock clock = new TestClock();
    /** The card write limit of the members started from here on. */
    Duration writeTimeout = PrivacyCluster.DEFAULT_CARD_WRITE_TIMEOUT;
    private final List<PrivacyCluster> clusters = new ArrayList<>();

    static ClusterSecuritySettings settings(UnverifiedMemberAction action) {
        return new ClusterSecuritySettings(LEASE, ClusterSecuritySettings.DEFAULT_CLOCK_SKEW_TOLERANCE, action,
                GRACE, true)
                .withTrustedNetwork(true, List.of(), true);
    }

    /** Looks at the cluster only when a test says so: the schedule is an hour. */
    PrivacyCluster.Environment environment(Metrics metrics, RecordingLogger log) {
        return new PrivacyCluster.Environment(clock, metrics, log.logger(), Duration.ofHours(1), writeTimeout);
    }

    PrivacyCluster keyed(String clusterName, int port, List<String> peers, ClusterKeys keys,
                         ClusterSecuritySettings settings, Metrics metrics, RecordingLogger log,
                         boolean reidentification) {
        Config config = ClusterMembership.tcpIp(clusterName, TestMembers.reachable(port, peers)).withPort(port)
                .withInterface("127.0.0.1").toConfig();
        PrivacyCluster started = PrivacyCluster.embedded(TestMembers.quickBackups(config), reidentification, OptionalInt.of(1),
                Duration.ofMinutes(1), keys, settings, environment(metrics, log));
        clusters.add(started);
        return started;
    }

    /** A member that holds no key and writes no card: a 0.7 member, or an outsider. */
    static HazelcastInstance plain(String clusterName, int port, List<String> peers) {
        Config config = new Config().setClusterName(clusterName);
        config.getJetConfig().setEnabled(false);
        config.setProperty("hazelcast.phone.home.enabled", "false");
        config.getNetworkConfig().setPort(port).setPortAutoIncrement(false);
        var join = config.getNetworkConfig().getJoin();
        join.getAutoDetectionConfig().setEnabled(false);
        join.getMulticastConfig().setEnabled(false);
        join.getTcpIpConfig().setEnabled(true).setMembers(TestMembers.reachable(port, peers));
        config.getNetworkConfig().getInterfaces().setEnabled(true).addInterface("127.0.0.1");
        config.setProperty("hazelcast.socket.bind.any", "false");
        return Hazelcast.newHazelcastInstance(config);
    }

    static ClusterKeys keys(String clusterKeyId, char clusterMaterial, String previousId,
                            char previousMaterial) {
        return new ClusterKeys(clusterKeyId, filled(clusterMaterial), null, null,
                previousId, previousId == null ? null : filled(previousMaterial), "test-name-1", filled('n'));
    }

    static ClusterKeys keysWithNext(String currentId, char currentMaterial, String nextId, char nextMaterial) {
        return new ClusterKeys(currentId, filled(currentMaterial), nextId, filled(nextMaterial), null, null,
                "test-name-1", filled('n'));
    }

    static byte[] filled(char c) {
        byte[] out = new byte[32];
        Arrays.fill(out, (byte) c);
        return out;
    }

    static UUID uuidOf(PrivacyCluster cluster) {
        return cluster.instance().getCluster().getLocalMember().getUuid();
    }

    static IMap<String, String> cardMap(PrivacyCluster cluster) {
        return cluster.instance().getMap(PrivacyCluster.MEMBER_CARD_MAP);
    }

    /** Polls {@code condition} for at most {@code seconds}; the wait is on state, bounded, and never a fixed sleep. */
    static boolean await(int seconds, BooleanSupplier condition) {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(seconds);
        while (!condition.getAsBoolean()) {
            if (System.nanoTime() > deadline) {
                return false;
            }
            LockSupport.parkNanos(TimeUnit.MILLISECONDS.toNanos(20));
        }
        return true;
    }

    static boolean awaitMembers(PrivacyCluster cluster, int members) {
        return await(30, () -> cluster.instance().getCluster().getMembers().size() == members);
    }

    /** Waits until the cluster of {@code cluster} reports its partitions safe: no migration is under way. */
    static boolean awaitSafe(PrivacyCluster cluster) {
        return await(30, () -> cluster.instance().getPartitionService().isClusterSafe());
    }

    void closeAll() {
        TestMembers.closeNewestFirst(clusters, Hazelcast.getAllHazelcastInstances(), HazelcastInstance::shutdown);
        clusters.clear();
        Hazelcast.shutdownAll();
    }

    /**
     * Setup for the contract of task 228: ending a scope needs a pause document, so make one and wait for a completed
     * cards look that verifies every listed member. A keyless cluster has no cards and no look to wait for. The wait is
     * asserted, and the state that made the document is closed; the document stays in the map.
     */
    static void establishPauseDocument(PrivacyCluster cluster) {
        HazelcastOversightState state = new HazelcastOversightState(cluster);
        try {
            state.pauseTool("setup-tool");
            if (cluster.memberCards().isPresent()) {
                assertThat(await(30, () -> {
                    var view = MemberCards.peers(cluster).snapshot();
                    return view.lookCompleted() && view.unverifiedCount() == 0;
                })).as("a completed cards look verifies every listed member").isTrue();
            }
            state.snapshot();
        } finally {
            state.close();
        }
    }

    /**
     * Runs one pass of {@code cards} on its own executor with {@code fault} as the look, and returns once {@code fault}
     * has run in some look, possibly an earlier queued one, and before that look's outcome is written. Callers must
     * therefore await the state they expect. The pass itself is queued FIFO behind any earlier pass, so it is the
     * last to write.
     */
    static void passOnExecutor(MemberCards cards, Runnable fault) throws InterruptedException {
        CountDownLatch looked = new CountDownLatch(1);
        cards.lookFault = () -> {
            try {
                fault.run();
            } finally {
                looked.countDown();
            }
        };
        assertThat(cards.submitPass()).isTrue();
        assertThat(looked.await(30, TimeUnit.SECONDS)).isTrue();
    }
}
