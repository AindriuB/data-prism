package io.github.aindriub.dataprism.hazelcast;

import com.hazelcast.config.Config;
import com.hazelcast.core.Hazelcast;
import com.hazelcast.core.HazelcastInstance;
import com.hazelcast.map.IMap;
import io.github.aindriub.dataprism.core.metrics.Metric;
import io.github.aindriub.dataprism.core.metrics.PrivacyMetrics;
import io.github.aindriub.dataprism.hazelcast.ClusterSecuritySettings.UnverifiedMemberAction;
import io.github.aindriub.dataprism.hazelcast.MemberCards.Card;
import io.github.aindriub.dataprism.hazelcast.seal.ClusterKeys;
import io.github.aindriub.dataprism.hazelcast.seal.KeyedNames;
import io.github.aindriub.dataprism.hazelcast.seal.Opened;
import io.github.aindriub.dataprism.hazelcast.seal.Sealer;
import org.junit.jupiter.api.AfterEach;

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
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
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

    /**
     * The fixture, clean-up and helpers that more than one member-card test class uses
     * (docs/plan/design/cluster-security.md 2.4 d2 and 4.7). Time is a clock the test moves.
     */
    abstract static class Cases {

        final MemberFixture fixture = new MemberFixture();

        @AfterEach
        void shutDown() {
            fixture.closeAll();
        }

        /** For a test that waits the card write limit out on purpose. */
        static final Duration SHORT_WAIT = Duration.ofMillis(500);

        /** Two keyed members on one clock, each with its own recorded signals. */
        record Pair(PrivacyCluster a, PrivacyCluster b, MemberFixture.Metrics metricsA, MemberFixture.Metrics metricsB,
                    RecordingLogger logA) {
        }

        Pair pair(ClusterKeys keysA, ClusterKeys keysB) {
            return pair(keysA, keysB, fixture.writeTimeout);
        }

        /** Only A gets {@code writeTimeoutOfA}: B writes while it joins, which is meant to succeed. */
        Pair pair(ClusterKeys keysA, ClusterKeys keysB, Duration writeTimeoutOfA) {
            String name = TestMembers.uniqueName("cards");
            int first = FreePorts.consecutive(2);
            List<String> both = List.of("127.0.0.1:" + first, "127.0.0.1:" + (first + 1));
            var metricsA = new MemberFixture.Metrics();
            var metricsB = new MemberFixture.Metrics();
            var logA = new RecordingLogger();
            ClusterSecuritySettings settings = MemberFixture.settings(UnverifiedMemberAction.REFUSE);
            Duration otherwise = fixture.writeTimeout;
            fixture.writeTimeout = writeTimeoutOfA;
            PrivacyCluster a = fixture.keyed(name, first, both, keysA, settings, metricsA, logA, false);
            fixture.writeTimeout = otherwise;
            PrivacyCluster b = fixture.keyed(name, first + 1, both, keysB, settings, metricsB, new RecordingLogger(),
                    false);
            assertThat(MemberFixture.awaitMembers(a, 2)).as("A sees B").isTrue();
            assertThat(MemberFixture.awaitMembers(b, 2)).as("B sees A").isTrue();
            assertThat(TestMembers.settled(30, a, b)).as("the members did not settle").isTrue();
            return new Pair(a, b, metricsA, metricsB, logA);
        }

        Pair pair() {
            return pair(TestMembers.KEYS, TestMembers.KEYS);
        }

        Pair pairWithShortWaitsOnA() {
            return pair(TestMembers.KEYS, TestMembers.KEYS, SHORT_WAIT);
        }

        // ---- two wrappers of one instance ----------------------------------------------------------------------

        /** Two wrappers share one member and one registered sealer; the sealer's gate is the instance's, not the first's. */
        PrivacyCluster[] twoWrappers() {
            String name = TestMembers.uniqueName("wrappers");
            int port = FreePorts.consecutive(1);
            Config config = PrivacyCluster.configure(ClusterMembership.tcpIp(name, List.of("127.0.0.1:" + port))
                    .withPort(port).withInterface("127.0.0.1").toConfig());
            HazelcastInstance instance = Hazelcast.newHazelcastInstance(config);
            var environment = fixture.environment(new MemberFixture.Metrics(), new RecordingLogger());
            var settings = MemberFixture.settings(UnverifiedMemberAction.REFUSE);
            PrivacyCluster first = PrivacyCluster.using(instance, false, Duration.ofMinutes(1), TestMembers.KEYS,
                    settings, environment);
            PrivacyCluster second = PrivacyCluster.using(instance, false, Duration.ofMinutes(1), TestMembers.KEYS,
                    settings, environment);
            return new PrivacyCluster[] {first, second};
        }

        static Sealer registeredSealer(PrivacyCluster wrapper) {
            return (Sealer) wrapper.instance().getUserContext().get("dataprism.cluster.sealer");
        }

        // ---- review round 4: one gate and one card for an instance ------------------------------------------------

        Card cardOf(PrivacyCluster wrapper) {
            UUID member = wrapper.instance().getCluster().getLocalMember().getUuid();
            String key = new KeyedNames(TestMembers.KEYS).mapKey(PrivacyCluster.MEMBER_CARD_MAP, member.toString());
            String stored = (String) wrapper.instance().getMap(PrivacyCluster.MEMBER_CARD_MAP).get(key);
            Opened opened = Sealer.builder(TestMembers.KEYS, PrivacyMetrics.none()).build()
                    .open(PrivacyCluster.MEMBER_CARD_MAP, key, stored);
            return Card.decode(opened.plaintext());
        }

        // ---- 228: card v2, the per-instance card-write protocol, the instance tracker ------------------------------

        static PauseDocument.Doc cardDoc(long sequence, String... tools) {
            java.util.Map<PauseDocument.Id, PauseDocument.Target> elements = new java.util.HashMap<>();
            for (int i = 0; i < tools.length; i++) {
                elements.put(new PauseDocument.Id(0, i + 1), PauseDocument.Target.tool(tools[i]));
            }
            return new PauseDocument.Doc(sequence, 0, 0, "i", elements, java.util.Set.of());
        }

        final ScheduledExecutorService keyHolder = Executors.newSingleThreadScheduledExecutor(task -> {
            Thread thread = new Thread(task, "key-holder");
            thread.setDaemon(true);
            return thread;
        });

        /** Locks a key from another thread of the same instance, so a card write by the test thread is held. */
        void holdKey(HazelcastInstance instance, String key) {
            try {
                keyHolder.submit(() -> instance.getMap(PrivacyCluster.MEMBER_CARD_MAP).lock(key)).get(30, TimeUnit.SECONDS);
            } catch (Exception failed) {
                throw new IllegalStateException(failed);
            }
        }

        void releaseKey(HazelcastInstance instance, String key) {
            try {
                keyHolder.submit(() -> instance.getMap(PrivacyCluster.MEMBER_CARD_MAP).unlock(key))
                        .get(30, TimeUnit.SECONDS);
            } catch (Exception failed) {
                throw new IllegalStateException(failed);
            }
        }

        /** A host-managed instance whose nano clock a test moves, with the wrappers over it built by the caller. */
        HazelcastInstance instanceWithNano(long[] nanos) {
            String name = TestMembers.uniqueName("nano");
            int port = FreePorts.consecutive(1);
            Config config = PrivacyCluster.configure(ClusterMembership.tcpIp(name, List.of("127.0.0.1:" + port))
                    .withPort(port).withInterface("127.0.0.1").toConfig());
            config.getUserContext().put(MemberCards.NANO_CLOCK_CONTEXT_KEY, (java.util.function.LongSupplier) () -> nanos[0]);
            return Hazelcast.newHazelcastInstance(config);
        }

        PrivacyCluster wrapperOn(HazelcastInstance instance, Clock clock) {
            var environment = new PrivacyCluster.Environment(clock, new MemberFixture.Metrics(),
                    new RecordingLogger().logger(), Duration.ofHours(1), fixture.writeTimeout);
            return PrivacyCluster.using(instance, false, Duration.ofMinutes(1), TestMembers.KEYS,
                    MemberFixture.settings(UnverifiedMemberAction.REFUSE), environment);
        }
    }
}
