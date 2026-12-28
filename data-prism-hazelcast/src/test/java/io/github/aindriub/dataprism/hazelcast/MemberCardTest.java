package io.github.aindriub.dataprism.hazelcast;

import com.hazelcast.cluster.MembershipEvent;
import com.hazelcast.cluster.MembershipListener;
import com.hazelcast.config.Config;
import com.hazelcast.core.Hazelcast;
import com.hazelcast.core.HazelcastInstance;
import com.hazelcast.instance.impl.DefaultNodeContext;
import com.hazelcast.instance.impl.DefaultNodeExtension;
import com.hazelcast.instance.impl.HazelcastInstanceFactory;
import com.hazelcast.instance.impl.Node;
import com.hazelcast.instance.impl.NodeExtension;
import com.hazelcast.internal.partition.PartitionStateVersionMismatchException;
import com.hazelcast.map.EntryProcessor;
import com.hazelcast.map.IMap;
import io.github.aindriub.dataprism.core.metrics.Metric;
import io.github.aindriub.dataprism.core.metrics.PrivacyMetrics;
import io.github.aindriub.dataprism.core.refusal.ClusterOperationRefusedException;
import io.github.aindriub.dataprism.hazelcast.ClusterSecuritySettings.UnverifiedMemberAction;
import io.github.aindriub.dataprism.hazelcast.MemberCards.Card;
import io.github.aindriub.dataprism.hazelcast.boundary.Inputs;
import io.github.aindriub.dataprism.hazelcast.boundary.MemberCardMapsBoundary;
import io.github.aindriub.dataprism.hazelcast.seal.ClusterKeys;
import io.github.aindriub.dataprism.hazelcast.seal.KeyCheckValue;
import io.github.aindriub.dataprism.hazelcast.seal.KeyedNames;
import io.github.aindriub.dataprism.hazelcast.seal.Opened;
import io.github.aindriub.dataprism.hazelcast.seal.Sealer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.OptionalInt;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.locks.LockSupport;
import java.util.function.BooleanSupplier;
import java.util.function.Predicate;
import java.util.function.DoubleSupplier;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.catchThrowable;

/**
 * The member card: what it holds, how it is read, and what a replayed, deleted, foreign or disagreeing card does
 * (docs/plan/design/cluster-security.md 2.4 d2 and 4.7). Time is a clock the test moves; no test sleeps.
 */
class MemberCardTest {

    static final Duration LEASE = Duration.ofSeconds(60);
    static final Duration GRACE = Duration.ofSeconds(30);

    private final Fixture fixture = new Fixture();

    /** For a test that waits the card write limit out on purpose. */
    private static final Duration SHORT_WAIT = Duration.ofMillis(500);

    @AfterEach
    void shutDown() {
        fixture.closeAll();
    }

    /** What the member-card tests and their neighbours share: a movable clock, recorded signals, members. */
    static final class Fixture {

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
                assertThat(Fixture.await(30, () -> {
                    var view = MemberCards.peers(cluster).snapshot();
                    return view.lookCompleted() && view.unverifiedCount() == 0;
                })).as("a completed cards look verifies every listed member").isTrue();
            }
            state.snapshot();
        } finally {
            state.close();
        }
    }

    /** Two keyed members on one clock, each with its own recorded signals. */
    private record Pair(PrivacyCluster a, PrivacyCluster b, Fixture.Metrics metricsA, Fixture.Metrics metricsB,
                        RecordingLogger logA) {
    }

    private Pair pair(ClusterKeys keysA, ClusterKeys keysB) {
        return pair(keysA, keysB, fixture.writeTimeout);
    }

    /** Only A gets {@code writeTimeoutOfA}: B writes while it joins, which is meant to succeed. */
    private Pair pair(ClusterKeys keysA, ClusterKeys keysB, Duration writeTimeoutOfA) {
        String name = TestMembers.uniqueName("cards");
        int first = FreePorts.consecutive(2);
        List<String> both = List.of("127.0.0.1:" + first, "127.0.0.1:" + (first + 1));
        var metricsA = new Fixture.Metrics();
        var metricsB = new Fixture.Metrics();
        var logA = new RecordingLogger();
        ClusterSecuritySettings settings = Fixture.settings(UnverifiedMemberAction.REFUSE);
        Duration otherwise = fixture.writeTimeout;
        fixture.writeTimeout = writeTimeoutOfA;
        PrivacyCluster a = fixture.keyed(name, first, both, keysA, settings, metricsA, logA, false);
        fixture.writeTimeout = otherwise;
        PrivacyCluster b = fixture.keyed(name, first + 1, both, keysB, settings, metricsB, new RecordingLogger(),
                false);
        assertThat(Fixture.awaitMembers(a, 2)).as("A sees B").isTrue();
        assertThat(Fixture.awaitMembers(b, 2)).as("B sees A").isTrue();
        assertThat(TestMembers.settled(30, a, b)).as("the members did not settle").isTrue();
        return new Pair(a, b, metricsA, metricsB, logA);
    }

    private Pair pair() {
        return pair(TestMembers.KEYS, TestMembers.KEYS);
    }

    private Pair pairWithShortWaitsOnA() {
        return pair(TestMembers.KEYS, TestMembers.KEYS, SHORT_WAIT);
    }

    // ---- what a card holds ---------------------------------------------------------------------------------

    @Test
    void aCardOpensKnowingOnlyTheLiveMemberUuid() {
        Pair pair = pair();
        UUID uuid = Fixture.uuidOf(pair.a());
        // A reader with the keys and a member UUID, and nothing else, finds and opens the card.
        String key = new KeyedNames(TestMembers.KEYS).mapKey(PrivacyCluster.MEMBER_CARD_MAP, uuid.toString());
        String stored = Fixture.cardMap(pair.b()).get(key);
        assertThat(stored).isNotNull();
        Opened opened = Sealer.builder(TestMembers.KEYS, PrivacyMetrics.none()).build()
                .open(PrivacyCluster.MEMBER_CARD_MAP, key, stored);
        assertThat(opened.outcome()).isEqualTo(Opened.Outcome.AUTHENTIC);

        Card card = Card.decode(opened.plaintext());
        assertThat(card).isNotNull();
        assertThat(card.member()).isEqualTo(uuid);
        assertThat(card.version()).isEqualTo(MemberCards.FORMAT_VERSION);
        assertThat(card.acceptedKeyIds()).containsExactly("test-cluster-1");
        assertThat(card.keyCheckValues()).containsOnlyKeys("test-cluster-1", "test-name-1");
        assertThat(card.keyCheckValues().get("test-cluster-1")).isEqualTo(
                KeyCheckValue.compute("test-cluster-1", TestMembers.KEYS.current().material()));
        assertThat(card.keyCheckValues().get("test-name-1")).isEqualTo(
                KeyCheckValue.compute("test-name-1", TestMembers.KEYS.nameKeyMaterial()));
        assertThat(card.highestPauseSequence()).isZero();
        assertThat(card.leaseEnd()).isEqualTo(fixture.clock.instant().plus(LEASE));
    }

    @Test
    void aCardMovedToAnotherMembersKeyDoesNotOpen() {
        Pair pair = pair();
        IMap<String, String> cards = Fixture.cardMap(pair.a());
        String keyA = pair.a().memberCards().orElseThrow().keyForTest(Fixture.uuidOf(pair.a()));
        String keyB = pair.a().memberCards().orElseThrow().keyForTest(Fixture.uuidOf(pair.b()));
        cards.set(keyB, cards.get(keyA));
        pair.a().memberCards().orElseThrow().tick();
        assertThat(pair.a().memberCards().orElseThrow().verifiedMembers()).containsExactly(Fixture.uuidOf(pair.a()));
        assertThat(pair.metricsA().count(Metric.CLUSTER_SEAL_TAMPER)).isEqualTo(1);
    }

    @Test
    void theCardsOfAClusterAreVerifiedAndTellTheRulesTheyFeed() {
        Pair pair = pair();
        MemberCards cards = pair.a().memberCards().orElseThrow();
        cards.tick();
        assertThat(cards.verifiedMembers()).containsExactlyInAnyOrder(Fixture.uuidOf(pair.a()),
                Fixture.uuidOf(pair.b()));
        assertThat(cards.unverifiedCount()).isZero();
        assertThat(cards.acceptedKeyIdsOfAllVerified()).containsExactly("test-cluster-1");
        assertThat(cards.highestReportedPauseSequence()).isZero();
        assertThat(pair.a().securityStatus().serving()).isTrue();

        pair.b().memberCards().orElseThrow().reportPauseSequence(() -> 7L);
        pair.b().memberCards().orElseThrow().publishNow();
        cards.tick();
        assertThat(cards.highestReportedPauseSequence()).isEqualTo(7L);
    }

    @Test
    void aCardIsRefreshedWhenHalfItsLeaseIsSpent() {
        Pair pair = pair();
        String key = pair.a().memberCards().orElseThrow().keyForTest(Fixture.uuidOf(pair.a()));
        String first = Fixture.cardMap(pair.a()).get(key);

        fixture.clock.advance(LEASE.dividedBy(2).minusSeconds(1));
        pair.a().memberCards().orElseThrow().tick();
        assertThat(Fixture.cardMap(pair.a()).get(key)).as("less than half spent").isEqualTo(first);

        fixture.clock.advance(Duration.ofSeconds(1));
        pair.a().memberCards().orElseThrow().tick();
        assertThat(Fixture.cardMap(pair.a()).get(key)).as("half spent").isNotEqualTo(first);
    }

    @Test
    void aPurposeKeyAddedLaterIsCarriedByTheNextCard() {
        Pair pair = pair();
        pair.a().memberCards().orElseThrow().addPurposeKey("test-link-1", Fixture.filled('l'));
        MemberCards reader = pair.b().memberCards().orElseThrow();
        String key = reader.keyForTest(Fixture.uuidOf(pair.a()));
        Opened opened = Sealer.builder(TestMembers.KEYS, PrivacyMetrics.none()).build()
                .open(PrivacyCluster.MEMBER_CARD_MAP, key, Fixture.cardMap(pair.b()).get(key));
        assertThat(Card.decode(opened.plaintext()).keyCheckValues()).containsKey("test-link-1");
        assertThat(Card.decode(opened.plaintext()).keyCheckValues().get("test-link-1"))
                .isEqualTo(KeyCheckValue.compute("test-link-1", Fixture.filled('l')));
    }

    @Test
    void theCardMapPassesItsBoundaryCheckAndTheCheckBites() {
        Pair pair = pair();
        var inputs = new Inputs(new KeyedNames(TestMembers.KEYS), null, null, null, null, null, null, null, null,
                null);
        IMap<Object, Object> contents = pair.a().instance().getMap(PrivacyCluster.MEMBER_CARD_MAP);
        var boundary = new MemberCardMapsBoundary();
        assertThat(contents.size()).isEqualTo(3);
        boundary.check(PrivacyCluster.MEMBER_CARD_MAP, contents, inputs);

        // A value that does not open, a sentinel anywhere but the reserved key, and a card under a foreign key.
        String sentinel = (String) contents.get(ClusterSentinel.KEY);
        String card = (String) contents.get(pair.a().memberCards().orElseThrow().keyForTest(Fixture.uuidOf(pair.a())));
        contents.put("planted", "not an envelope");
        assertThatThrownBy(() -> boundary.check(PrivacyCluster.MEMBER_CARD_MAP, contents, inputs))
                .isInstanceOf(AssertionError.class);
        contents.remove("planted");
        contents.put("planted", sentinel);
        assertThatThrownBy(() -> boundary.check(PrivacyCluster.MEMBER_CARD_MAP, contents, inputs))
                .isInstanceOf(AssertionError.class);
        contents.remove("planted");
        contents.put("planted", card);
        assertThatThrownBy(() -> boundary.check(PrivacyCluster.MEMBER_CARD_MAP, contents, inputs))
                .isInstanceOf(AssertionError.class);
        contents.remove("planted");
        boundary.check(PrivacyCluster.MEMBER_CARD_MAP, contents, inputs);
    }

    // ---- replay, deletion, strangers -------------------------------------------------------------------------

    @Test
    void aReplayedOldCardIsAcceptedOnlyUntilItsLeaseEnds() {
        Pair pair = pair();
        MemberCards cards = pair.a().memberCards().orElseThrow();
        UUID memberB = Fixture.uuidOf(pair.b());
        String key = cards.keyForTest(memberB);
        String old = Fixture.cardMap(pair.a()).get(key);

        fixture.clock.advance(Duration.ofSeconds(40));
        pair.b().memberCards().orElseThrow().tick();
        cards.tick();
        assertThat(Fixture.cardMap(pair.a()).get(key)).as("B refreshed its card").isNotEqualTo(old);

        Fixture.cardMap(pair.a()).set(key, old);
        cards.tick();
        assertThat(cards.verifiedMembers()).as("inside the replayed card's lease").contains(memberB);

        fixture.clock.advance(Duration.ofSeconds(26));
        cards.tick();
        assertThat(cards.verifiedMembers()).as("past the replayed card's lease").doesNotContain(memberB);
        assertThat(cards.unverifiedCount()).isEqualTo(1);
    }

    @Test
    void aDeletedCardMakesTheMemberUnverifiedAfterTheGrace() {
        Pair pair = pair();
        MemberCards cards = pair.a().memberCards().orElseThrow();
        Fixture.cardMap(pair.a()).delete(cards.keyForTest(Fixture.uuidOf(pair.b())));

        cards.tick();
        assertThat(cards.unverifiedCount()).isEqualTo(1);
        assertThat(pair.a().securityStatus().serving()).as("inside the grace").isTrue();

        fixture.clock.advance(GRACE.minusSeconds(1));
        cards.tick();
        assertThat(pair.a().securityStatus().serving()).as("one second before the grace ends").isTrue();

        fixture.clock.advance(Duration.ofSeconds(1));
        cards.tick();
        assertThat(pair.a().securityStatus().serving()).as("the grace is over").isFalse();
        assertThat(pair.a().securityStatus().reason()).isEqualTo(ClusterSecurityStatus.Reason.UNVERIFIED_MEMBER);
    }

    @Test
    void aCardForAUuidThatIsNotAMemberIsIgnored() {
        Pair pair = pair();
        MemberCards cards = pair.a().memberCards().orElseThrow();
        UUID stranger = UUID.randomUUID();
        Card card = new Card(stranger, MemberCards.FORMAT_VERSION, List.of("test-cluster-1"), Map.of(), 0L,
                fixture.clock.instant().plus(LEASE));
        Fixture.cardMap(pair.a()).set(cards.keyForTest(stranger), cards.sealForTest(stranger, card));

        cards.tick();
        assertThat(cards.verifiedMembers()).doesNotContain(stranger).hasSize(2);
        assertThat(cards.unverifiedCount()).isZero();
        assertThat(pair.a().securityStatus().memberCount()).isEqualTo(2);
    }

    @Test
    void aCardSealedForAnotherUuidUnderThisMembersKeyIsNotThisMembers() {
        Pair pair = pair();
        MemberCards cards = pair.a().memberCards().orElseThrow();
        UUID memberB = Fixture.uuidOf(pair.b());
        // An authentic card that names a different member, written under B's key.
        Card named = new Card(UUID.randomUUID(), MemberCards.FORMAT_VERSION, List.of("test-cluster-1"), Map.of(), 0L,
                fixture.clock.instant().plus(LEASE));
        Fixture.cardMap(pair.a()).set(cards.keyForTest(memberB), cards.sealForTest(memberB, named));

        cards.tick();
        assertThat(cards.verifiedMembers()).doesNotContain(memberB);
        assertThat(cards.unverifiedCount()).isEqualTo(1);
    }

    @Test
    void aForgedCardIsOneTamperCountHoweverOftenItIsLookedAt() {
        Pair pair = pair();
        MemberCards cards = pair.a().memberCards().orElseThrow();
        Fixture.cardMap(pair.a()).set(cards.keyForTest(Fixture.uuidOf(pair.b())), "dps1.test-cluster-1.not.a.card");

        cards.tick();
        cards.tick();
        cards.tick();
        assertThat(cards.unverifiedCount()).isEqualTo(1);
        assertThat(pair.metricsA().count(Metric.CLUSTER_SEAL_TAMPER)).isEqualTo(1);
    }

    // ---- review round: values that are not cards, locked keys, versions, skew ------------------------------

    /** A member without the key puts a non-String under every card key: the next look must not keep "serving". */
    @Test
    void aNonStringCardIsUnverifiedAndTheMemberStopsServingOnceTheGraceIsOver() {
        Pair pair = pair();
        MemberCards cards = pair.a().memberCards().orElseThrow();
        IMap<String, Object> raw = pair.b().instance().getMap(PrivacyCluster.MEMBER_CARD_MAP);
        for (UUID member : List.of(Fixture.uuidOf(pair.a()), Fixture.uuidOf(pair.b()))) {
            raw.put(cards.keyForTest(member), 42);
        }

        cards.tick();
        assertThat(pair.a().securityStatus().unverifiedCount()).isEqualTo(2);
        fixture.clock.advance(GRACE.multipliedBy(4));
        cards.tick();

        // A's tick republished its own card; B's is still the planted 42.
        assertThat(pair.a().securityStatus().serving()).isFalse();
        assertThatThrownBy(() -> new HazelcastScopeBudget(pair.a()).tryRead("CASE-1", "subject-1", 3))
                .isInstanceOf(ClusterOperationRefusedException.class);
    }

    @Test
    void aFailedLookNeverKeepsTheLastStatus() throws InterruptedException {
        Pair pair = pair();
        MemberCards cards = pair.a().memberCards().orElseThrow();
        cards.tick();
        assertThat(pair.a().securityStatus().serving()).isTrue();

        // On the executor, so a membership look still queued there cannot finish after it and write serving again.
        passOnExecutor(cards, () -> {
            throw new IllegalStateException("the cluster could not be read");
        });
        assertThat(Fixture.await(30, () -> !pair.a().securityStatus().serving())).isTrue();
        assertThat(pair.a().securityStatus().serving()).isFalse();
        assertThatThrownBy(pair.a()::servingInstance).isInstanceOf(ClusterOperationRefusedException.class);

        passOnExecutor(cards, () -> { });
        assertThat(Fixture.await(30, () -> pair.a().securityStatus().serving())).as("a good look serves again")
                .isTrue();
    }

    /** A member that locks the card key of another must not stall its refresh, its status or its close. */
    @Test
    @Timeout(120)
    void aLockedCardKeyDoesNotBlockTheRefreshAndTheMemberStopsServing() {
        Pair pair = pairWithShortWaitsOnA();
        MemberCards cards = pair.a().memberCards().orElseThrow();
        IMap<String, String> lockerView = Fixture.cardMap(pair.b());
        String keyA = cards.keyForTest(Fixture.uuidOf(pair.a()));
        lockerView.lock(keyA);

        fixture.clock.advance(GRACE.multipliedBy(4));
        pair.b().memberCards().orElseThrow().tick();
        long started = System.nanoTime();
        cards.tick();
        assertThat(Duration.ofNanos(System.nanoTime() - started)).as("the tick is bounded")
                .isLessThan(Duration.ofSeconds(30));

        assertThat(pair.a().securityStatus().serving()).isFalse();
        assertThatThrownBy(() -> new HazelcastScopeBudget(pair.a()).tryRead("CASE-1", "subject-1", 3))
                .isInstanceOf(ClusterOperationRefusedException.class);
        pair.a().close();
    }

    @Test
    void anAuthenticCardOfAnotherFormatVersionIsNotAVerifiedCard() {
        Pair pair = pair();
        MemberCards cards = pair.a().memberCards().orElseThrow();
        UUID memberB = Fixture.uuidOf(pair.b());
        Card other = new Card(memberB, MemberCards.FORMAT_VERSION + 1, List.of("test-cluster-1"), Map.of(), 0L,
                fixture.clock.instant().plus(LEASE));
        Fixture.cardMap(pair.a()).set(cards.keyForTest(memberB), cards.sealForTest(memberB, other));

        cards.tick();
        assertThat(cards.verifiedMembers()).doesNotContain(memberB);
        assertThat(cards.unverifiedCount()).isEqualTo(1);
    }

    @Test
    void aReaderWhoseClockRunsAheadByLessThanTheSkewToleranceKeepsAHealthyMember() {
        Pair pair = pair();
        MemberCards cards = pair.a().memberCards().orElseThrow();
        UUID memberB = Fixture.uuidOf(pair.b());
        Duration skew = ClusterSecuritySettings.DEFAULT_CLOCK_SKEW_TOLERANCE;

        // B's card runs out at LEASE; the reader is ahead by just under the tolerance.
        fixture.clock.advance(LEASE.plus(skew).minusSeconds(1));
        cards.tick();
        assertThat(cards.verifiedMembers()).as("inside lease plus tolerance").contains(memberB);

        fixture.clock.advance(Duration.ofSeconds(1));
        cards.tick();
        assertThat(cards.verifiedMembers()).as("past lease plus tolerance").doesNotContain(memberB);
    }

    // ---- review round 2: each half of the staleness check, ForkJoin threads, piled-up writes -----------------

    /** A look that never finishes: the member stops serving once a lease has gone by without one. */
    @Test
    @Timeout(120)
    void aLookThatHangsLeavesTheMemberNotServingAfterALease() throws Exception {
        Pair pair = pair();
        MemberCards cards = pair.a().memberCards().orElseThrow();
        fixture.clock.advance(Duration.ofSeconds(40));
        cards.publishNow();
        CountDownLatch entered = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        cards.lookFault = () -> {
            entered.countDown();
            try {
                release.await();
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
            }
        };
        Thread ticking = new Thread(cards::tick);
        ticking.start();
        try {
            assertThat(entered.await(30, TimeUnit.SECONDS)).isTrue();
            assertThat(pair.a().securityStatus().serving()).as("the card is fresh, the look is not old yet").isTrue();
            fixture.clock.advance(Duration.ofSeconds(20));
            assertThat(pair.a().securityStatus().serving()).as("no look for a lease").isFalse();
            assertThat(pair.a().securityStatus().reason()).isEqualTo(ClusterSecurityStatus.Reason.CARDS_UNAVAILABLE);
        } finally {
            release.countDown();
            ticking.join();
        }
    }

    /** The own card is still readable (inside the skew tolerance) but could not be refreshed for a lease. */
    @Test
    @Timeout(120)
    void aFailedPublishLeavesTheMemberNotServingEvenWhileItsOwnCardIsStillReadable() {
        Pair pair = pairWithShortWaitsOnA();
        MemberCards cards = pair.a().memberCards().orElseThrow();
        Fixture.cardMap(pair.b()).lock(cards.keyForTest(Fixture.uuidOf(pair.a())));

        fixture.clock.advance(LEASE.plusSeconds(1));
        cards.tick();

        assertThat(cards.verifiedMembers()).as("its own card is still readable").contains(Fixture.uuidOf(pair.a()));
        assertThat(pair.a().securityStatus().serving()).isFalse();
        assertThat(pair.a().securityStatus().reason()).isEqualTo(ClusterSecurityStatus.Reason.CARDS_UNAVAILABLE);
    }

    /** On a ForkJoinPool worker a plain future wait would be unbounded. */
    @Test
    @Timeout(120)
    void aTickOnACommonPoolThreadIsBoundedWhileTheCardKeyIsLocked() throws Exception {
        Pair pair = pairWithShortWaitsOnA();
        MemberCards cards = pair.a().memberCards().orElseThrow();
        Fixture.cardMap(pair.b()).lock(cards.keyForTest(Fixture.uuidOf(pair.a())));
        fixture.clock.advance(LEASE);

        CompletableFuture.runAsync(cards::tick).get(30, TimeUnit.SECONDS);
        assertThat(pair.a().securityStatus().serving()).isFalse();
    }

    /** Writes to a locked key queue at the owner: no new one is started while the last is outstanding. */
    @Test
    @Timeout(240)
    void atMostOneCardWriteIsOutstandingWhileTheCardKeyIsLocked() {
        Pair pair = pairWithShortWaitsOnA();
        MemberCards cards = pair.a().memberCards().orElseThrow();
        IMap<String, String> locker = Fixture.cardMap(pair.b());
        String keyA = cards.keyForTest(Fixture.uuidOf(pair.a()));
        locker.lock(keyA);
        fixture.clock.advance(LEASE.dividedBy(2));
        int before = cards.writesStarted();

        for (int i = 0; i < 11; i++) {
            cards.tick();
        }
        assertThat(cards.writesStarted() - before).as("writes started under the lock").isEqualTo(1);
        assertThat(cards.writeOutstanding()).isTrue();

        locker.unlock(keyA);
        assertThat(Fixture.await(30, () -> !cards.writeOutstanding())).as("the queued write completed").isTrue();
        cards.tick();
        assertThat(pair.a().securityStatus().serving()).as("the next tick publishes again").isTrue();
    }

    // ---- two wrappers of one instance ----------------------------------------------------------------------

    /** Two wrappers share one member and one registered sealer; the sealer's gate is the instance's, not the first's. */
    private PrivacyCluster[] twoWrappers() {
        String name = TestMembers.uniqueName("wrappers");
        int port = FreePorts.consecutive(1);
        Config config = PrivacyCluster.configure(ClusterMembership.tcpIp(name, List.of("127.0.0.1:" + port))
                .withPort(port).withInterface("127.0.0.1").toConfig());
        HazelcastInstance instance = Hazelcast.newHazelcastInstance(config);
        var environment = fixture.environment(new Fixture.Metrics(), new RecordingLogger());
        var settings = Fixture.settings(UnverifiedMemberAction.REFUSE);
        PrivacyCluster first = PrivacyCluster.using(instance, false, Duration.ofMinutes(1), TestMembers.KEYS,
                settings, environment);
        PrivacyCluster second = PrivacyCluster.using(instance, false, Duration.ofMinutes(1), TestMembers.KEYS,
                settings, environment);
        return new PrivacyCluster[] {first, second};
    }

    private static Sealer registeredSealer(PrivacyCluster wrapper) {
        return (Sealer) wrapper.instance().getUserContext().get("dataprism.cluster.sealer");
    }

    private static Map<String, Object> oversightEntries(PrivacyCluster wrapper) {
        return new HashMap<>(wrapper.instance().<String, Object>getMap(PrivacyCluster.OVERSIGHT_MAP));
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
     * One whole pass on the executor: it runs after every look queued before it, so a join look cannot overlap it and
     * judge what it read earlier after this pass has judged.
     */
    private static void tickOnExecutor(MemberCards cards) throws Exception {
        assertThat(cards.submitPass()).isTrue();
        cards.drainExecutorForTest();
    }

    /** The serving precondition of a resume is the instance's verdict, not the calling wrapper's alone. */
    @Test
    @Timeout(120)
    void aResumeOrEndScopeThroughAServingWrapperIsRefusedWhileAnotherWrapperOfTheInstanceDoesNotServe()
            throws InterruptedException {
        PrivacyCluster[] wrappers = twoWrappers();
        MemberCards faulty = wrappers[0].memberCards().orElseThrow();
        for (PrivacyCluster wrapper : wrappers) {
            wrapper.memberCards().orElseThrow().tick();
        }
        var state = new HazelcastOversightState(wrappers[1]);
        state.pauseTool("search");
        state.pauseScope("CASE-A");
        state.pauseAll();
        var index = new ScopeIdentityIndex(wrappers[1], PrivacyMetrics.none(), Duration.ofSeconds(10));

        // The pauses above wake the schedule, so a look may still be on the wrapper's executor; a hand-called tick
        // could be overtaken by it. A pass on the executor runs after every earlier look (single thread, FIFO).
        passOnExecutor(faulty, () -> {
            throw new IllegalStateException("the cluster could not be read");
        });
        assertThat(Fixture.await(30, () -> !wrappers[0].securityStatus().serving())).isTrue();
        assertThat(wrappers[0].securityStatus().serving()).isFalse();
        assertThat(wrappers[1].securityStatus().serving()).as("the calling wrapper alone would serve").isTrue();
        Map<String, Object> before = oversightEntries(wrappers[1]);

        assertThatThrownBy(() -> state.resumeTool("search")).isInstanceOf(ClusterOperationRefusedException.class);
        assertThatThrownBy(() -> state.resumeScope("CASE-A")).isInstanceOf(ClusterOperationRefusedException.class);
        assertThatThrownBy(state::resumeAll).isInstanceOf(ClusterOperationRefusedException.class);
        assertThatThrownBy(() -> index.endScope("CASE-A")).isInstanceOf(ClusterOperationRefusedException.class);
        assertThat(oversightEntries(wrappers[1])).as("nothing was written").isEqualTo(before);

        passOnExecutor(faulty, () -> { });
        assertThat(Fixture.await(30, () -> wrappers[0].securityStatus().serving())).isTrue();
        wrappers[1].memberCards().orElseThrow().tick();
        assertThat(wrappers[0].securityStatus().serving()).isTrue();
        assertThat(wrappers[1].securityStatus().serving()).isTrue();
        state.resumeTool("search");
        assertThat(state.toolPaused("search")).as("both serve, so the resume goes through").isFalse();
        assertThat(state.scopePaused("CASE-A")).isTrue();
        wrappers[1].close();
        wrappers[0].close();
    }

    /** A closed wrapper refuses whatever its serving siblings say. */
    @Test
    @Timeout(120)
    void aResumeThroughAClosedWrapperIsRefusedWhileASiblingServes() {
        PrivacyCluster[] wrappers = twoWrappers();
        for (PrivacyCluster wrapper : wrappers) {
            wrapper.memberCards().orElseThrow().tick();
        }
        var closedState = new HazelcastOversightState(wrappers[0]);
        var servingState = new HazelcastOversightState(wrappers[1]);
        servingState.pauseTool("search");
        wrappers[0].close();
        wrappers[1].memberCards().orElseThrow().tick();
        assertThat(wrappers[1].securityStatus().serving()).isTrue();
        Map<String, Object> before = oversightEntries(wrappers[1]);

        assertThatThrownBy(() -> closedState.resumeTool("search")).isInstanceOf(ClusterOperationRefusedException.class);
        assertThat(oversightEntries(wrappers[1])).as("nothing was written").isEqualTo(before);
        assertThat(servingState.toolPaused("search")).isTrue();
        wrappers[1].close();
    }

    @Test
    @Timeout(120)
    void closingTheFirstWrapperOfAnInstanceLeavesTheSecondServingAndItsSealedOperationsWorking() {
        PrivacyCluster[] wrappers = twoWrappers();
        Sealer registered = registeredSealer(wrappers[0]);
        assertThat(registered.seal(PrivacyCluster.IDENTITY_MAP, "k", new byte[] {1})).isNotNull();

        wrappers[0].close();
        fixture.clock.advance(LEASE.plusSeconds(1));
        wrappers[1].memberCards().orElseThrow().tick();

        assertThat(wrappers[1].securityStatus().serving()).isTrue();
        assertThat(registered.seal(PrivacyCluster.IDENTITY_MAP, "k", new byte[] {1}))
                .as("the sealer registered by the first wrapper").isNotNull();
        wrappers[1].close();
    }

    @Test
    @Timeout(120)
    void closingTheLastWrapperOfAnInstanceClosesTheGate() {
        PrivacyCluster[] wrappers = twoWrappers();
        Sealer registered = registeredSealer(wrappers[0]);
        wrappers[0].close();
        wrappers[1].close();

        assertThatThrownBy(() -> registered.seal(PrivacyCluster.IDENTITY_MAP, "k", new byte[] {1}))
                .isInstanceOf(ClusterOperationRefusedException.class);
    }

    // ---- review round 3 ---------------------------------------------------------------------------------------

    /** A wrapper that is still starting is not a serving owner of the instance's registered sealer. */
    @Test
    @Timeout(240)
    void aWrapperThatIsStillStartingDoesNotOpenTheInstanceGate() throws Exception {
        int port = FreePorts.consecutive(2);
        List<String> everyone = List.of("127.0.0.1:" + port, "127.0.0.1:" + (port + 1));
        Config config = TestMembers.quickBackups(PrivacyCluster.configure(ClusterMembership.tcpIp(TestMembers.uniqueName("starting"),
                        List.of("127.0.0.1:" + port))
                .withPort(port).withInterface("127.0.0.1").toConfig()));
        HazelcastInstance instance = Hazelcast.newHazelcastInstance(config);
        var environment = fixture.environment(new Fixture.Metrics(), new RecordingLogger());
        var settings = Fixture.settings(UnverifiedMemberAction.REFUSE);
        PrivacyCluster first = PrivacyCluster.using(instance, false, Duration.ofMinutes(1), TestMembers.KEYS,
                settings, environment);
        Sealer registered = registeredSealer(first);
        var blockedEnvironment = shortWriteEnvironment();
        HazelcastInstance outsider = Fixture.plain(config.getClusterName(), port + 1, everyone);
        // The outsider holds this member's card key, so the next wrapper's first card write waits and then fails.
        String cardKey = first.memberCards().orElseThrow().keyForTest(instance.getCluster().getLocalMember().getUuid());
        outsider.getMap(PrivacyCluster.MEMBER_CARD_MAP).lock(cardKey);
        first.close();

        CompletableFuture<Object> second = CompletableFuture.supplyAsync(() -> {
            try {
                return PrivacyCluster.using(instance, false, Duration.ofMinutes(1), TestMembers.KEYS, settings,
                        blockedEnvironment);
            } catch (RuntimeException failed) {
                return failed;
            }
        });
        while (!second.isDone()) {
            assertThatThrownBy(() -> registered.seal(PrivacyCluster.IDENTITY_MAP, "k", new byte[] {1}))
                    .as("while the second wrapper is starting").isInstanceOf(ClusterOperationRefusedException.class);
        }
        assertThat(second.get()).as("its first card write failed").isInstanceOf(RuntimeException.class);
        assertThatThrownBy(() -> registered.seal(PrivacyCluster.IDENTITY_MAP, "k", new byte[] {1}))
                .isInstanceOf(ClusterOperationRefusedException.class);
    }

    @Test
    void aClosedWrapperRefusesAtOnce() {
        PrivacyCluster[] wrappers = twoWrappers();
        assertThat(wrappers[0].servingInstance()).isNotNull();
        wrappers[0].close();
        assertThatThrownBy(wrappers[0]::servingInstance).isInstanceOf(ClusterOperationRefusedException.class);
        assertThat(wrappers[1].servingInstance()).isNotNull();
    }

    /** The sentinel is rewritten while absent; under a lock the writes must not pile up at the owner. */
    @Test
    @Timeout(240)
    void atMostOneSentinelWriteIsOutstandingWhileTheSentinelKeyIsLockedAndDeleted() {
        Pair pair = pairWithShortWaitsOnA();
        MemberCards cards = pair.a().memberCards().orElseThrow();
        IMap<String, Object> lockerView = pair.b().instance().getMap(PrivacyCluster.MEMBER_CARD_MAP);
        lockerView.lock(ClusterSentinel.KEY);
        lockerView.delete(ClusterSentinel.KEY);
        int before = cards.sentinelWritesStarted();

        for (int i = 0; i < 8; i++) {
            cards.tick();
        }
        assertThat(cards.sentinelWritesStarted() - before).isEqualTo(1);
        assertThat(cards.sentinelWriteOutstanding()).isTrue();
        assertThat(pair.a().securityStatus().serving()).as("unknown is not serving").isFalse();

        lockerView.unlock(ClusterSentinel.KEY);
        assertThat(Fixture.await(30, () -> !cards.sentinelWriteOutstanding())).isTrue();
        cards.tick();
        assertThat(pair.a().securityStatus().serving()).isTrue();
    }

    /** A key added while a card write is under way is not in that card: the next tick must publish again. */
    @Test
    void aPurposeKeyAddedDuringACardWriteIsPublishedByTheNextTick() {
        Pair pair = pair();
        MemberCards cards = pair.a().memberCards().orElseThrow();
        UUID memberA = Fixture.uuidOf(pair.a());
        String key = cards.keyForTest(memberA);
        boolean[] added = new boolean[1];
        cards.afterCardBuilt = () -> {
            if (!added[0]) {
                added[0] = true;
                cards.addPurposeKey("test-link-1", Fixture.filled('l'));
            }
        };

        fixture.clock.advance(LEASE.dividedBy(2));
        cards.tick();
        cards.afterCardBuilt = () -> { };
        cards.tick();

        Opened opened = Sealer.builder(TestMembers.KEYS, PrivacyMetrics.none()).build()
                .open(PrivacyCluster.MEMBER_CARD_MAP, key, Fixture.cardMap(pair.b()).get(key));
        assertThat(Card.decode(opened.plaintext()).keyCheckValues()).containsKey("test-link-1");
    }

    // ---- review round 4: one gate and one card for an instance ------------------------------------------------

    private Card cardOf(PrivacyCluster wrapper) {
        UUID member = wrapper.instance().getCluster().getLocalMember().getUuid();
        String key = new KeyedNames(TestMembers.KEYS).mapKey(PrivacyCluster.MEMBER_CARD_MAP, member.toString());
        String stored = (String) wrapper.instance().getMap(PrivacyCluster.MEMBER_CARD_MAP).get(key);
        Opened opened = Sealer.builder(TestMembers.KEYS, PrivacyMetrics.none()).build()
                .open(PrivacyCluster.MEMBER_CARD_MAP, key, stored);
        return Card.decode(opened.plaintext());
    }

    /** Two wrappers with different policies and an outsider past both graces: there is one gate, and it is closed. */
    @Test
    @Timeout(240)
    void theStoresOfEveryWrapperRefuseWheneverTheInstanceGateRefuses() {
        int port = FreePorts.consecutive(2);
        List<String> everyone = List.of("127.0.0.1:" + port, "127.0.0.1:" + (port + 1));
        Config config = PrivacyCluster.configure(ClusterMembership.tcpIp(TestMembers.uniqueName("policies"),
                        List.of("127.0.0.1:" + port))
                .withPort(port).withInterface("127.0.0.1").toConfig());
        HazelcastInstance instance = Hazelcast.newHazelcastInstance(config);
        var environment = fixture.environment(new Fixture.Metrics(), new RecordingLogger());
        PrivacyCluster refusing = PrivacyCluster.using(instance, false, Duration.ofMinutes(1), TestMembers.KEYS,
                Fixture.settings(UnverifiedMemberAction.REFUSE), environment);
        PrivacyCluster alerting = PrivacyCluster.using(instance, false, Duration.ofMinutes(1), TestMembers.KEYS,
                Fixture.settings(UnverifiedMemberAction.ALERT), environment);
        HazelcastInstance outsider = Fixture.plain(config.getClusterName(), port + 1, everyone);
        assertThat(Fixture.awaitMembers(refusing, 2)).isTrue();
        // The partitions move to the joiner after it joined; do not look while they still do.
        assertThat(Fixture.await(30, () -> instance.getPartitionService().isClusterSafe())).isTrue();

        for (PrivacyCluster wrapper : List.of(refusing, alerting)) {
            wrapper.memberCards().orElseThrow().tick();
        }
        fixture.clock.advance(GRACE.plusSeconds(1));
        for (PrivacyCluster wrapper : List.of(refusing, alerting)) {
            wrapper.memberCards().orElseThrow().tick();
        }

        assertThat(alerting.securityStatus().serving()).as("its own policy alone would serve").isTrue();
        for (PrivacyCluster wrapper : List.of(refusing, alerting)) {
            assertThatThrownBy(() -> new HazelcastScopeBudget(wrapper).tryRead("CASE-1", "subject-1", 3))
                    .isInstanceOf(ClusterOperationRefusedException.class);
            assertThatThrownBy(wrapper::servingInstance).isInstanceOf(ClusterOperationRefusedException.class);
        }
        outsider.shutdown();
        assertThat(Fixture.awaitMembers(refusing, 1)).isTrue();
        for (PrivacyCluster wrapper : List.of(refusing, alerting)) {
            wrapper.memberCards().orElseThrow().tick();
        }
        assertThat(refusing.servingInstance()).isNotNull();
        assertThat(alerting.servingInstance()).isNotNull();
    }

    @Test
    void aWrapperThatHasNotStartedRefusesNextToOneThatServes() {
        PrivacyCluster[] wrappers = twoWrappers();
        PrivacyCluster unstarted = PrivacyCluster.wrap(wrappers[0].instance(), false, Duration.ofMinutes(1),
                TestMembers.KEYS, false);
        assertThat(wrappers[0].servingInstance()).isNotNull();
        assertThatThrownBy(unstarted::servingInstance).isInstanceOf(ClusterOperationRefusedException.class);
        unstarted.close();
    }

    @Test
    @Timeout(240)
    void thePurposeKeysOfAllWrappersAreOnTheOneCardAndNoRefreshDropsOne() {
        PrivacyCluster[] wrappers = twoWrappers();
        wrappers[0].memberCards().orElseThrow().addPurposeKey("test-link-a", Fixture.filled('a'));
        wrappers[1].memberCards().orElseThrow().addPurposeKey("test-link-b", Fixture.filled('b'));
        assertThat(cardOf(wrappers[0]).keyCheckValues()).containsKeys("test-link-a", "test-link-b");

        for (int refresh = 0; refresh < 2; refresh++) {
            for (PrivacyCluster wrapper : wrappers) {
                fixture.clock.advance(LEASE.dividedBy(2));
                wrapper.memberCards().orElseThrow().tick();
                assertThat(cardOf(wrapper).keyCheckValues()).as("after a refresh by a wrapper")
                        .containsKeys("test-link-a", "test-link-b");
            }
        }
    }

    @Test
    void theReportedPauseSequenceOfAnInstanceNeverGoesDown() {
        PrivacyCluster[] wrappers = twoWrappers();
        long[] first = {7L};
        wrappers[0].memberCards().orElseThrow().reportPauseSequence(() -> first[0]);
        wrappers[1].memberCards().orElseThrow().reportPauseSequence(() -> 3L);

        wrappers[1].memberCards().orElseThrow().publishNow();
        assertThat(cardOf(wrappers[1]).highestPauseSequence()).as("the other wrapper's refresh").isEqualTo(7L);
        first[0] = 2L;
        wrappers[0].memberCards().orElseThrow().publishNow();
        assertThat(cardOf(wrappers[0]).highestPauseSequence()).as("a lower report").isEqualTo(7L);
        wrappers[0].close();
        wrappers[1].memberCards().orElseThrow().publishNow();
        assertThat(cardOf(wrappers[1]).highestPauseSequence()).as("after the reporter closed").isEqualTo(7L);
    }

    @Test
    @Timeout(240)
    void closingOneWrapperKeepsTheDeclarationsOfTheOtherAndClosingTheLastStopsTheCard() {
        PrivacyCluster[] wrappers = twoWrappers();
        wrappers[0].memberCards().orElseThrow().addPurposeKey("test-link-a", Fixture.filled('a'));
        wrappers[1].memberCards().orElseThrow().addPurposeKey("test-link-b", Fixture.filled('b'));

        wrappers[0].close();
        wrappers[1].memberCards().orElseThrow().publishNow();
        assertThat(cardOf(wrappers[1]).keyCheckValues()).containsKey("test-link-b").doesNotContainKey("test-link-a");

        MemberCards last = wrappers[1].memberCards().orElseThrow();
        int writes = last.writesStarted();
        wrappers[1].close();
        fixture.clock.advance(LEASE);
        last.tick();
        assertThat(last.writesStarted()).as("the card is no longer refreshed").isEqualTo(writes);
    }

    // ---- review round 5: pruning, the order of registration, the initial status --------------------------------

    /** Outsiders that come with fresh UUIDs and leave garbage must not be remembered for ever. */
    @Test
    @Timeout(240)
    void whatIsRememberedAboutDepartedMembersIsPruned() throws Exception {
        int port = FreePorts.consecutive(4);
        List<String> everyone = List.of("127.0.0.1:" + port, "127.0.0.1:" + (port + 1), "127.0.0.1:" + (port + 2),
                "127.0.0.1:" + (port + 3));
        PrivacyCluster a = fixture.keyed(TestMembers.uniqueName("pruning"), port, everyone, TestMembers.KEYS,
                Fixture.settings(UnverifiedMemberAction.ALERT), new Fixture.Metrics(), new RecordingLogger(), true);
        MemberCards cards = a.memberCards().orElseThrow();
        String clusterName = a.instance().getConfig().getClusterName();
        for (int round = 1; round <= 3; round++) {
            HazelcastInstance outsider = Fixture.plain(clusterName, port + round, everyone);
            assertThat(Fixture.awaitMembers(a, 2)).isTrue();
            String key = cards.keyForTest(outsider.getCluster().getLocalMember().getUuid());
            outsider.getMap(PrivacyCluster.MEMBER_CARD_MAP).put(key, "x".repeat(10_000));
            tickOnExecutor(cards);
            assertThat(cards.rejectedMembers()).as("while it is there").hasSize(1);
            outsider.shutdown();
            assertThat(Fixture.awaitMembers(a, 1)).isTrue();
            tickOnExecutor(cards);
            Fixture.cardMap(a).delete(key);
        }
        assertThat(cards.rejectedMembers()).as("only live members are remembered").isEmpty();
    }

    @Test
    void theCountedDisagreementsOfADepartedMemberAreForgotten() {
        Pair pair = pair(Fixture.keys("test-cluster-1", 'c', "k0", 'x'), Fixture.keys("test-cluster-1", 'c', "k0", 'y'));
        MemberCards cards = pair.a().memberCards().orElseThrow();
        cards.tick();
        assertThat(cards.mismatchesCountedSize()).isEqualTo(1);

        pair.b().close();
        assertThat(Fixture.awaitMembers(pair.a(), 1)).isTrue();
        cards.tick();
        assertThat(cards.mismatchesCountedSize()).isZero();
    }

    /** A wrapper whose first card write is blocked is not yet an owner of the gate: the serving one decides. */
    @Test
    @Timeout(240)
    void aWrapperBlockedInStartDoesNotCloseTheGateOfAServingWrapper() throws Exception {
        int port = FreePorts.consecutive(2);
        List<String> everyone = List.of("127.0.0.1:" + port, "127.0.0.1:" + (port + 1));
        Config config = TestMembers.quickBackups(PrivacyCluster.configure(ClusterMembership.tcpIp(TestMembers.uniqueName("blocked"),
                        List.of("127.0.0.1:" + port))
                .withPort(port).withInterface("127.0.0.1").toConfig()));
        HazelcastInstance instance = Hazelcast.newHazelcastInstance(config);
        var environment = fixture.environment(new Fixture.Metrics(), new RecordingLogger());
        var settings = Fixture.settings(UnverifiedMemberAction.ALERT);
        PrivacyCluster serving = PrivacyCluster.using(instance, false, Duration.ofMinutes(1), TestMembers.KEYS,
                settings, environment);
        Sealer registered = registeredSealer(serving);
        var blockedEnvironment = shortWriteEnvironment();
        HazelcastInstance outsider = Fixture.plain(config.getClusterName(), port + 1, everyone);
        String cardKey = serving.memberCards().orElseThrow()
                .keyForTest(instance.getCluster().getLocalMember().getUuid());
        outsider.getMap(PrivacyCluster.MEMBER_CARD_MAP).lock(cardKey);

        CompletableFuture<Object> second = CompletableFuture.supplyAsync(() -> {
            try {
                return PrivacyCluster.using(instance, false, Duration.ofMinutes(1), TestMembers.KEYS, settings,
                        blockedEnvironment);
            } catch (RuntimeException failed) {
                return failed;
            }
        });
        while (!second.isDone()) {
            assertThat(registered.seal(PrivacyCluster.IDENTITY_MAP, "k", new byte[] {1}))
                    .as("while the second wrapper is blocked in start").isNotNull();
        }
        assertThat(second.get()).isInstanceOf(RuntimeException.class);
        assertThat(PrivacyCluster.liveWrapperCount(instance)).as("only the serving wrapper is live").isEqualTo(1);
    }

    // ---- a slow first write at start-up ------------------------------------------------------------------

    /** The write bound of the slow-start tests: far below how long the fault holds the key. */
    private static final Duration SHORT_WRITE_BOUND = Duration.ofMillis(300);
    /** How long the fault holds the key: well over the write bound, well under the start-up bound. */
    private static final long FAULT_MILLIS = 1500;

    private PrivacyCluster.Environment shortWriteEnvironment() {
        return new PrivacyCluster.Environment(fixture.clock, new Fixture.Metrics(), new RecordingLogger().logger(),
                Duration.ofHours(1), SHORT_WRITE_BOUND);
    }

    /** One member that holds no wrapper yet. */
    private HazelcastInstance loneInstance(String prefix, String backupTimeoutMillis) {
        int port = FreePorts.consecutive(1);
        Config config = PrivacyCluster.configure(ClusterMembership.tcpIp(TestMembers.uniqueName(prefix),
                List.of("127.0.0.1:" + port)).withPort(port).withInterface("127.0.0.1").toConfig());
        if (backupTimeoutMillis != null) {
            config.setProperty("hazelcast.operation.backup.timeout.millis", backupTimeoutMillis);
        }
        return Hazelcast.newHazelcastInstance(config);
    }

    /** Set when the write to the held key has been started, so a test can prove it began under the hold. */
    private final AtomicBoolean writeBeganUnderHold = new AtomicBoolean();

    @AfterEach
    void clearWriteHook() {
        ClusterSentinel.afterWriteStarted = key -> { };
    }

    /**
     * Holds {@code key} from another thread (a lock is owned by a thread, so the thread that starts the wrapper
     * would pass through its own lock), as a member that is mid-migration or holding a lock would, so that a write
     * to it does not finish. When {@code release}, the hold ends {@link #FAULT_MILLIS} after the write to the key
     * has actually been started, from the same thread, so the write begins under the hold however slow the host.
     */
    private ScheduledExecutorService holdKey(HazelcastInstance instance, String key, boolean release) {
        IMap<String, Object> cards = instance.getMap(PrivacyCluster.MEMBER_CARD_MAP);
        var holder = Executors.newSingleThreadScheduledExecutor();
        try {
            holder.submit(() -> cards.lock(key)).get(30, TimeUnit.SECONDS);
        } catch (Exception failed) {
            throw new IllegalStateException(failed);
        }
        writeBeganUnderHold.set(false);
        ClusterSentinel.afterWriteStarted = written -> {
            if (written.equals(key) && writeBeganUnderHold.compareAndSet(false, true) && release) {
                holder.schedule(() -> cards.unlock(key), FAULT_MILLIS, TimeUnit.MILLISECONDS);
            }
        };
        return holder;
    }

    /**
     * A write that Hazelcast has not completed within the write bound (a lost backup acknowledgement during the
     * join-time migration completes only when Hazelcast's own backup timeout, 5 s by default, has gone by) must not
     * make a member refuse to start: the first card write is given Hazelcast's own bound on top.
     */
    @Test
    @Timeout(240)
    void aFirstCardWriteThatOutlastsTheWriteBoundButFinishesStillStartsTheMember() {
        HazelcastInstance instance = loneInstance("slowcard", null);
        String cardKey = new KeyedNames(TestMembers.KEYS).mapKey(PrivacyCluster.MEMBER_CARD_MAP,
                instance.getCluster().getLocalMember().getUuid().toString());
        var releaser = holdKey(instance, cardKey, true);
        try {
            PrivacyCluster member = PrivacyCluster.using(instance, false, Duration.ofMinutes(1), TestMembers.KEYS,
                    Fixture.settings(UnverifiedMemberAction.REFUSE), shortWriteEnvironment());

            assertThat(writeBeganUnderHold).as("the write began while the key was held").isTrue();
            assertThat(member.securityStatus().serving()).as("serving once its card is published and verified")
                    .isTrue();
            assertThat(member.memberCards().orElseThrow().verifiedMembers())
                    .containsExactly(instance.getCluster().getLocalMember().getUuid());
            member.close();
        } finally {
            releaser.shutdownNow();
        }
    }

    /** The same slow write, for the sentinel a first member writes before its card. */
    @Test
    @Timeout(240)
    void aSentinelWriteThatOutlastsTheWriteBoundButFinishesStillStartsTheMember() {
        HazelcastInstance instance = loneInstance("slowsentinel", null);
        var releaser = holdKey(instance, ClusterSentinel.KEY, true);
        try {
            PrivacyCluster member = PrivacyCluster.using(instance, false, Duration.ofMinutes(1), TestMembers.KEYS,
                    Fixture.settings(UnverifiedMemberAction.REFUSE), shortWriteEnvironment());

            assertThat(writeBeganUnderHold).as("the write began while the key was held").isTrue();
            assertThat(member.securityStatus().serving()).isTrue();
            member.close();
        } finally {
            releaser.shutdownNow();
        }
    }

    /** The start-up bound is longer, not unbounded: a write that never finishes still refuses the member. */
    @Test
    @Timeout(240)
    void aFirstCardWriteThatNeverFinishesStillRefusesTheMemberAndItDoesNotServe() {
        HazelcastInstance instance = loneInstance("stuckcard", "500");
        String cardKey = new KeyedNames(TestMembers.KEYS).mapKey(PrivacyCluster.MEMBER_CARD_MAP,
                instance.getCluster().getLocalMember().getUuid().toString());
        var releaser = holdKey(instance, cardKey, false);
        try {
            assertThatThrownBy(() -> PrivacyCluster.using(instance, false, Duration.ofMinutes(1), TestMembers.KEYS,
                    Fixture.settings(UnverifiedMemberAction.REFUSE), shortWriteEnvironment()))
                    .isInstanceOf(IllegalStateException.class)
                    .hasMessage("a member card write did not finish in time");
            assertThat(PrivacyCluster.liveWrapperCount(instance)).isZero();
        } finally {
            releaser.shutdownNow();
        }
    }

    /** The start-up bound is the write bound, plus Hazelcast's backup timeout from the member's own settings. */
    @Test
    void theStartUpWriteBoundIsTheWriteBoundPlusHazelcastsBackupTimeoutPlusASweep() {
        HazelcastInstance defaults = loneInstance("bounddefault", null);
        HazelcastInstance tuned = loneInstance("boundtuned", "1500");
        var environment = shortWriteEnvironment();
        PrivacyCluster first = PrivacyCluster.using(defaults, false, Duration.ofMinutes(1), TestMembers.KEYS,
                Fixture.settings(UnverifiedMemberAction.REFUSE), environment);
        PrivacyCluster second = PrivacyCluster.using(tuned, false, Duration.ofMinutes(1), TestMembers.KEYS,
                Fixture.settings(UnverifiedMemberAction.REFUSE), environment);

        Duration sweep = ClusterSentinel.BACKUP_SWEEP_ALLOWANCE;
        assertThat(first.memberCards().orElseThrow().startupWriteBound())
                .isEqualTo(SHORT_WRITE_BOUND.plusMillis(5000).plus(sweep));
        assertThat(second.memberCards().orElseThrow().startupWriteBound())
                .isEqualTo(SHORT_WRITE_BOUND.plusMillis(1500).plus(sweep));
        first.close();
        second.close();
    }

    /** A huge backup timeout neither overflows the bound nor makes it effectively unbounded; below zero is zero. */
    @Test
    void aHugeOrNegativeBackupTimeoutIsClampedInTheStartUpWriteBound() {
        Duration ceilingBound = SHORT_WRITE_BOUND.plus(ClusterSentinel.BACKUP_TIMEOUT_CEILING)
                .plus(ClusterSentinel.BACKUP_SWEEP_ALLOWANCE);
        Duration zeroBound = SHORT_WRITE_BOUND.plus(ClusterSentinel.BACKUP_SWEEP_ALLOWANCE);
        var environment = shortWriteEnvironment();
        for (var expected : Map.of(String.valueOf(Long.MAX_VALUE), ceilingBound, "1000000000000000", ceilingBound,
                "0", zeroBound, "-5", zeroBound).entrySet()) {
            PrivacyCluster member = PrivacyCluster.using(loneInstance("boundclamp", expected.getKey()), false,
                    Duration.ofMinutes(1), TestMembers.KEYS, Fixture.settings(UnverifiedMemberAction.REFUSE),
                    environment);
            assertThat(member.memberCards().orElseThrow().startupWriteBound()).as(expected.getKey())
                    .isEqualTo(expected.getValue());
            member.close();
        }
    }

    @Test
    void aWrapperThatHasNotStartedIsNotServing() {
        PrivacyCluster[] wrappers = twoWrappers();
        PrivacyCluster unstarted = PrivacyCluster.wrap(wrappers[0].instance(), false, Duration.ofMinutes(1),
                TestMembers.KEYS, false);
        assertThat(unstarted.memberCards().orElseThrow().status().serving()).isFalse();
        unstarted.close();
    }

    /** A look that is under way when the wrapper closes must not bring a closed wrapper back to serving. */
    @Test
    @Timeout(120)
    void aLookThatFinishesAfterCloseDoesNotMakeTheClosedWrapperServe() throws Exception {
        PrivacyCluster[] wrappers = twoWrappers();
        MemberCards cards = wrappers[0].memberCards().orElseThrow();
        CountDownLatch inLook = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        cards.lookFault = () -> {
            inLook.countDown();
            try {
                release.await();
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
            }
        };
        Thread ticking = new Thread(cards::tick);
        ticking.start();
        try {
            assertThat(inLook.await(30, TimeUnit.SECONDS)).isTrue();
            wrappers[0].close();
        } finally {
            release.countDown();
            ticking.join();
        }
        assertThat(cards.status().serving()).isFalse();
        assertThatThrownBy(wrappers[0]::servingInstance).isInstanceOf(ClusterOperationRefusedException.class);
    }

    // ---- the serialisation filter and a migration-time error -----------------------------------------------------

    /** Throws what a member answers with when the member list changed under a migration. */
    static final class ThrowsPartitionStateMismatch
            implements EntryProcessor<String, String, Object> {
        @Override
        public Object process(Map.Entry<String, String> entry) {
            throw new PartitionStateVersionMismatchException(3, 4);
        }
    }

    /**
     * Hazelcast answers a migration operation with this exception "when the cluster member list changes during
     * migration", and the master expects it (it then retries). It travels as a Java-serialised error reply, so a
     * filter that refuses it turns a prompt failure into a lost reply that lasts until the migration timeout.
     */
    @Test
    @Timeout(120)
    void aPartitionStateMismatchRaisedByAnotherMemberReachesTheCallerThroughTheFilter() {
        PrivacyCluster[] members = TestMembers.pair(TestMembers.uniqueName("mismatch-filter"), OptionalInt.empty());
        try {
            assertThat(Fixture.await(30, () -> members[0].instance().getPartitionService().isClusterSafe())).isTrue();
            HazelcastInstance owner = members[1].instance();
            String[] key = new String[1];
            assertThat(Fixture.await(30, () -> {
                for (int i = 0; i < 10_000; i++) {
                    String candidate = "mismatch-" + i;
                    if (members[0].instance().getPartitionService().getPartition(candidate).getOwner()
                            .equals(owner.getCluster().getLocalMember())) {
                        key[0] = candidate;
                        return true;
                    }
                }
                return false;
            })).isTrue();

            IMap<String, String> map = members[0].instance().getMap(PrivacyCluster.IDENTITY_MAP);
            Throwable thrown = catchThrowable(() -> map.executeOnKey(key[0], new ThrowsPartitionStateMismatch()));

            boolean reached = false;
            for (Throwable cause = thrown; cause != null; cause = cause.getCause()) {
                reached |= cause instanceof PartitionStateVersionMismatchException;
            }
            assertThat(reached).as("the caller saw the owner's exception").isTrue();
        } finally {
            TestMembers.close(members);
        }
    }

    // ---- disagreeing keys ------------------------------------------------------------------------------------

    @Test
    void aCardWithADifferentKeyCheckValueCountsTamperAndStopsServing() {
        // Both hold current k1 (so each opens the other's card) and a previous key under the id k0 with
        // different material: the card's check value for k0 disagrees with the reader's.
        Pair pair = pair(Fixture.keys("test-cluster-1", 'c', "k0", 'x'), Fixture.keys("test-cluster-1", 'c', "k0", 'y'));
        MemberCards cards = pair.a().memberCards().orElseThrow();

        cards.tick();
        cards.tick();
        assertThat(pair.a().securityStatus().serving()).isFalse();
        assertThat(pair.a().securityStatus().reason()).isEqualTo(ClusterSecurityStatus.Reason.KEY_CHECK_MISMATCH);
        assertThat(pair.metricsA().count(Metric.CLUSTER_SEAL_TAMPER)).as("counted once").isEqualTo(1);
        assertThatThrownBy(pair.a()::servingInstance).isInstanceOf(ClusterOperationRefusedException.class);
    }

    // ---- a duplicate live UUID --------------------------------------------------------------------------------

    /** Starts a plain member with a chosen UUID, as an attacker with the jar would (spike Q6). */
    private static HazelcastInstance startWithUuid(Config config, UUID uuid) {
        return HazelcastInstanceFactory.newHazelcastInstance(config, null, new DefaultNodeContext() {
            @Override
            public NodeExtension createNodeExtension(Node node) {
                return new DefaultNodeExtension(node) {
                    @Override
                    public UUID createMemberUuid() {
                        return uuid;
                    }
                };
            }
        });
    }

    /**
     * Task 219 answer 6: a member that joins with the UUID of a live member does not join; each takes the other for
     * itself and both stay clusters of one. So the live member list never holds the UUID twice, and a card for that
     * UUID is the one live member's card, counted once.
     */
    @Test
    void aDuplicateLiveUuidNeverJoinsAndIsNeverACountedAsASecondVerifiedMember() throws Exception {
        String name = TestMembers.uniqueName("dupe");
        int first = FreePorts.consecutive(2);
        List<String> both = List.of("127.0.0.1:" + first, "127.0.0.1:" + (first + 1));
        PrivacyCluster a = fixture.keyed(name, first, both, TestMembers.KEYS,
                Fixture.settings(UnverifiedMemberAction.REFUSE), new Fixture.Metrics(), new RecordingLogger(), false);
        CountDownLatch joined = new CountDownLatch(1);
        a.instance().getCluster().addMembershipListener(new MembershipListener() {
            @Override
            public void memberAdded(MembershipEvent event) {
                joined.countDown();
            }

            @Override
            public void memberRemoved(MembershipEvent event) {
            }
        });
        Config impostorConfig = new Config().setClusterName(name);
        impostorConfig.getJetConfig().setEnabled(false);
        impostorConfig.setProperty("hazelcast.phone.home.enabled", "false");
        impostorConfig.getNetworkConfig().setPort(first + 1).setPortAutoIncrement(false);
        impostorConfig.getNetworkConfig().getJoin().getAutoDetectionConfig().setEnabled(false);
        impostorConfig.getNetworkConfig().getJoin().getMulticastConfig().setEnabled(false);
        impostorConfig.getNetworkConfig().getJoin().getTcpIpConfig().setEnabled(true).setMembers(both);
        impostorConfig.getNetworkConfig().getInterfaces().setEnabled(true).addInterface("127.0.0.1");
        impostorConfig.setProperty("hazelcast.socket.bind.any", "false");
        HazelcastInstance impostor = startWithUuid(impostorConfig, Fixture.uuidOf(a));
        try {
            assertThat(joined.await(5, TimeUnit.SECONDS)).as("the impostor never joins").isFalse();
            MemberCards cards = a.memberCards().orElseThrow();
            cards.tick();
            assertThat(a.instance().getCluster().getMembers()).hasSize(1);
            assertThat(cards.verifiedMembers()).containsExactly(Fixture.uuidOf(a));
            assertThat(a.securityStatus().memberCount()).isEqualTo(1);
            assertThat(a.securityStatus().unverifiedCount()).isZero();
        } finally {
            impostor.shutdown();
        }
    }

    @Test
    void theStatusTextNamesNoUuidNoAddressAndNoKey() {
        Pair pair = pair();
        Fixture.cardMap(pair.a()).delete(pair.a().memberCards().orElseThrow().keyForTest(Fixture.uuidOf(pair.b())));
        fixture.clock.advance(GRACE);
        pair.a().memberCards().orElseThrow().tick();
        String text = pair.a().securityStatus().text() + " " + pair.a().securityStatus();
        assertThat(text).contains("not serving");
        assertThat(text).doesNotContain(Fixture.uuidOf(pair.a()).toString()).doesNotContain(Fixture.uuidOf(pair.b()).toString())
                .doesNotContain("127.0.0.1").doesNotContain("test-cluster-1").doesNotContain("test-name-1");
    }

    // ---- 228: card v2, the per-instance card-write protocol, the instance tracker ------------------------------

    private static PauseDocument.Doc cardDoc(long sequence, String... tools) {
        java.util.Map<PauseDocument.Id, PauseDocument.Target> elements = new java.util.HashMap<>();
        for (int i = 0; i < tools.length; i++) {
            elements.put(new PauseDocument.Id(0, i + 1), PauseDocument.Target.tool(tools[i]));
        }
        return new PauseDocument.Doc(sequence, 0, 0, "i", elements, java.util.Set.of());
    }

    @Test
    void theDigestIsIndependentOfTheOrderInWhichElementsAndTombstonesWereAdded() {
        java.util.Map<PauseDocument.Id, PauseDocument.Target> first = new java.util.LinkedHashMap<>();
        java.util.Map<PauseDocument.Id, PauseDocument.Target> second = new java.util.LinkedHashMap<>();
        for (int i = 1; i <= 20; i++) {
            first.put(new PauseDocument.Id(i * 31L, -i), PauseDocument.Target.tool("t" + i));
        }
        for (int i = 20; i >= 1; i--) {
            second.put(new PauseDocument.Id(i * 31L, -i), PauseDocument.Target.tool("t" + i));
        }
        java.util.Set<PauseDocument.Id> tombstonesOne = new java.util.LinkedHashSet<>(java.util.List.of(
                new PauseDocument.Id(5, 5), new PauseDocument.Id(-1, 9), new PauseDocument.Id(3, -3)));
        java.util.Set<PauseDocument.Id> tombstonesTwo = new java.util.LinkedHashSet<>(java.util.List.of(
                new PauseDocument.Id(3, -3), new PauseDocument.Id(5, 5), new PauseDocument.Id(-1, 9)));
        assertThat(new PauseDocument.Doc(1, 0, 0, "a", first, tombstonesOne).digest())
                .isEqualTo(new PauseDocument.Doc(9, 3, 7, "b", second, tombstonesTwo).digest());
    }

    @Test
    void aChangeThatAddsOnlyATombstoneChangesTheDigestAndTheCountsKeepAnIdThatMovesBetweenTheListsApart() {
        PauseDocument.Id id = new PauseDocument.Id(0, 1);
        PauseDocument.Doc element = new PauseDocument.Doc(1, 0, 0, "i", java.util.Map.of(id,
                PauseDocument.Target.tool("a")), java.util.Set.of());
        PauseDocument.Doc withTombstone = new PauseDocument.Doc(1, 0, 0, "i", element.elements(),
                java.util.Set.of(id));
        PauseDocument.Doc onlyTombstone = new PauseDocument.Doc(1, 0, 0, "i", java.util.Map.of(),
                java.util.Set.of(id));
        assertThat(withTombstone.digest()).isNotEqualTo(element.digest());
        assertThat(element.digest()).as("elements {a} against tombstones {a}").isNotEqualTo(onlyTombstone.digest());
        assertThat(PauseDocument.Digest.EMPTY).isNotEqualTo(element.digest());
    }

    @Test
    void aVersionOneCardDoesNotOpenAsACardAndItsMemberReadsUnverified() throws Exception {
        Pair pair = pair();
        MemberCards cards = pair.a().memberCards().orElseThrow();
        UUID memberB = Fixture.uuidOf(pair.b());
        // The version-1 layout: no card sequence and no digest.
        java.io.ByteArrayOutputStream bytes = new java.io.ByteArrayOutputStream();
        java.io.DataOutputStream out = new java.io.DataOutputStream(bytes);
        out.writeUTF("dpcard");
        out.writeInt(1);
        out.writeUTF(memberB.toString());
        out.writeLong(fixture.clock.instant().plus(LEASE).toEpochMilli());
        out.writeLong(0L);
        out.writeInt(1);
        out.writeUTF("test-cluster-1");
        out.writeInt(0);
        String key = cards.keyForTest(memberB);
        Fixture.cardMap(pair.a()).set(key, Sealer.builder(TestMembers.KEYS, PrivacyMetrics.none()).build()
                .seal(PrivacyCluster.MEMBER_CARD_MAP, key, bytes.toByteArray()));

        cards.tick();

        assertThat(cards.verifiedMembers()).doesNotContain(memberB);
        assertThat(cards.unverifiedCount()).isEqualTo(1);
        assertThat(MemberCards.peers(pair.a()).snapshot().unverifiedCount()).isEqualTo(1);
    }

    @Test
    void aMemberWithNoDocumentPublishesANoDocumentCardThatVerifiesItAndIsAbsentFromThePeerDigests() {
        Pair pair = pair();
        MemberCards cards = pair.a().memberCards().orElseThrow();
        cards.tick();

        Card card = Card.decode(Sealer.builder(TestMembers.KEYS, PrivacyMetrics.none()).build()
                .open(PrivacyCluster.MEMBER_CARD_MAP, cards.keyForTest(Fixture.uuidOf(pair.b())),
                        Fixture.cardMap(pair.a()).get(cards.keyForTest(Fixture.uuidOf(pair.b())))).plaintext());
        assertThat(card.pauseDigest()).as("the no-document marker, never Digest(empty)").isNull();
        assertThat(cards.verifiedMembers()).contains(Fixture.uuidOf(pair.b()));
        PauseDocument.PeerView view = MemberCards.peers(pair.a()).snapshot();
        assertThat(view.peerDigests()).as("a valid no-document card carries no digest").isEmpty();
        assertThat(view.unverifiedCount()).isZero();
        assertThat(view.lookCompleted()).isTrue();
    }

    @Test
    void aChangeOfTheReportedDigestPublishesACardBeforeHalfLeaseAndNeverTwoWritesAtOnce() {
        Pair pair = pair();
        MemberCards cards = pair.a().memberCards().orElseThrow();
        MemberCards.Declarations declarations = MemberCards.declarations(pair.a().instance());
        int before = cards.writesStarted();
        PauseDocument.Digest digest = cardDoc(1, "a").digest();

        declarations.report(digest);

        assertThat(Fixture.await(30, () -> cards.writesStarted() == before + 1 && !cards.writeOutstanding()))
                .as("the notice wakes the schedule, which writes the card").isTrue();
        Card written = cardOf(pair.a());
        assertThat(written.pauseDigest()).isEqualTo(digest);
        // No change since, and half a lease has not passed: nothing more is written.
        cards.tick();
        assertThat(cards.writesStarted()).isEqualTo(before + 1);
    }

    @Test
    void severalChangesWhileAWriteIsHeldProduceExactlyOneFurtherWriteWithTheLatestDigestAndSequence() {
        Pair pair = pair();
        MemberCards cards = pair.a().memberCards().orElseThrow();
        MemberCards.Declarations declarations = MemberCards.declarations(pair.a().instance());
        IMap<String, String> locker = Fixture.cardMap(pair.b());
        String keyA = cards.keyForTest(Fixture.uuidOf(pair.a()));
        locker.lock(keyA);
        int before = cards.writesStarted();
        long sequenceBefore = cardOf(pair.a()).cardSequence();

        declarations.report(cardDoc(1, "a").digest());
        // The write is counted after the flag is taken, on the wrapper's executor: wait for both.
        assertThat(Fixture.await(30, () -> cards.writeOutstanding() && cards.writesStarted() - before == 1)).isTrue();
        PauseDocument.Digest latest = cardDoc(3, "a", "b", "c").digest();
        declarations.report(cardDoc(2, "a", "b").digest());
        declarations.report(latest);
        cards.tick();
        assertThat(cards.writesStarted() - before).as("never two writes at once").isEqualTo(1);
        assertThat(declarations.marked()).as("the mark is held for the next pass").isTrue();

        locker.unlock(keyA);
        assertThat(Fixture.await(30, () -> !cards.writeOutstanding() && cards.writesStarted() - before == 2))
                .as("exactly one further write").isTrue();
        Card card = cardOf(pair.a());
        assertThat(card.pauseDigest()).isEqualTo(latest);
        assertThat(card.cardSequence()).isGreaterThan(sequenceBefore + 1);
    }

    @Test
    void cardNewnessAReplayedOlderCardReadsAsNoValidCardAnEqualOneStaysValidAndANewerOneIsAccepted() {
        Pair pair = pair();
        MemberCards a = pair.a().memberCards().orElseThrow();
        MemberCards b = pair.b().memberCards().orElseThrow();
        MemberCards.Declarations declarationsB = MemberCards.declarations(pair.b().instance());
        String keyB = a.keyForTest(Fixture.uuidOf(pair.b()));
        PauseDocument.Digest digest = cardDoc(1, "a").digest();
        a.tick();
        String noDocument = Fixture.cardMap(pair.a()).get(keyB);

        declarationsB.report(digest);
        assertThat(Fixture.await(30, () -> b.writesStarted() >= 2 && !b.writeOutstanding())).isTrue();
        a.tick();
        assertThat(MemberCards.peers(pair.a()).snapshot().peerDigests()).containsEntry(Fixture.uuidOf(pair.b()),
                digest);
        a.tick();
        assertThat(MemberCards.peers(pair.a()).snapshot().peerDigests()).as("an equal card is the same card")
                .containsEntry(Fixture.uuidOf(pair.b()), digest);

        // The older, no-document card replayed: it records nothing and reads as no valid card.
        Fixture.cardMap(pair.a()).set(keyB, noDocument);
        a.tick();
        assertThat(MemberCards.peers(pair.a()).snapshot().peerDigests())
                .containsEntry(Fixture.uuidOf(pair.b()), PauseDocument.Digest.NONE);
    }

    @Test
    void aTrackedPeerWhoseCardIsDeletedReadsAsNoValidCardWhileItStaysListed() {
        Pair pair = pair();
        MemberCards a = pair.a().memberCards().orElseThrow();
        MemberCards.Declarations declarationsB = MemberCards.declarations(pair.b().instance());
        a.tick();
        declarationsB.report(cardDoc(1, "a").digest());
        MemberCards b = pair.b().memberCards().orElseThrow();
        assertThat(Fixture.await(30, () -> b.writesStarted() >= 2 && !b.writeOutstanding())).isTrue();
        a.tick();
        assertThat(MemberCards.peers(pair.a()).snapshot().peerDigests()).containsKey(Fixture.uuidOf(pair.b()));

        Fixture.cardMap(pair.a()).delete(a.keyForTest(Fixture.uuidOf(pair.b())));
        a.tick();

        assertThat(MemberCards.peers(pair.a()).snapshot().peerDigests())
                .containsEntry(Fixture.uuidOf(pair.b()), PauseDocument.Digest.NONE);
        assertThat(MemberCards.peers(pair.a()).snapshot().unverifiedCount()).isEqualTo(1);
    }

    @Test
    void aCardAlreadyExpiredWhenFirstSeenIsNeverTrackedValidOrAcceptedEvenIfTheClockGoesBack() {
        Pair pair = pair();
        MemberCards a = pair.a().memberCards().orElseThrow();
        UUID memberB = Fixture.uuidOf(pair.b());
        String keyB = a.keyForTest(memberB);
        // B's card is replaced by a card that is already outside its lease.
        Card expired = new Card(memberB, MemberCards.FORMAT_VERSION, List.of("test-cluster-1"),
                java.util.Map.of(), 0L, 900L, null, fixture.clock.instant().minus(LEASE).minusSeconds(60));
        Fixture.cardMap(pair.a()).set(keyB, a.sealForTest(memberB, expired));

        a.tick();
        PauseDocument.PeerView view = MemberCards.peers(pair.a()).snapshot();
        assertThat(view.peerDigests()).as("not tracked").doesNotContainKey(memberB);
        assertThat(view.unverifiedCount()).isEqualTo(1);

        // The clock goes back by more than a lease: the same card reads as inside its wall-clock lease, but its
        // first sighting is recorded as expired, so it is still never valid.
        fixture.clock.advance(Duration.ofSeconds(-1).multipliedBy(LEASE.toSeconds() + 120));
        a.tick();
        view = MemberCards.peers(pair.a()).snapshot();
        assertThat(view.peerDigests()).doesNotContainKey(memberB);
        assertThat(view.unverifiedCount()).isEqualTo(1);
        fixture.clock.advance(Duration.ofSeconds(LEASE.toSeconds() + 120));
    }

    @Test
    void aWrapperWithDifferentSettingsIsRefusedWithTheSettingsMismatchCodeAndIsClosed() {
        String name = TestMembers.uniqueName("settings");
        int port = FreePorts.consecutive(1);
        Config config = PrivacyCluster.configure(ClusterMembership.tcpIp(name, List.of("127.0.0.1:" + port))
                .withPort(port).withInterface("127.0.0.1").toConfig());
        HazelcastInstance instance = Hazelcast.newHazelcastInstance(config);
        var environment = fixture.environment(new Fixture.Metrics(), new RecordingLogger());
        var settings = Fixture.settings(UnverifiedMemberAction.REFUSE);
        PrivacyCluster first = PrivacyCluster.using(instance, false, Duration.ofMinutes(1), TestMembers.KEYS,
                settings, environment);
        String cardBefore = (String) instance.getMap(PrivacyCluster.MEMBER_CARD_MAP)
                .get(first.memberCards().orElseThrow().keyForTest(Fixture.uuidOf(first)));
        Object mainBefore = instance.getUserContext().get(HazelcastOversightState.MAIN_DOCUMENT_CONTEXT_KEY);
        int writesBefore = first.memberCards().orElseThrow().writesStarted();

        ClusterSecuritySettings otherLease = new ClusterSecuritySettings(LEASE.plusSeconds(10),
                settings.clockSkewTolerance(), settings.unverifiedMemberAction(), settings.unverifiedMemberGrace(),
                true)
                .withTrustedNetwork(true, List.of(), true);
        assertThatThrownBy(() -> PrivacyCluster.using(instance, false, Duration.ofMinutes(1), TestMembers.KEYS,
                otherLease, environment)).isInstanceOf(PrivacyClusterRefusal.class)
                .satisfies(e -> assertThat(((PrivacyClusterRefusal) e).code())
                        .isEqualTo(PrivacyClusterRefusal.Code.CLUSTER_SETTINGS_MISMATCH));
        ClusterSecuritySettings otherSkew = new ClusterSecuritySettings(LEASE, Duration.ofSeconds(1),
                settings.unverifiedMemberAction(), settings.unverifiedMemberGrace(), true)
                .withTrustedNetwork(true, List.of(), true);
        assertThatThrownBy(() -> PrivacyCluster.using(instance, false, Duration.ofMinutes(1), TestMembers.KEYS,
                otherSkew, environment)).isInstanceOf(PrivacyClusterRefusal.class)
                .satisfies(e -> assertThat(((PrivacyClusterRefusal) e).code())
                        .isEqualTo(PrivacyClusterRefusal.Code.CLUSTER_SETTINGS_MISMATCH));

        assertThat(instance.getMap(PrivacyCluster.MEMBER_CARD_MAP)
                .get(first.memberCards().orElseThrow().keyForTest(Fixture.uuidOf(first))))
                .as("the first wrapper's card is unchanged").isEqualTo(cardBefore);
        assertThat(first.memberCards().orElseThrow().writesStarted())
                .as("no card write was started by a refused wrapper").isEqualTo(writesBefore);
        assertThat(PrivacyCluster.liveWrapperCount(instance)).as("the refused wrappers are closed, not live")
                .isEqualTo(1);
        assertThat(instance.getUserContext().get(HazelcastOversightState.MAIN_DOCUMENT_CONTEXT_KEY))
                .as("the main document is unchanged (no refused wrapper made one)").isSameAs(mainBefore);
        // The same values with other purpose keys start.
        PrivacyCluster third = PrivacyCluster.using(instance, false, Duration.ofMinutes(1), TestMembers.KEYS,
                settings, environment);
        third.memberCards().orElseThrow().addPurposeKey("test-link-9", Fixture.filled('9'));
        third.close();
        first.close();
    }

    @Test
    void closingAWrapperThatNeverStartedCreatesNoDeclarations() {
        Pair pair = pair();
        HazelcastInstance instance = pair.a().instance();
        instance.getUserContext().remove("dataprism.cluster.card.declarations");
        pair.a().memberCards().orElseThrow().close();
        assertThat(MemberCards.declarationsIfAny(instance)).isNull();
    }

    @Test
    void aValueThatIsNotALongSupplierUnderTheNanoClockKeyMakesTheFirstStartThrowAndRecordsNothing() {
        String name = TestMembers.uniqueName("badnano");
        int port = FreePorts.consecutive(1);
        Config config = PrivacyCluster.configure(ClusterMembership.tcpIp(name, List.of("127.0.0.1:" + port))
                .withPort(port).withInterface("127.0.0.1").toConfig());
        config.getUserContext().put(MemberCards.NANO_CLOCK_CONTEXT_KEY, "not a clock");
        HazelcastInstance instance = Hazelcast.newHazelcastInstance(config);
        var environment = fixture.environment(new Fixture.Metrics(), new RecordingLogger());

        assertThatThrownBy(() -> PrivacyCluster.using(instance, false, Duration.ofMinutes(1), TestMembers.KEYS,
                Fixture.settings(UnverifiedMemberAction.REFUSE), environment))
                .isInstanceOf(IllegalStateException.class).isNotInstanceOf(PrivacyClusterRefusal.class);
        MemberCards.Declarations declarations = MemberCards.declarationsIfAny(instance);
        assertThat(declarations == null || declarations.clocks() == null).isTrue();
        assertThat(instance.getMap(PrivacyCluster.MEMBER_CARD_MAP).keySet()).as("no card write").hasSize(1);
    }

    @Test
    void anInjectedNanoClockIsTheInstanceClockAndTheFirstLooksTimeIsReadFromIt() {
        String name = TestMembers.uniqueName("nanokey");
        int port = FreePorts.consecutive(1);
        Config config = PrivacyCluster.configure(ClusterMembership.tcpIp(name, List.of("127.0.0.1:" + port))
                .withPort(port).withInterface("127.0.0.1").toConfig());
        long[] now = {Long.MAX_VALUE - 5_000_000_000L};
        config.getUserContext().put(MemberCards.NANO_CLOCK_CONTEXT_KEY, (java.util.function.LongSupplier) () -> now[0]);
        HazelcastInstance instance = Hazelcast.newHazelcastInstance(config);
        var environment = fixture.environment(new Fixture.Metrics(), new RecordingLogger());
        PrivacyCluster wrapper = PrivacyCluster.using(instance, false, Duration.ofMinutes(1), TestMembers.KEYS,
                Fixture.settings(UnverifiedMemberAction.REFUSE), environment);

        assertThat(MemberCards.declarationsIfAny(instance).clocks().nanos().getAsLong()).isEqualTo(now[0]);
        assertThat(MemberCards.peers(wrapper).snapshot().lookAgeNanos()).as("read from the injected clock")
                .isZero();
        now[0] += 7_000_000_000L;
        assertThat(MemberCards.peers(wrapper).snapshot().lookAgeNanos()).isEqualTo(7_000_000_000L);
        wrapper.close();
    }

    @Test
    void aStartThatEndsWithAnErrorLeavesTheLiveSetStopsItsExecutorAndAllowsALaterWrapperToStart() {
        String name = TestMembers.uniqueName("starterror");
        int port = FreePorts.consecutive(1);
        Config config = PrivacyCluster.configure(ClusterMembership.tcpIp(name, List.of("127.0.0.1:" + port))
                .withPort(port).withInterface("127.0.0.1").toConfig());
        HazelcastInstance instance = Hazelcast.newHazelcastInstance(config);
        var environment = fixture.environment(new Fixture.Metrics(), new RecordingLogger());
        var settings = Fixture.settings(UnverifiedMemberAction.REFUSE);
        ClusterSentinel.afterWriteStarted = key -> {
            if (!ClusterSentinel.KEY.equals(key)) {
                throw new AssertionError("injected");
            }
        };
        try {
            assertThatThrownBy(() -> PrivacyCluster.using(instance, false, Duration.ofMinutes(1), TestMembers.KEYS,
                    settings, environment)).isInstanceOf(AssertionError.class);
        } finally {
            ClusterSentinel.afterWriteStarted = key -> { };
        }
        MemberCards.Declarations declarations = MemberCards.declarationsIfAny(instance);
        assertThat(declarations.live).isEmpty();
        assertThat(declarations.clocks()).as("the tentative record is cleared").isNull();
        // The injected error ends the start after the card write was attached; that write clears the flag when it
        // completes. Wait for that, so the later wrapper starts with no write outstanding and its own write stamps it.
        assertThat(Fixture.await(30, () -> !declarations.writeOutstanding()))
                .as("the abandoned start's card write has completed").isTrue();

        PrivacyCluster later = PrivacyCluster.using(instance, false, Duration.ofMinutes(1), TestMembers.KEYS,
                settings, environment);
        assertThat(later.securityStatus().serving()).isTrue();
        later.close();
    }

    @Test
    void aThrowBeforeTheCardReachesHazelcastClearsTheFlagSetsTheMarkAndTheNextPassWritesACard() {
        Pair pair = pair();
        MemberCards cards = pair.a().memberCards().orElseThrow();
        MemberCards.Declarations declarations = MemberCards.declarations(pair.a().instance());
        fixture.clock.advance(LEASE.dividedBy(2));
        cards.afterCardBuilt = () -> {
            throw new IllegalStateException("injected at the build");
        };
        cards.tick();
        assertThat(cards.writeOutstanding()).as("the flag is clear").isFalse();
        assertThat(declarations.marked()).as("the mark is set").isTrue();

        cards.afterCardBuilt = () -> { };
        int before = cards.writesStarted();
        cards.tick();
        assertThat(cards.writesStarted()).isEqualTo(before + 1);
        assertThat(Fixture.await(30, () -> !cards.writeOutstanding())).isTrue();
        assertThat(declarations.marked()).isFalse();
    }

    @Test
    void aThrowOrAnErrorInTheStampingLoopLeavesTheFlagClearTheMarkSetAndTheNextPassWritesACard() {
        Pair pair = pair();
        MemberCards cards = pair.a().memberCards().orElseThrow();
        MemberCards.Declarations declarations = MemberCards.declarations(pair.a().instance());
        for (java.util.function.Supplier<Throwable> failure : List.<java.util.function.Supplier<Throwable>>of(() -> new IllegalStateException("injected"),
                () -> new AssertionError("injected"))) {
            declarations.stampingFault = () -> {
                Throwable t = failure.get();
                if (t instanceof Error error) {
                    throw error;
                }
                throw (RuntimeException) t;
            };
            fixture.clock.advance(LEASE.dividedBy(2));
            cards.tick();
            assertThat(Fixture.await(30, () -> !cards.writeOutstanding())).as("the flag is clear").isTrue();
            assertThat(declarations.marked()).as("the mark is set").isTrue();
            declarations.stampingFault = () -> { };
            int before = cards.writesStarted();
            cards.tick();
            assertThat(cards.writesStarted()).isEqualTo(before + 1);
            assertThat(Fixture.await(30, () -> !cards.writeOutstanding())).isTrue();
        }
    }

    @Test
    @Timeout(240)
    void aCardBuiltBeforeAPauseLandsIsFollowedByACardWithTheDigestOfTheDocumentAfterIt() throws Exception {
        PrivacyCluster[] wrappers = twoWrappers();
        MemberCards cards = wrappers[0].memberCards().orElseThrow();
        HazelcastOversightState state = new HazelcastOversightState(wrappers[0]);
        CountDownLatch built = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        PauseDocument.Digest atStart = state.document().heldDigest();
        // Holds a card built from the document as it is before the pause, until the pause has landed.
        cards.afterCardBuilt = () -> {
            built.countDown();
            try {
                release.await(60, TimeUnit.SECONDS);
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
            }
        };
        Thread writer = new Thread(cards::publishNow);
        writer.start();
        try {
            assertThat(built.await(30, TimeUnit.SECONDS)).isTrue();
            state.pauseTool("p");
            assertThat(state.document().heldDigest()).as("the pause moved the held digest").isNotEqualTo(atStart);
            assertThat(cardOf(wrappers[0]).pauseDigest()).as("the card is stale while the write is held")
                    .isNotEqualTo(state.document().heldDigest());
            release.countDown();
            assertThat(Fixture.await(30, () -> {
                if (state.document().heldDigest().equals(cardOf(wrappers[0]).pauseDigest())) {
                    return true;
                }
                cards.submitPass();
                return false;
            })).as("the card reaches the held digest").isTrue();
        } finally {
            release.countDown();
            writer.join();
            cards.afterCardBuilt = () -> { };
            state.close();
            wrappers[1].close();
            wrappers[0].close();
        }
    }

    @Test
    @Timeout(240)
    void aCardCarriesTheNoDocumentMarkerUntilAMainDocumentExistsThenTheDigestOfWhatItHolds() {
        PrivacyCluster[] wrappers = twoWrappers();
        assertThat(cardOf(wrappers[0]).pauseDigest()).as("no HazelcastOversightState yet").isNull();

        HazelcastOversightState state = new HazelcastOversightState(wrappers[0]);
        try {
            state.pauseTool("p");
            assertThat(state.toolPaused("p")).isTrue();
            // A card may still be the one built before the pause landed (a digest the document held earlier). If the
            // pause's pass found that write in flight it writes nothing and leaves the mark for the next pass, which
            // this fixture's one-hour tick never runs; so each poll submits that pass, as the one-second production
            // tick does. The card must then reach the held digest, which is read inside the wait.
            MemberCards cards = wrappers[0].memberCards().orElseThrow();
            assertThat(Fixture.await(30, () -> {
                PauseDocument.Digest card = cardOf(wrappers[0]).pauseDigest();
                if (card != null && card.equals(state.document().heldDigest())) {
                    return true;
                }
                cards.submitPass();
                return false;
            })).as("the next card carries the document's digest").isTrue();
            assertThat(cardOf(wrappers[0]).pauseDigest()).isEqualTo(state.document().heldDigest());
        } finally {
            state.close();
            wrappers[1].close();
            wrappers[0].close();
        }
    }

    @Test
    @Timeout(240)
    void aSecondWrapperUsesTheSameMainDocumentAndNoCardEverShowsALowerSequenceOrASmallerDigest() {
        PrivacyCluster[] wrappers = twoWrappers();
        HazelcastOversightState first = new HazelcastOversightState(wrappers[0]);
        try {
            first.pauseTool("p");
            assertThat(first.toolPaused("p")).isTrue();
            assertThat(awaitCard(wrappers[0],
                    card -> first.document().heldDigest().equals(card.pauseDigest()))).isTrue();
            for (int i = 0; i < 3; i++) {
                first.pauseTool("w" + i);
                assertThat(awaitCard(wrappers[0],
                        card -> first.document().heldDigest().equals(card.pauseDigest()))).isTrue();
            }
            long sequence = cardOf(wrappers[0]).cardSequence();
            PauseDocument.Digest withP = first.document().heldDigest();

            HazelcastOversightState second = new HazelcastOversightState(wrappers[1]);
            try {
                assertThat(second.document()).as("the instance's one main document").isSameAs(first.document());
                assertThat(second.toolPaused("p")).isTrue();
                wrappers[1].memberCards().orElseThrow().publishNow();
                Card afterSecond = cardOf(wrappers[1]);
                assertThat(afterSecond.cardSequence()).isGreaterThan(sequence);
                assertThat(afterSecond.pauseDigest()).isEqualTo(withP);

                first.close();
                second.pauseTool("q");
                assertThat(awaitCard(wrappers[0], card -> card.pauseDigest() != null
                        && !card.pauseDigest().equals(withP)
                        && card.pauseDigest().equals(second.document().heldDigest())))
                        .as("after either wrapper merges {p, q} the card carries Digest({p, q})").isTrue();
                assertThat(cardOf(wrappers[0]).pauseDigest()).isEqualTo(second.document().heldDigest());
                assertThat(cardOf(wrappers[0]).cardSequence()).isGreaterThan(afterSecond.cardSequence());
            } finally {
                second.close();
            }
        } finally {
            first.close();
            wrappers[1].close();
            wrappers[0].close();
        }
    }

    /**
     * Waits until the stored card satisfies {@code wanted} with no write outstanding. A pass that met a write in flight
     * leaves the mark for the next one, which this fixture's one-hour tick never runs, so each poll submits a pass.
     */
    private boolean awaitCard(PrivacyCluster wrapper, Predicate<Card> wanted) {
        MemberCards cards = wrapper.memberCards().orElseThrow();
        return Fixture.await(30, () -> {
            if (wanted.test(cardOf(wrapper)) && !cards.writeOutstanding()) {
                return true;
            }
            cards.submitPass();
            return false;
        });
    }

    /** The tick that started the held write; it returns when the write completes or its wait times out. */
    private CompletableFuture<Void> heldTick;

    /** Holds a card write of A in flight by locking its card key from B, and returns the key. */
    private String holdAWriteOfA(Pair pair) {
        MemberCards cards = pair.a().memberCards().orElseThrow();
        String keyA = cards.keyForTest(Fixture.uuidOf(pair.a()));
        Fixture.cardMap(pair.b()).lock(keyA);
        fixture.clock.advance(LEASE.dividedBy(2));
        int before = cards.writesStarted();
        heldTick = CompletableFuture.runAsync(cards::tick);
        assertThat(Fixture.await(30, () -> cards.writesStarted() > before)).as("the write was started").isTrue();
        assertThat(cards.writeOutstanding()).as("a write is held in flight").isTrue();
        return keyA;
    }

    @Test
    @Timeout(240)
    void publishNowCalledWhileAWriteIsHeldWaitsForItAndThenWritesACardCarryingTheCurrentState() throws Exception {
        Pair pair = pair();
        MemberCards cards = pair.a().memberCards().orElseThrow();
        String keyA = holdAWriteOfA(pair);
        int before = cards.writesStarted();
        CompletableFuture<Void> waiting = CompletableFuture.runAsync(cards::publishNow);

        assertThat(Fixture.await(2, waiting::isDone)).as("it does not return while the write is held").isFalse();
        Fixture.cardMap(pair.b()).unlock(keyA);

        waiting.get(60, TimeUnit.SECONDS);
        heldTick.get(30, TimeUnit.SECONDS);
        assertThat(cards.writesStarted() - before).as("the held write, then its own").isEqualTo(1);
        assertThat(cards.writeOutstanding()).isFalse();
    }

    @Test
    @Timeout(240)
    void publishNowThrowsWhenTheHeldWriteOutlastsTheWriteTimeoutAndItNeverClearsTheOtherWritesFlag() {
        Pair pair = pairWithShortWaitsOnA();
        MemberCards cards = pair.a().memberCards().orElseThrow();
        String keyA = holdAWriteOfA(pair);
        try {
            assertThatThrownBy(cards::publishNow).isInstanceOf(IllegalStateException.class);
            assertThat(cards.writeOutstanding()).as("the other write's flag is untouched").isTrue();
        } finally {
            Fixture.cardMap(pair.b()).unlock(keyA);
        }
        assertThat(Fixture.await(30, () -> !cards.writeOutstanding())).isTrue();
        heldTick.join();
    }

    @Test
    @Timeout(240)
    void anInterruptedPublishNowWaitRestoresTheInterruptFlagThrowsAndChangesNeitherTheFlagNorTheMark()
            throws Exception {
        Pair pair = pair();
        MemberCards cards = pair.a().memberCards().orElseThrow();
        MemberCards.Declarations declarations = MemberCards.declarations(pair.a().instance());
        String keyA = holdAWriteOfA(pair);
        boolean markBefore = declarations.marked();
        AtomicBoolean interruptedAfter = new AtomicBoolean();
        AtomicBoolean threw = new AtomicBoolean();
        Thread waiter = new Thread(() -> {
            try {
                cards.publishNow();
            } catch (IllegalStateException interrupted) {
                threw.set(true);
            }
            interruptedAfter.set(Thread.currentThread().isInterrupted());
        });
        waiter.start();
        assertThat(Fixture.await(10, () -> waiter.getState() == Thread.State.TIMED_WAITING
                || waiter.getState() == Thread.State.WAITING)).as("the waiter is waiting").isTrue();
        waiter.interrupt();
        waiter.join(30_000);

        assertThat(threw.get()).isTrue();
        assertThat(interruptedAfter.get()).as("the interrupt flag is set again").isTrue();
        assertThat(cards.writeOutstanding()).isTrue();
        assertThat(declarations.marked()).isEqualTo(markBefore);
        Fixture.cardMap(pair.b()).unlock(keyA);
        assertThat(Fixture.await(30, () -> !cards.writeOutstanding())).isTrue();
        heldTick.get(30, TimeUnit.SECONDS);
    }

    private final ScheduledExecutorService keyHolder = Executors.newSingleThreadScheduledExecutor(task -> {
        Thread thread = new Thread(task, "key-holder");
        thread.setDaemon(true);
        return thread;
    });

    /** Locks a key from another thread of the same instance, so a card write by the test thread is held. */
    private void holdKey(HazelcastInstance instance, String key) {
        try {
            keyHolder.submit(() -> instance.getMap(PrivacyCluster.MEMBER_CARD_MAP).lock(key)).get(30, TimeUnit.SECONDS);
        } catch (Exception failed) {
            throw new IllegalStateException(failed);
        }
    }

    private void releaseKey(HazelcastInstance instance, String key) {
        try {
            keyHolder.submit(() -> instance.getMap(PrivacyCluster.MEMBER_CARD_MAP).unlock(key))
                    .get(30, TimeUnit.SECONDS);
        } catch (Exception failed) {
            throw new IllegalStateException(failed);
        }
    }

    /** A host-managed instance whose nano clock a test moves, with the wrappers over it built by the caller. */
    private HazelcastInstance instanceWithNano(long[] nanos) {
        String name = TestMembers.uniqueName("nano");
        int port = FreePorts.consecutive(1);
        Config config = PrivacyCluster.configure(ClusterMembership.tcpIp(name, List.of("127.0.0.1:" + port))
                .withPort(port).withInterface("127.0.0.1").toConfig());
        config.getUserContext().put(MemberCards.NANO_CLOCK_CONTEXT_KEY, (java.util.function.LongSupplier) () -> nanos[0]);
        return Hazelcast.newHazelcastInstance(config);
    }

    private PrivacyCluster wrapperOn(HazelcastInstance instance, Clock clock) {
        var environment = new PrivacyCluster.Environment(clock, new Fixture.Metrics(),
                new RecordingLogger().logger(), Duration.ofHours(1), fixture.writeTimeout);
        return PrivacyCluster.using(instance, false, Duration.ofMinutes(1), TestMembers.KEYS,
                Fixture.settings(UnverifiedMemberAction.REFUSE), environment);
    }

    @Test
    @Timeout(240)
    void entryPointsUnderAHeldFlagNeverThrowSetOnlyTheMarkTheySpecifyAndCloseSetsNone() {
        fixture.writeTimeout = SHORT_WAIT;
        PrivacyCluster[] wrappers = twoWrappers();
        MemberCards first = wrappers[0].memberCards().orElseThrow();
        MemberCards second = wrappers[1].memberCards().orElseThrow();
        MemberCards.Declarations declarations = MemberCards.declarations(wrappers[0].instance());
        String keyA = first.keyForTest(Fixture.uuidOf(wrappers[0]));
        holdKey(wrappers[0].instance(), keyA);
        try {
            fixture.clock.advance(LEASE.dividedBy(2));
            first.tick();
            assertThat(first.writeOutstanding()).as("a write is held in flight").isTrue();
            assertThat(declarations.marked()).as("W1 cleared the mark").isFalse();

            // T4: a pass due only by age loses the race and sets nothing.
            second.tick();
            assertThat(declarations.marked()).isFalse();

            // T2: addPurposeKey on the second wrapper returns without throwing and sets the mark.
            second.addPurposeKey("test-link-5", Fixture.filled('5'));
            assertThat(declarations.marked()).isTrue();

            // T3: a pass due because the mark is set loses the race; the mark stays.
            second.tick();
            assertThat(declarations.marked()).isTrue();

            // T7: a wrapper's close() sets no mark (checked on a clean mark below).
        } finally {
            releaseKey(wrappers[0].instance(), keyA);
        }
        assertThat(Fixture.await(30, () -> !first.writeOutstanding())).isTrue();
        // X1: the generation moved while the write was held, so the mark is set; one further write carries the key.
        second.tick();
        assertThat(Fixture.await(30, () -> !first.writeOutstanding() && !second.writeOutstanding())).isTrue();
        assertThat(cardOf(wrappers[0]).keyCheckValues()).containsKey("test-link-5");
        wrappers[1].close();
        assertThat(declarations.marked()).as("close sets no mark").isFalse();
        wrappers[0].close();
    }

    @Test
    @Timeout(240)
    void twoWrappersServeAcrossTwoLeasesBecauseEachCompletedWriteRefreshesEveryLiveWrappersStamp() {
        PrivacyCluster[] wrappers = twoWrappers();
        int secondWrites = wrappers[1].memberCards().orElseThrow().writesStarted();
        for (int step = 0; step < 8; step++) {
            fixture.clock.advance(LEASE.dividedBy(4));
            wrappers[0].memberCards().orElseThrow().tick();
            wrappers[1].memberCards().orElseThrow().tick();
            assertThat(wrappers[0].memberCards().orElseThrow().status().serving()).as("first, step " + step).isTrue();
            assertThat(wrappers[1].memberCards().orElseThrow().status().serving()).as("second, step " + step).isTrue();
        }
        assertThat(wrappers[1].memberCards().orElseThrow().writesStarted())
                .as("the other wrapper never needed a write of its own: each write stamps every live wrapper")
                .isEqualTo(secondWrites);
        wrappers[1].close();
        wrappers[0].close();
    }

    @Test
    @Timeout(240)
    void aLateWriteStampsNoWrapperPastItsBuildInstantAndEveryWrapperReadsNotServingOnceThatInstantPlusALeasePasses() {
        fixture.writeTimeout = SHORT_WAIT;
        PrivacyCluster[] wrappers = twoWrappers();
        MemberCards first = wrappers[0].memberCards().orElseThrow();
        MemberCards second = wrappers[1].memberCards().orElseThrow();
        String keyA = first.keyForTest(Fixture.uuidOf(wrappers[0]));
        holdKey(wrappers[0].instance(), keyA);
        try {
            fixture.clock.advance(LEASE.dividedBy(2));
            first.tick();
            assertThat(first.writeOutstanding()).isTrue();
            fixture.clock.advance(LEASE.plusSeconds(1));
        } finally {
            releaseKey(wrappers[0].instance(), keyA);
        }
        assertThat(Fixture.await(30, () -> !first.writeOutstanding())).isTrue();
        Instant stamped = first.lastPublishAtForTest();
        assertThat(stamped).as("the stamp is the build instant, not the completion time")
                .isBefore(fixture.clock.instant().minus(LEASE));
        assertThat(second.lastPublishAtForTest()).isBefore(fixture.clock.instant().minus(LEASE));
        assertThat(first.status().serving()).isFalse();
        assertThat(second.status().serving()).isFalse();
        wrappers[1].close();
        wrappers[0].close();
    }

    @Test
    @Timeout(240)
    void wrappersOnDifferentClocksAreStampedOnTheirOwnAndLapseOneLeaseLaterOnTheirOwn() {
        long[] nanos = {1_000_000_000L};
        HazelcastInstance instance = instanceWithNano(nanos);
        Fixture.TestClock clockOne = new Fixture.TestClock();
        Fixture.TestClock clockTwo = new Fixture.TestClock();
        clockTwo.advance(LEASE.dividedBy(2).plusSeconds(5));
        PrivacyCluster one = wrapperOn(instance, clockOne);
        PrivacyCluster two = wrapperOn(instance, clockTwo);
        one.memberCards().orElseThrow().publishNow();

        assertThat(one.memberCards().orElseThrow().lastPublishAtForTest()).isEqualTo(clockOne.instant());
        assertThat(two.memberCards().orElseThrow().lastPublishAtForTest()).isEqualTo(clockTwo.instant());

        clockOne.advance(LEASE.plusSeconds(1));
        assertThat(one.memberCards().orElseThrow().status().serving()).isFalse();
        assertThat(two.memberCards().orElseThrow().status().serving()).as("its own clock has not moved").isTrue();
        two.close();
        one.close();
    }

    @Test
    @Timeout(240)
    void aJoinerBehindAHeldWriteIsSeededWhenTheLastBuildIsUnderALeaseOldAndNotSeededWhenOlder() {
        long[] nanos = {1_000_000_000L};
        HazelcastInstance instance = instanceWithNano(nanos);
        fixture.writeTimeout = SHORT_WAIT;
        PrivacyCluster first = wrapperOn(instance, fixture.clock);
        fixture.writeTimeout = PrivacyCluster.DEFAULT_CARD_WRITE_TIMEOUT;
        String keyA = first.memberCards().orElseThrow().keyForTest(Fixture.uuidOf(first));
        holdKey(instance, keyA);
        PrivacyCluster second;
        try {
            fixture.clock.advance(LEASE.dividedBy(2));
            nanos[0] += LEASE.dividedBy(2).toNanos();
            first.memberCards().orElseThrow().tick();
            assertThat(first.memberCards().orElseThrow().writeOutstanding()).isTrue();
            second = wrapperOn(instance, fixture.clock);
            assertThat(second.memberCards().orElseThrow().status().serving())
                    .as("seeded: the last successful build is under a lease old").isTrue();
            assertThat(second.memberCards().orElseThrow().lastPublishAtForTest()).isNotNull();
        } finally {
            releaseKey(instance, keyA);
        }
        assertThat(Fixture.await(30, () -> !first.memberCards().orElseThrow().writeOutstanding())).isTrue();
        second.close();

        // An old build: the joiner's stamp stays null and it reads not serving until its own card is written.
        nanos[0] += LEASE.plusSeconds(1).toNanos();
        holdKey(instance, keyA);
        PrivacyCluster third = null;
        try {
            fixture.clock.advance(LEASE.dividedBy(2));
            first.memberCards().orElseThrow().tick();
            third = wrapperOn(instance, fixture.clock);
            assertThat(third.memberCards().orElseThrow().lastPublishAtForTest()).as("not seeded").isNull();
            assertThat(third.memberCards().orElseThrow().status().serving()).isFalse();
        } finally {
            releaseKey(instance, keyA);
            if (third != null) {
                third.close();
            }
            first.close();
        }
    }

    @Test
    @Timeout(240)
    void twoWrappersLookAndPublishConcurrentlyWhilePausesCommitWithoutADeadlockAndNoCardIsBuiltUnderTheDeclarationsMonitor()
            throws Exception {
        PrivacyCluster[] wrappers = twoWrappers();
        MemberCards.Declarations declarations = MemberCards.declarations(wrappers[0].instance());
        AtomicInteger violations = new AtomicInteger();
        java.util.List<Long> sequences = java.util.Collections.synchronizedList(new ArrayList<>());
        for (PrivacyCluster wrapper : wrappers) {
            MemberCards cards = wrapper.memberCards().orElseThrow();
            cards.afterCardBuilt = () -> {
                if (Thread.holdsLock(declarations)) {
                    violations.incrementAndGet();
                }
            };
        }
        ScheduledExecutorService pool = Executors.newScheduledThreadPool(4);
        try {
            List<java.util.concurrent.Future<?>> work = new ArrayList<>();
            for (PrivacyCluster wrapper : wrappers) {
                MemberCards cards = wrapper.memberCards().orElseThrow();
                work.add(pool.submit(() -> {
                    for (int i = 0; i < 40; i++) {
                        cards.tick();
                    }
                }));
                work.add(pool.submit(() -> {
                    for (int i = 0; i < 20; i++) {
                        try {
                            cards.publishNow();
                        } catch (IllegalStateException timedOutBehindAnotherWrite) {
                            // The flag is per instance: a wait that outlasts the write timeout throws.
                        }
                    }
                }));
            }
            work.add(pool.submit(() -> {
                for (int i = 0; i < 60; i++) {
                    declarations.report(cardDoc(i, "t" + i).digest());
                }
            }));
            for (var future : work) {
                future.get(180, TimeUnit.SECONDS);
            }
        } finally {
            pool.shutdownNow();
        }
        assertThat(violations.get()).as("a card is built with the Declarations monitor released").isZero();
        assertThat(Fixture.await(30, () -> !wrappers[0].memberCards().orElseThrow().writeOutstanding())).isTrue();
        wrappers[1].close();
        wrappers[0].close();
    }


    // ---- 228: the remaining card-protocol, settings and tracker cases --------------------------------------------

    private PrivacyCluster wrapperWith(HazelcastInstance instance, Clock clock, ClusterKeys keys,
                                       ClusterSecuritySettings settings) {
        var environment = new PrivacyCluster.Environment(clock, new Fixture.Metrics(),
                new RecordingLogger().logger(), Duration.ofHours(1));
        return PrivacyCluster.using(instance, false, Duration.ofMinutes(1), keys, settings, environment);
    }

    private static final ClusterSecuritySettings FIVE_SECONDS = new ClusterSecuritySettings(Duration.ofSeconds(5),
            Duration.ofSeconds(1), UnverifiedMemberAction.REFUSE, Duration.ofSeconds(30), true)
            .withTrustedNetwork(true, List.of(), true);

    @Test
    @Timeout(240)
    void aWrapperWhoseClusterKeyIdsDifferIsRefusedBefore228sCheckByThe227KeyRegistrationAndLeavesTheFirstUnchanged() {
        HazelcastInstance instance = instanceWithNano(new long[] {1_000_000_000L});
        PrivacyCluster first = wrapperOn(instance, fixture.clock);
        ClusterKeys plusOne = new ClusterKeys("test-cluster-1", TestMembers.KEYS.current().material(), null, null,
                "test-cluster-0", Fixture.filled('p'), TestMembers.KEYS.nameKeyId(),
                TestMembers.KEYS.nameKeyMaterial());
        String cardBefore = (String) instance.getMap(PrivacyCluster.MEMBER_CARD_MAP)
                .get(first.memberCards().orElseThrow().keyForTest(Fixture.uuidOf(first)));

        assertThatThrownBy(() -> wrapperWith(instance, fixture.clock, plusOne,
                Fixture.settings(UnverifiedMemberAction.REFUSE))).as("227's SealedWrites.register refuses a different "
                + "key set on one instance before the settings check can run, so CLUSTER_SETTINGS_MISMATCH is "
                + "unreachable for key ids").isInstanceOf(IllegalStateException.class);
        assertThat(instance.getMap(PrivacyCluster.MEMBER_CARD_MAP)
                .get(first.memberCards().orElseThrow().keyForTest(Fixture.uuidOf(first)))).isEqualTo(cardBefore);
        first.close();
    }

    @Test
    @Timeout(240)
    void aFirstWrapperRefusedForItsKeysDoesNotFixTheInstanceSettingsSoACorrectOneAndALaterOneStart() {
        String name = TestMembers.uniqueName("refused-first");
        int port = FreePorts.consecutive(2);
        List<String> both = List.of("127.0.0.1:" + port, "127.0.0.1:" + (port + 1));
        HazelcastInstance good = Hazelcast.newHazelcastInstance(PrivacyCluster.configure(
                ClusterMembership.tcpIp(name, List.of("127.0.0.1:" + port)).withPort(port).withInterface("127.0.0.1").toConfig()));
        HazelcastInstance other = Hazelcast.newHazelcastInstance(PrivacyCluster.configure(
                ClusterMembership.tcpIp(name, both).withPort(port + 1).withInterface("127.0.0.1").toConfig()));
        PrivacyCluster sentinelWriter = wrapperOn(good, fixture.clock);
        ClusterKeys foreign = new ClusterKeys("other-cluster-1", Fixture.filled('x'), null, null, null, null,
                TestMembers.KEYS.nameKeyId(), TestMembers.KEYS.nameKeyMaterial());

        assertThatThrownBy(() -> wrapperWith(other, fixture.clock, foreign,
                Fixture.settings(UnverifiedMemberAction.REFUSE))).isInstanceOf(PrivacyClusterRefusal.class)
                .satisfies(e -> assertThat(((PrivacyClusterRefusal) e).code())
                        .isEqualTo(PrivacyClusterRefusal.Code.CLUSTER_KEY_MISMATCH));
        assertThat(MemberCards.declarationsIfAny(other) == null || MemberCards.declarationsIfAny(other).clocks() == null)
                .as("a refused wrapper fixes nothing").isTrue();
        PrivacyCluster second = wrapperOn(other, fixture.clock);
        PrivacyCluster third = wrapperOn(other, fixture.clock);
        assertThat(third.securityStatus().serving()).isTrue();
        third.close();
        second.close();
        sentinelWriter.close();
    }

    @Test
    @Timeout(240)
    void twoConcurrentStartsCompareAndRecordInOneStepAndARecordingStartThatThrowsClearsItsRecord() throws Exception {
        for (String variant : List.of("equal", "different", "throws")) {
            HazelcastInstance instance = instanceWithNano(new long[] {1_000_000_000L});
            ClusterSecuritySettings other = new ClusterSecuritySettings(LEASE.plusSeconds(10),
                    ClusterSecuritySettings.DEFAULT_CLOCK_SKEW_TOLERANCE, UnverifiedMemberAction.REFUSE, GRACE, true)
                    .withTrustedNetwork(true, List.of(), true);
            AtomicBoolean throwOnce = new AtomicBoolean("throws".equals(variant));
            ClusterSentinel.afterWriteStarted = key -> {
                if (!ClusterSentinel.KEY.equals(key) && throwOnce.compareAndSet(true, false)) {
                    throw new AssertionError("injected in the recording start");
                }
            };
            ScheduledExecutorService pool = Executors.newScheduledThreadPool(2);
            CountDownLatch go = new CountDownLatch(1);
            try {
                var one = pool.submit(() -> {
                    go.await();
                    return wrapperOn(instance, fixture.clock);
                });
                var two = pool.submit(() -> {
                    go.await();
                    return "different".equals(variant) || "throws".equals(variant)
                            ? wrapperWith(instance, fixture.clock, TestMembers.KEYS, other)
                            : wrapperOn(instance, fixture.clock);
                });
                go.countDown();
                int started = 0;
                int mismatched = 0;
                int errors = 0;
                for (var future : List.of(one, two)) {
                    try {
                        future.get(120, TimeUnit.SECONDS).close();
                        started++;
                    } catch (java.util.concurrent.ExecutionException failed) {
                        if (failed.getCause() instanceof PrivacyClusterRefusal refusal
                                && refusal.code() == PrivacyClusterRefusal.Code.CLUSTER_SETTINGS_MISMATCH) {
                            mismatched++;
                        } else if (failed.getCause() instanceof AssertionError) {
                            errors++;
                        } else {
                            throw failed;
                        }
                    }
                }
                switch (variant) {
                    case "equal" -> assertThat(started).as(variant).isEqualTo(2);
                    case "different" -> {
                        assertThat(started).as(variant).isEqualTo(1);
                        assertThat(mismatched).isEqualTo(1);
                    }
                    default -> {
                        assertThat(errors).as(variant).isEqualTo(1);
                        assertThat(mismatched).as("a record that never completed fixes nothing").isZero();
                        assertThat(started).as("the other records its own and starts").isEqualTo(1);
                    }
                }
            } finally {
                ClusterSentinel.afterWriteStarted = key -> { };
                pool.shutdownNow();
            }
        }
    }

    @Test
    @Timeout(240)
    void aWaiterOnATentativeRecordWaitsPastTheStartupBoundThrowsAtTheWholeBudgetWithNoCodeAndRetriesAgainstALateConfirm()
            throws Exception {
        HazelcastInstance instance = instanceWithNano(new long[] {1_000_000_000L});
        CountDownLatch release = new CountDownLatch(1);
        AtomicBoolean armed = new AtomicBoolean(true);
        AtomicBoolean entered = new AtomicBoolean();
        ClusterSentinel.afterWriteStarted = key -> {
            if (!ClusterSentinel.KEY.equals(key) && armed.compareAndSet(true, false)) {
                entered.set(true);
                try {
                    release.await(120, TimeUnit.SECONDS);
                } catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                }
            }
        };
        ScheduledExecutorService pool = Executors.newScheduledThreadPool(3);
        try {
            var recorder = pool.submit(() -> wrapperWith(instance, fixture.clock, TestMembers.KEYS, FIVE_SECONDS));
            assertThat(Fixture.await(60, entered::get)).as("the recording start is held after recording").isTrue();
            var waiter = pool.submit(() -> wrapperWith(instance, fixture.clock, TestMembers.KEYS, FIVE_SECONDS));
            Duration bound = Duration.ofSeconds(12);
            assertThat(Fixture.await((int) bound.toSeconds() + 1, waiter::isDone))
                    .as("still waiting after the startup write bound alone").isFalse();
            assertThat(Fixture.await(40, waiter::isDone)).as("gives up at the whole budget").isTrue();
            assertThatThrownBy(() -> waiter.get()).hasCauseInstanceOf(IllegalStateException.class)
                    .satisfies(e -> assertThat(e.getCause()).isNotInstanceOf(PrivacyClusterRefusal.class));

            release.countDown();
            PrivacyCluster recorded = recorder.get(60, TimeUnit.SECONDS);
            PrivacyCluster retry = wrapperWith(instance, fixture.clock, TestMembers.KEYS, FIVE_SECONDS);
            assertThat(retry.securityStatus().serving()).as("the late recorder confirmed its record").isTrue();
            retry.close();
            recorded.close();
        } finally {
            release.countDown();
            ClusterSentinel.afterWriteStarted = key -> { };
            pool.shutdownNow();
        }
    }

    @Test
    void aTrackerLookThatReadItsMemberListBeforeTheLatestOneOnlyRecordsSightingsAndAMemberListChangeNeedsANewLook() {
        Pair pair = pair();
        MemberCards a = pair.a().memberCards().orElseThrow();
        MemberCards.Declarations declarations = MemberCards.declarations(pair.a().instance());
        UUID self = Fixture.uuidOf(pair.a());
        UUID peer = UUID.randomUUID();
        UUID late = UUID.randomUUID();
        List<UUID> listed = List.of(self, peer, late);
        long token = declarations.memberListReads.incrementAndGet() + 10;
        Card first = new Card(peer, MemberCards.FORMAT_VERSION, List.of("test-cluster-1"), Map.of(), 0L, 5L, null,
                fixture.clock.instant().plus(LEASE));
        Card own = cardOf(pair.a());
        // A counted look: the first peer's card is valid and accepted; the second listed member has no card yet.
        declarations.feedLook(a, self, listed, token, Map.of(peer, first, self, own));
        assertThat(declarations.snapshot(self, listed).lookCompleted()).isTrue();
        assertThat(declarations.snapshot(self, listed).unverifiedCount()).isEqualTo(1);

        // A look that read its list earlier: only sightings are recorded, for the second member's new card.
        Card sighted = new Card(late, MemberCards.FORMAT_VERSION, List.of("test-cluster-1"), Map.of(), 0L, 9L,
                PauseDocument.Digest.EMPTY, fixture.clock.instant().plus(LEASE));
        declarations.feedLook(a, self, listed, token - 5, Map.of(peer, first, late, sighted, self, own));
        assertThat(declarations.snapshot(self, listed).peerDigests()).as("an uncounted look changes no answer")
                .doesNotContainKey(late);
        assertThat(declarations.snapshot(self, listed).unverifiedCount()).isEqualTo(1);
        // At the next counted look the card, first sighted by the uncounted one, is accepted and tracked.
        declarations.feedLook(a, self, listed, token + 1, Map.of(peer, first, late, sighted, self, own));
        assertThat(declarations.snapshot(self, listed).peerDigests()).containsEntry(late, PauseDocument.Digest.EMPTY);
        assertThat(declarations.snapshot(self, listed).unverifiedCount()).isZero();

        // A member joins: no look has read that list, so the latest look does not count for it.
        List<UUID> joined = List.of(self, peer, late, UUID.randomUUID());
        assertThat(declarations.snapshot(self, joined).lookCompleted()).isFalse();
        assertThat(declarations.snapshot(self, listed).lookCompleted()).as("a join undone by a leave").isTrue();
        assertThat(declarations.snapshot(self, joined).isAlone()).isFalse();
        assertThat(declarations.snapshot(self, List.of(self)).isAlone()).isTrue();
    }

    @Test
    @Timeout(240)
    void lookAgeAndTheCleanRunReadTheInstanceNanoClockAndAnEarlierLookAfterAJoinThenLeaveCountsAgain() {
        long[] nanos = {Long.MAX_VALUE - 5_000_000_000L};
        HazelcastInstance instance = instanceWithNano(nanos);
        PrivacyCluster wrapper = wrapperOn(instance, fixture.clock);
        PauseDocument.PeerView view = MemberCards.peers(wrapper).snapshot();
        assertThat(view.lookAgeNanos()).isZero();
        nanos[0] += 8_000_000_000L;
        view = MemberCards.peers(wrapper).snapshot();
        assertThat(view.lookAgeNanos()).as("across the wrap of the nano clock").isEqualTo(8_000_000_000L);
        fixture.clock.advance(Duration.ofHours(1));
        assertThat(MemberCards.peers(wrapper).snapshot().lookAgeNanos()).as("a wall clock jump changes nothing")
                .isEqualTo(8_000_000_000L);
        wrapper.close();
    }

    @Test
    @Timeout(240)
    void aChangeLandingBeforeOrAfterTheDigestReadIsPublishedBeforeTheHalfLeaseRefresh() throws Exception {
        for (String when : List.of("before", "after")) {
            Pair pair = pair();
            MemberCards cards = pair.a().memberCards().orElseThrow();
            MemberCards.Declarations declarations = MemberCards.declarations(pair.a().instance());
            PauseDocument.Digest d1 = cardDoc(1, "one").digest();
            PauseDocument.Digest d2 = cardDoc(2, "one", "two").digest();
            declarations.reportedDigest = d1;
            declarations.markPending();
            // The mark is set but its pass is not the schedule's: make the next tick write.
            int before = cards.writesStarted();
            cards.writeStage = stage -> {
                if (stage.equals(when.equals("before") ? "digest" : "build")) {
                    cards.writeStage = ignored -> { };
                    declarations.report(d2);
                }
            };
            cards.tick();
            assertThat(Fixture.await(30, () -> !cards.writeOutstanding())).isTrue();
            // Finish the pass report(d2) woke: beside the next tick it can write a third card, or count one late.
            cards.drainExecutorForTest();
            cards.tick();
            assertThat(Fixture.await(30, () -> !cards.writeOutstanding())).isTrue();
            assertThat(cardOf(pair.a()).pauseDigest()).as(when).isEqualTo(d2);
            int writes = cards.writesStarted();
            cards.tick();
            assertThat(cards.writesStarted()).as("nothing more before the half-lease refresh, " + when)
                    .isEqualTo(writes);
            assertThat(writes - before).isBetween(1, 2);
            cards.writeStage = stage -> { };
            fixture.closeAll();
        }
    }

    @Test
    void aFailedWriteSetsTheMarkAndClearsTheFlagAndATimedOutWaitLeavesTheFlagToTheQueuedWrite() {
        Pair pair = pair();
        MemberCards.Declarations declarations = MemberCards.declarations(pair.a().instance());
        long sequence = declarations.beginWrite();
        assertThat(sequence).isPositive();
        assertThat(declarations.beginWrite()).as("one write at a time").isEqualTo(-1);
        declarations.failed(sequence);
        assertThat(declarations.writeOutstanding()).isFalse();
        assertThat(declarations.marked()).as("X2 sets the mark").isTrue();
        // A late completion of an old write never clears the flag of a newer one.
        long newer = declarations.beginWrite();
        declarations.failed(sequence);
        assertThat(declarations.writeOutstanding()).isTrue();
        declarations.failed(newer);
        assertThat(declarations.writeOutstanding()).isFalse();
    }

    @Test
    @Timeout(240)
    void aWriteWhoseCallersWaitTimedOutLaterCompletesAndMarksTheMovedDigestSoTheNextPassWritesIt() {
        Pair pair = pairWithShortWaitsOnA();
        MemberCards cards = pair.a().memberCards().orElseThrow();
        MemberCards.Declarations declarations = MemberCards.declarations(pair.a().instance());
        String keyA = holdAWriteOfA(pair);
        heldTick.join(); // the caller's wait has timed out
        PauseDocument.Digest moved = cardDoc(4, "x", "y", "z").digest();
        // Not report(): it also sets the mark and wakes a pass, which can write the digest before the mark is read
        // below. Only X1 may set the mark here.
        assertThat(declarations.marked()).as("W1 cleared the mark").isFalse();
        declarations.reportedDigest = moved;
        Fixture.cardMap(pair.b()).unlock(keyA);
        assertThat(Fixture.await(30, () -> !cards.writeOutstanding())).isTrue();
        assertThat(declarations.marked()).as("X1's atomic step saw the digest move").isTrue();
        fixture.clock.advance(Duration.ofSeconds(1));
        cards.tick();
        assertThat(Fixture.await(30, () -> !cards.writeOutstanding())).isTrue();
        assertThat(cardOf(pair.a()).pauseDigest()).isEqualTo(moved);
    }

    @Test
    @Timeout(240)
    void aCardLeaseRunsFromTheWritersOwnReadingAtW2NotFromASecondReadingTakenLater() {
        Pair pair = pair();
        MemberCards cards = pair.a().memberCards().orElseThrow();
        assertThat(Fixture.await(30, () -> !cards.writeOutstanding())).isTrue();
        fixture.clock.advance(LEASE.dividedBy(2));
        Instant reading = fixture.clock.instant();
        cards.writeStage = at -> {
            if (at.equals("readings")) {
                fixture.clock.advance(Duration.ofSeconds(20));
            }
        };

        cards.tick();
        assertThat(Fixture.await(30, () -> !cards.writeOutstanding())).isTrue();

        assertThat(cardOf(pair.a()).leaseEnd()).as("the lease runs from the reading taken at W2")
                .isEqualTo(reading.plus(LEASE));
    }

    @Test
    @Timeout(240)
    void aChangeNoticeWithNoLiveWrapperReturnsLeavesTheMarkAndTheNextStartWritesTheCard() {
        HazelcastInstance instance = instanceWithNano(new long[] {1_000_000_000L});
        PrivacyCluster first = wrapperOn(instance, fixture.clock);
        MemberCards.Declarations declarations = MemberCards.declarations(instance);
        first.close();
        PauseDocument.Digest digest = cardDoc(1, "q").digest();

        declarations.report(digest);

        assertThat(declarations.marked()).isTrue();
        PrivacyCluster second = wrapperOn(instance, fixture.clock);
        assertThat(Fixture.await(30, () -> !second.memberCards().orElseThrow().writeOutstanding())).isTrue();
        assertThat(cardOf(second).pauseDigest()).as("the next start writes the card carrying the digest")
                .isEqualTo(digest);
        second.close();
    }

    @Test
    @Timeout(240)
    void aWriteAtEveryInjectionPointBeforeTheCardReachesHazelcastClearsTheFlagSetsTheMarkAndTheNextPassWrites() {
        Pair pair = pair();
        MemberCards cards = pair.a().memberCards().orElseThrow();
        MemberCards.Declarations declarations = MemberCards.declarations(pair.a().instance());
        for (String stage : List.of("digest", "checks", "build", "seal", "setAsync")) {
            fixture.clock.advance(LEASE.dividedBy(2));
            cards.writeStage = at -> {
                if (at.equals(stage)) {
                    throw new IllegalStateException("injected at " + stage);
                }
            };
            cards.tick();
            assertThat(cards.writeOutstanding()).as("the flag is clear after " + stage).isFalse();
            assertThat(declarations.marked()).as("the mark is set after " + stage).isTrue();
            cards.writeStage = at -> { };
            int before = cards.writesStarted();
            cards.tick();
            assertThat(cards.writesStarted()).as("the next pass writes after " + stage).isEqualTo(before + 1);
            assertThat(Fixture.await(30, () -> !cards.writeOutstanding())).isTrue();
        }
    }

    @Test
    @Timeout(240)
    void publishNowOverTwoBackToBackWritesWaitsUnderOneDeadlineNotOnePerRound() throws Exception {
        Pair pair = pair();
        MemberCards.Declarations declarations = MemberCards.declarations(pair.a().instance());
        Duration bound = Duration.ofMillis(1500);
        Duration releaseAfter = Duration.ofMillis(800);
        long first = declarations.beginWrite();
        long start = System.nanoTime();
        AtomicBoolean threw = new AtomicBoolean();
        Thread waiter = new Thread(() -> {
            try {
                declarations.beginWriteWaiting(bound);
            } catch (IllegalStateException timedOut) {
                threw.set(true);
            }
        });
        waiter.start();
        // Wait on the thread's state, then until the release point, both computed and not slept for a fixed time.
        assertThat(Fixture.await(10, () -> waiter.getState() == Thread.State.TIMED_WAITING
                || waiter.getState() == Thread.State.WAITING)).as("the waiter is waiting").isTrue();
        assertThat(Fixture.await(10, () -> System.nanoTime() - start >= releaseAfter.toNanos())).isTrue();
        synchronized (declarations) {
            // The first write ends and a second takes the flag before the waiter can wake: a second round.
            declarations.failed(first);
            assertThat(declarations.beginWrite()).isPositive();
        }
        waiter.join(10_000);
        long elapsed = System.nanoTime() - start;
        assertThat(threw.get()).as("it throws at its one deadline").isTrue();
        // A fresh deadline for the second round would end at the release point plus the whole bound.
        assertThat(elapsed).as("not a fresh deadline for the second round")
                .isLessThan(releaseAfter.plus(bound).minusMillis(200).toNanos());
    }

    @Test
    @Timeout(240)
    void aTickOnEitherOfTwoWrappersWritesOnlyWhenTheInstanceNanoClockOrItsOwnClockPassesHalfALease() {
        long[] nanos = {1_000_000_000L};
        HazelcastInstance instance = instanceWithNano(nanos);
        Fixture.TestClock clockOne = new Fixture.TestClock();
        Fixture.TestClock clockTwo = new Fixture.TestClock();
        PrivacyCluster one = wrapperOn(instance, clockOne);
        PrivacyCluster two = wrapperOn(instance, clockTwo);
        MemberCards first = one.memberCards().orElseThrow();
        MemberCards second = two.memberCards().orElseThrow();
        first.publishNow();
        int a = first.writesStarted();
        int b = second.writesStarted();
        first.tick();
        second.tick();
        assertThat(first.writesStarted() + second.writesStarted()).as("neither writes before L/2")
                .isEqualTo(a + b);

        nanos[0] += LEASE.dividedBy(2).toNanos();
        second.tick();
        assertThat(second.writesStarted()).as("only the instance nano clock passed L/2").isEqualTo(b + 1);
        assertThat(Fixture.await(30, () -> !second.writeOutstanding())).isTrue();

        clockTwo.advance(LEASE.dividedBy(2));
        int c = second.writesStarted();
        second.tick();
        assertThat(second.writesStarted()).as("only its own clock passed L/2").isEqualTo(c + 1);
        two.close();
        one.close();
    }

    @Test
    void aMemberThatLeavesTheListIsForgottenByTheTrackerAndAGapOverHalfALeaseMakesALookOffending() {
        long[] nanos = {1_000_000_000L};
        HazelcastInstance instance = instanceWithNano(nanos);
        PrivacyCluster wrapper = wrapperOn(instance, fixture.clock);
        MemberCards cards = wrapper.memberCards().orElseThrow();
        MemberCards.Declarations declarations = MemberCards.declarations(instance);
        UUID self = Fixture.uuidOf(wrapper);
        UUID peer = UUID.randomUUID();
        Card own = cardOf(wrapper);
        Card peerCard = new Card(peer, MemberCards.FORMAT_VERSION, List.of("test-cluster-1"), Map.of(), 0L, 3L,
                PauseDocument.Digest.EMPTY, fixture.clock.instant().plus(LEASE));
        long token = declarations.memberListReads.incrementAndGet() + 100;
        declarations.feedLook(cards, self, List.of(self, peer), token, Map.of(self, own, peer, peerCard));
        assertThat(declarations.snapshot(self, List.of(self, peer)).peerDigests()).containsKey(peer);

        declarations.feedLook(cards, self, List.of(self), token + 1, Map.of(self, own));
        assertThat(declarations.snapshot(self, List.of(self, peer)).peerDigests())
                .as("a peer that leaves the list is dropped").doesNotContainKey(peer);

        // Looks more than L/2 apart: the later one is offending.
        nanos[0] += LEASE.dividedBy(2).plusSeconds(1).toNanos();
        declarations.feedLook(cards, self, List.of(self), token + 2, Map.of(self, own));
        assertThat(declarations.snapshot(self, List.of(self)).cleanRunAgeNanos()).as("offending: no clean run")
                .isEqualTo(-1);
        nanos[0] += Duration.ofSeconds(1).toNanos();
        declarations.feedLook(cards, self, List.of(self), token + 3, Map.of(self, own));
        assertThat(declarations.snapshot(self, List.of(self)).cleanRunAgeNanos()).isZero();
        wrapper.close();
    }

    @Test
    void aLookByAWrapperThatIsNotLiveFeedsNothingToTheTracker() {
        Pair pair = pair();
        MemberCards a = pair.a().memberCards().orElseThrow();
        MemberCards.Declarations declarations = MemberCards.declarations(pair.a().instance());
        UUID self = Fixture.uuidOf(pair.a());
        UUID peer = UUID.randomUUID();
        Card peerCard = new Card(peer, MemberCards.FORMAT_VERSION, List.of("test-cluster-1"), Map.of(), 0L, 3L,
                PauseDocument.Digest.EMPTY, fixture.clock.instant().plus(LEASE));
        List<UUID> listed = List.of(self, peer);
        declarations.live.remove(a);
        try {
            declarations.feedLook(a, self, listed, declarations.memberListReads.incrementAndGet() + 100,
                    Map.of(self, cardOf(pair.a()), peer, peerCard));
            assertThat(declarations.snapshot(self, listed).peerDigests()).doesNotContainKey(peer);
        } finally {
            declarations.live.add(a);
        }
    }

    @Test
    void anOldCompletionNeverMovesTheLastSuccessfulBuildBackwardsAndAnErrorInTheAtomicStepLeavesTheFlagClear() {
        long[] nanos = {1_000_000_000L};
        HazelcastInstance instance = instanceWithNano(nanos);
        PrivacyCluster wrapper = wrapperOn(instance, fixture.clock);
        MemberCards.Declarations declarations = MemberCards.declarations(instance);
        long now = nanos[0];
        long first = declarations.beginWrite();
        assertThat(first).isGreaterThan(0);
        declarations.succeeded(first, 0, null, now + 1_000_000L, Map.of());
        long second = declarations.beginWrite();
        declarations.succeeded(second, 0, null, now + 500_000L, Map.of());
        assertThat(declarations.buildAgeNanos()).as("the older build does not replace the newer")
                .isEqualTo(-1_000_000L);

        for (String completion : List.of("succeeded", "failed")) {
            long sequence = declarations.beginWrite();
            declarations.stepFault = () -> {
                throw new AssertionError("injected in the atomic step");
            };
            try {
                assertThatThrownBy(() -> {
                    if (completion.equals("succeeded")) {
                        declarations.succeeded(sequence, 0, null, now, Map.of());
                    } else {
                        declarations.failed(sequence);
                    }
                }).isInstanceOf(AssertionError.class);
            } finally {
                declarations.stepFault = () -> { };
            }
            assertThat(declarations.writeOutstanding()).as(completion + ": the flag is clear").isFalse();
            assertThat(declarations.marked()).as(completion + ": the mark is set").isTrue();
        }
        wrapper.close();
    }

    @Test
    void aNormalCardWriteCallsExactlyTheNamedStagesSoNothingThatCanThrowRunsBetweenSetAsyncAndItsCompletionHook() {
        Pair pair = pair();
        MemberCards cards = pair.a().memberCards().orElseThrow();
        List<String> stages = new java.util.concurrent.CopyOnWriteArrayList<>();
        cards.writeStage = stages::add;
        cards.publishNow();
        cards.writeStage = stage -> { };
        assertThat(stages).containsExactly("flag", "digest", "checks", "readings", "build", "seal", "setAsync");
    }

    @Test
    @Timeout(240)
    void aStartThatEndsWithAnErrorAfterTheListenerWasRegisteredStopsItsExecutorAndRemovesItsListener() {
        HazelcastInstance instance = instanceWithNano(new long[] {1_000_000_000L});
        java.util.concurrent.atomic.AtomicReference<MemberCards> failing = new java.util.concurrent.atomic.AtomicReference<>();
        var throwing = new io.github.aindriub.dataprism.core.metrics.PrivacyMetrics() {
            @Override
            public void record(Metric metric, String tag, Duration elapsed) { }

            @Override
            public void increment(Metric metric, String tag) { }

            @Override
            public void increment(Metric metric) { }

            @Override
            public void gauge(Metric metric, java.util.function.DoubleSupplier supplier) {
                MemberCards.declarationsIfAny(instance).live.stream().findFirst().ifPresent(failing::set);
                throw new AssertionError("injected after the listener was registered");
            }
        };
        var environment = new PrivacyCluster.Environment(fixture.clock, throwing, new RecordingLogger().logger(),
                Duration.ofHours(1));
        assertThatThrownBy(() -> PrivacyCluster.using(instance, false, Duration.ofMinutes(1), TestMembers.KEYS,
                Fixture.settings(UnverifiedMemberAction.REFUSE), environment)).isInstanceOf(AssertionError.class);

        assertThat(failing.get()).isNotNull();
        assertThat(failing.get().executorStoppedForTest()).isTrue();
        assertThat(failing.get().listenerRegisteredForTest()).as("the listener was removed and its id cleared")
                .isFalse();
        assertThat(MemberCards.declarationsIfAny(instance).live).isEmpty();
        assertThat(MemberCards.declarationsIfAny(instance).clocks()).as("the unconfirmed record is cleared").isNull();
    }

    @Test
    @Timeout(240)
    void aPauseCommittingWhileACardWriteIsHeldReturnsAtOnceAndOneWriteFollowsCarryingTheLatestDigest() {
        Pair pair = pair();
        HazelcastOversightState state = new HazelcastOversightState(pair.a());
        try {
            String keyA = holdAWriteOfA(pair);
            long started = System.nanoTime();
            state.pauseTool("held-write");
            assertThat(Duration.ofNanos(System.nanoTime() - started)).as("the change notice never waits for a write")
                    .isLessThan(Duration.ofSeconds(3));
            Fixture.cardMap(pair.b()).unlock(keyA);
            heldTick.join();
            MemberCards cards = pair.a().memberCards().orElseThrow();
            assertThat(Fixture.await(30, () -> !cards.writeOutstanding())).isTrue();
            fixture.clock.advance(Duration.ofSeconds(1));
            cards.tick();
            assertThat(Fixture.await(30, () -> !cards.writeOutstanding()
                    && state.document().heldDigest().equals(cardOf(pair.a()).pauseDigest()))).isTrue();
        } finally {
            state.close();
        }
    }

    @Test
    void theDigestChangesWhenOnlyTheIdsDifferAtEqualCounts() {
        PauseDocument.Id one = new PauseDocument.Id(0, 1);
        PauseDocument.Id two = new PauseDocument.Id(0, 2);
        PauseDocument.Doc elementOne = new PauseDocument.Doc(1, 0, 0, "i", Map.of(one, PauseDocument.Target.tool("a")),
                java.util.Set.of());
        PauseDocument.Doc elementTwo = new PauseDocument.Doc(1, 0, 0, "i", Map.of(two, PauseDocument.Target.tool("a")),
                java.util.Set.of());
        assertThat(elementOne.digest()).as("elements").isNotEqualTo(elementTwo.digest());
        PauseDocument.Doc tombstoneOne = new PauseDocument.Doc(1, 0, 0, "i", Map.of(), java.util.Set.of(one));
        PauseDocument.Doc tombstoneTwo = new PauseDocument.Doc(1, 0, 0, "i", Map.of(), java.util.Set.of(two));
        assertThat(tombstoneOne.digest()).as("tombstones").isNotEqualTo(tombstoneTwo.digest());
    }

    @Test
    @Timeout(240)
    void closingAWrapperWhileACardWriteIsHeldSetsNoMarkButTheCompletionSetsOneBecauseTheGenerationMoved() {
        fixture.writeTimeout = SHORT_WAIT;
        PrivacyCluster[] wrappers = twoWrappers();
        MemberCards first = wrappers[0].memberCards().orElseThrow();
        MemberCards.Declarations declarations = MemberCards.declarations(wrappers[0].instance());
        String keyA = first.keyForTest(Fixture.uuidOf(wrappers[0]));
        holdKey(wrappers[0].instance(), keyA);
        try {
            fixture.clock.advance(LEASE.dividedBy(2));
            first.tick();
            assertThat(first.writeOutstanding()).isTrue();
            wrappers[1].close();
            assertThat(declarations.marked()).as("T7 sets no mark").isFalse();
        } finally {
            releaseKey(wrappers[0].instance(), keyA);
        }
        assertThat(Fixture.await(30, () -> !first.writeOutstanding())).isTrue();
        assertThat(declarations.marked()).as("X1: the generation moved while the write was held").isTrue();
        wrappers[0].close();
    }

    @Test
    @Timeout(240)
    void aWaiterOnATentativeRecordWakesAtOnceWhenTheRecordingStartThrows() throws Exception {
        HazelcastInstance instance = instanceWithNano(new long[] {1_000_000_000L});
        CountDownLatch release = new CountDownLatch(1);
        AtomicBoolean armed = new AtomicBoolean(true);
        AtomicBoolean entered = new AtomicBoolean();
        ClusterSentinel.afterWriteStarted = key -> {
            if (!ClusterSentinel.KEY.equals(key) && armed.compareAndSet(true, false)) {
                entered.set(true);
                try {
                    release.await(60, TimeUnit.SECONDS);
                } catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                }
                throw new AssertionError("injected in the recording start");
            }
        };
        ScheduledExecutorService pool = Executors.newScheduledThreadPool(2);
        try {
            var recorder = pool.submit(() -> wrapperWith(instance, fixture.clock, TestMembers.KEYS, FIVE_SECONDS));
            assertThat(Fixture.await(60, entered::get)).isTrue();
            var waiter = pool.submit(() -> wrapperWith(instance, fixture.clock, TestMembers.KEYS, FIVE_SECONDS));
            assertThat(Fixture.await(2, waiter::isDone)).as("it waits on the tentative record").isFalse();
            release.countDown();
            PrivacyCluster started = waiter.get(10, TimeUnit.SECONDS);
            assertThat(started.securityStatus().serving()).as("woken at once, not at the budget").isTrue();
            assertThatThrownBy(() -> recorder.get()).hasCauseInstanceOf(AssertionError.class);
            started.close();
        } finally {
            release.countDown();
            ClusterSentinel.afterWriteStarted = key -> { };
            pool.shutdownNow();
        }
    }

    @Test
    @Timeout(240)
    void aWrapperJoiningLaterContinuesTheInstancesCardSequenceAndNeverGoesBack() {
        HazelcastInstance instance = instanceWithNano(new long[] {1_000_000_000L});
        PrivacyCluster first = wrapperOn(instance, fixture.clock);
        MemberCards firstCards = first.memberCards().orElseThrow();
        for (int i = 0; i < 3; i++) {
            firstCards.publishNow();
        }
        long before = cardOf(first).cardSequence();

        PrivacyCluster second = wrapperOn(instance, fixture.clock);

        assertThat(cardOf(second).cardSequence()).as("the instance's count continues").isGreaterThan(before);
        second.close();
        first.close();
    }
}
