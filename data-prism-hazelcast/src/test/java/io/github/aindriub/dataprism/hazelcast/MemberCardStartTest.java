package io.github.aindriub.dataprism.hazelcast;

import com.hazelcast.config.Config;
import com.hazelcast.core.Hazelcast;
import com.hazelcast.core.HazelcastInstance;
import com.hazelcast.map.IMap;
import io.github.aindriub.dataprism.core.metrics.Metric;
import io.github.aindriub.dataprism.core.refusal.ClusterOperationRefusedException;
import io.github.aindriub.dataprism.hazelcast.ClusterSecuritySettings.UnverifiedMemberAction;
import io.github.aindriub.dataprism.hazelcast.seal.ClusterKeys;
import io.github.aindriub.dataprism.hazelcast.seal.KeyedNames;
import io.github.aindriub.dataprism.hazelcast.seal.Sealer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import java.time.Clock;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

import static io.github.aindriub.dataprism.hazelcast.MemberFixture.GRACE;
import static io.github.aindriub.dataprism.hazelcast.MemberFixture.LEASE;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** How a wrapper starts: slow first writes, the settings record, and a start that fails. */
class MemberCardStartTest extends MemberFixture.Cases {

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
        var environment = fixture.environment(new MemberFixture.Metrics(), new RecordingLogger());
        var settings = MemberFixture.settings(UnverifiedMemberAction.REFUSE);
        PrivacyCluster first = PrivacyCluster.using(instance, false, Duration.ofMinutes(1), TestMembers.KEYS,
                settings, environment);
        Sealer registered = registeredSealer(first);
        var blockedEnvironment = shortWriteEnvironment();
        HazelcastInstance outsider = MemberFixture.plain(config.getClusterName(), port + 1, everyone);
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
        var environment = fixture.environment(new MemberFixture.Metrics(), new RecordingLogger());
        var settings = MemberFixture.settings(UnverifiedMemberAction.ALERT);
        PrivacyCluster serving = PrivacyCluster.using(instance, false, Duration.ofMinutes(1), TestMembers.KEYS,
                settings, environment);
        Sealer registered = registeredSealer(serving);
        var blockedEnvironment = shortWriteEnvironment();
        HazelcastInstance outsider = MemberFixture.plain(config.getClusterName(), port + 1, everyone);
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
        return new PrivacyCluster.Environment(fixture.clock, new MemberFixture.Metrics(), new RecordingLogger().logger(),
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
                    MemberFixture.settings(UnverifiedMemberAction.REFUSE), shortWriteEnvironment());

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
                    MemberFixture.settings(UnverifiedMemberAction.REFUSE), shortWriteEnvironment());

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
                    MemberFixture.settings(UnverifiedMemberAction.REFUSE), shortWriteEnvironment()))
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
                MemberFixture.settings(UnverifiedMemberAction.REFUSE), environment);
        PrivacyCluster second = PrivacyCluster.using(tuned, false, Duration.ofMinutes(1), TestMembers.KEYS,
                MemberFixture.settings(UnverifiedMemberAction.REFUSE), environment);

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
                    Duration.ofMinutes(1), TestMembers.KEYS, MemberFixture.settings(UnverifiedMemberAction.REFUSE),
                    environment);
            assertThat(member.memberCards().orElseThrow().startupWriteBound()).as(expected.getKey())
                    .isEqualTo(expected.getValue());
            member.close();
        }
    }

    @Test
    void aWrapperWithDifferentSettingsIsRefusedWithTheSettingsMismatchCodeAndIsClosed() {
        String name = TestMembers.uniqueName("settings");
        int port = FreePorts.consecutive(1);
        Config config = PrivacyCluster.configure(ClusterMembership.tcpIp(name, List.of("127.0.0.1:" + port))
                .withPort(port).withInterface("127.0.0.1").toConfig());
        HazelcastInstance instance = Hazelcast.newHazelcastInstance(config);
        var environment = fixture.environment(new MemberFixture.Metrics(), new RecordingLogger());
        var settings = MemberFixture.settings(UnverifiedMemberAction.REFUSE);
        PrivacyCluster first = PrivacyCluster.using(instance, false, Duration.ofMinutes(1), TestMembers.KEYS,
                settings, environment);
        String cardBefore = (String) instance.getMap(PrivacyCluster.MEMBER_CARD_MAP)
                .get(first.memberCards().orElseThrow().keyForTest(MemberFixture.uuidOf(first)));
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
                .get(first.memberCards().orElseThrow().keyForTest(MemberFixture.uuidOf(first))))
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
        third.memberCards().orElseThrow().addPurposeKey("test-link-9", MemberFixture.filled('9'));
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
        var environment = fixture.environment(new MemberFixture.Metrics(), new RecordingLogger());

        assertThatThrownBy(() -> PrivacyCluster.using(instance, false, Duration.ofMinutes(1), TestMembers.KEYS,
                MemberFixture.settings(UnverifiedMemberAction.REFUSE), environment))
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
        var environment = fixture.environment(new MemberFixture.Metrics(), new RecordingLogger());
        PrivacyCluster wrapper = PrivacyCluster.using(instance, false, Duration.ofMinutes(1), TestMembers.KEYS,
                MemberFixture.settings(UnverifiedMemberAction.REFUSE), environment);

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
        var environment = fixture.environment(new MemberFixture.Metrics(), new RecordingLogger());
        var settings = MemberFixture.settings(UnverifiedMemberAction.REFUSE);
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
        assertThat(MemberFixture.await(30, () -> !declarations.writeOutstanding()))
                .as("the abandoned start's card write has completed").isTrue();

        PrivacyCluster later = PrivacyCluster.using(instance, false, Duration.ofMinutes(1), TestMembers.KEYS,
                settings, environment);
        assertThat(later.securityStatus().serving()).isTrue();
        later.close();
    }

    // ---- 228: the remaining card-protocol, settings and tracker cases --------------------------------------------

    private PrivacyCluster wrapperWith(HazelcastInstance instance, Clock clock, ClusterKeys keys,
                                       ClusterSecuritySettings settings) {
        var environment = new PrivacyCluster.Environment(clock, new MemberFixture.Metrics(),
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
                "test-cluster-0", MemberFixture.filled('p'), TestMembers.KEYS.nameKeyId(),
                TestMembers.KEYS.nameKeyMaterial());
        String cardBefore = (String) instance.getMap(PrivacyCluster.MEMBER_CARD_MAP)
                .get(first.memberCards().orElseThrow().keyForTest(MemberFixture.uuidOf(first)));

        assertThatThrownBy(() -> wrapperWith(instance, fixture.clock, plusOne,
                MemberFixture.settings(UnverifiedMemberAction.REFUSE))).as("227's SealedWrites.register refuses a different "
                + "key set on one instance before the settings check can run, so CLUSTER_SETTINGS_MISMATCH is "
                + "unreachable for key ids").isInstanceOf(IllegalStateException.class);
        assertThat(instance.getMap(PrivacyCluster.MEMBER_CARD_MAP)
                .get(first.memberCards().orElseThrow().keyForTest(MemberFixture.uuidOf(first)))).isEqualTo(cardBefore);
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
        ClusterKeys foreign = new ClusterKeys("other-cluster-1", MemberFixture.filled('x'), null, null, null, null,
                TestMembers.KEYS.nameKeyId(), TestMembers.KEYS.nameKeyMaterial());

        assertThatThrownBy(() -> wrapperWith(other, fixture.clock, foreign,
                MemberFixture.settings(UnverifiedMemberAction.REFUSE))).isInstanceOf(PrivacyClusterRefusal.class)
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
            assertThat(MemberFixture.await(60, entered::get)).as("the recording start is held after recording").isTrue();
            var waiter = pool.submit(() -> wrapperWith(instance, fixture.clock, TestMembers.KEYS, FIVE_SECONDS));
            Duration bound = Duration.ofSeconds(12);
            assertThat(MemberFixture.await((int) bound.toSeconds() + 1, waiter::isDone))
                    .as("still waiting after the startup write bound alone").isFalse();
            assertThat(MemberFixture.await(40, waiter::isDone)).as("gives up at the whole budget").isTrue();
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
                MemberFixture.settings(UnverifiedMemberAction.REFUSE), environment)).isInstanceOf(AssertionError.class);

        assertThat(failing.get()).isNotNull();
        assertThat(failing.get().executorStoppedForTest()).isTrue();
        assertThat(failing.get().listenerRegisteredForTest()).as("the listener was removed and its id cleared")
                .isFalse();
        assertThat(MemberCards.declarationsIfAny(instance).live).isEmpty();
        assertThat(MemberCards.declarationsIfAny(instance).clocks()).as("the unconfirmed record is cleared").isNull();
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
            assertThat(MemberFixture.await(60, entered::get)).isTrue();
            var waiter = pool.submit(() -> wrapperWith(instance, fixture.clock, TestMembers.KEYS, FIVE_SECONDS));
            assertThat(MemberFixture.await(2, waiter::isDone)).as("it waits on the tentative record").isFalse();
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
}
