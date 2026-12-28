package io.github.aindriub.dataprism.hazelcast;

import com.hazelcast.cluster.MembershipEvent;
import com.hazelcast.cluster.MembershipListener;
import com.hazelcast.config.Config;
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
import io.github.aindriub.dataprism.hazelcast.seal.KeyCheckValue;
import io.github.aindriub.dataprism.hazelcast.seal.KeyedNames;
import io.github.aindriub.dataprism.hazelcast.seal.Opened;
import io.github.aindriub.dataprism.hazelcast.seal.Sealer;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.OptionalInt;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import static io.github.aindriub.dataprism.hazelcast.MemberFixture.GRACE;
import static io.github.aindriub.dataprism.hazelcast.MemberFixture.LEASE;
import static io.github.aindriub.dataprism.hazelcast.MemberFixture.passOnExecutor;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.catchThrowable;

/** What a card holds, how it is read, and what a replayed, deleted, foreign or disagreeing card does. */
class MemberCardVerificationTest extends MemberFixture.Cases {

    // ---- what a card holds ---------------------------------------------------------------------------------

    @Test
    void aCardOpensKnowingOnlyTheLiveMemberUuid() {
        Pair pair = pair();
        UUID uuid = MemberFixture.uuidOf(pair.a());
        // A reader with the keys and a member UUID, and nothing else, finds and opens the card.
        String key = new KeyedNames(TestMembers.KEYS).mapKey(PrivacyCluster.MEMBER_CARD_MAP, uuid.toString());
        String stored = MemberFixture.cardMap(pair.b()).get(key);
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
        IMap<String, String> cards = MemberFixture.cardMap(pair.a());
        String keyA = pair.a().memberCards().orElseThrow().keyForTest(MemberFixture.uuidOf(pair.a()));
        String keyB = pair.a().memberCards().orElseThrow().keyForTest(MemberFixture.uuidOf(pair.b()));
        cards.set(keyB, cards.get(keyA));
        pair.a().memberCards().orElseThrow().tick();
        assertThat(pair.a().memberCards().orElseThrow().verifiedMembers()).containsExactly(MemberFixture.uuidOf(pair.a()));
        assertThat(pair.metricsA().count(Metric.CLUSTER_SEAL_TAMPER)).isEqualTo(1);
    }

    @Test
    void theCardsOfAClusterAreVerifiedAndTellTheRulesTheyFeed() {
        Pair pair = pair();
        MemberCards cards = pair.a().memberCards().orElseThrow();
        cards.tick();
        assertThat(cards.verifiedMembers()).containsExactlyInAnyOrder(MemberFixture.uuidOf(pair.a()),
                MemberFixture.uuidOf(pair.b()));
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
        String card = (String) contents.get(pair.a().memberCards().orElseThrow().keyForTest(MemberFixture.uuidOf(pair.a())));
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
        UUID memberB = MemberFixture.uuidOf(pair.b());
        String key = cards.keyForTest(memberB);
        String old = MemberFixture.cardMap(pair.a()).get(key);

        fixture.clock.advance(Duration.ofSeconds(40));
        pair.b().memberCards().orElseThrow().tick();
        cards.tick();
        assertThat(MemberFixture.cardMap(pair.a()).get(key)).as("B refreshed its card").isNotEqualTo(old);

        MemberFixture.cardMap(pair.a()).set(key, old);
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
        MemberFixture.cardMap(pair.a()).delete(cards.keyForTest(MemberFixture.uuidOf(pair.b())));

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
        MemberFixture.cardMap(pair.a()).set(cards.keyForTest(stranger), cards.sealForTest(stranger, card));

        cards.tick();
        assertThat(cards.verifiedMembers()).doesNotContain(stranger).hasSize(2);
        assertThat(cards.unverifiedCount()).isZero();
        assertThat(pair.a().securityStatus().memberCount()).isEqualTo(2);
    }

    @Test
    void aCardSealedForAnotherUuidUnderThisMembersKeyIsNotThisMembers() {
        Pair pair = pair();
        MemberCards cards = pair.a().memberCards().orElseThrow();
        UUID memberB = MemberFixture.uuidOf(pair.b());
        // An authentic card that names a different member, written under B's key.
        Card named = new Card(UUID.randomUUID(), MemberCards.FORMAT_VERSION, List.of("test-cluster-1"), Map.of(), 0L,
                fixture.clock.instant().plus(LEASE));
        MemberFixture.cardMap(pair.a()).set(cards.keyForTest(memberB), cards.sealForTest(memberB, named));

        cards.tick();
        assertThat(cards.verifiedMembers()).doesNotContain(memberB);
        assertThat(cards.unverifiedCount()).isEqualTo(1);
    }

    @Test
    void aForgedCardIsOneTamperCountHoweverOftenItIsLookedAt() {
        Pair pair = pair();
        MemberCards cards = pair.a().memberCards().orElseThrow();
        MemberFixture.cardMap(pair.a()).set(cards.keyForTest(MemberFixture.uuidOf(pair.b())), "dps1.test-cluster-1.not.a.card");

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
        for (UUID member : List.of(MemberFixture.uuidOf(pair.a()), MemberFixture.uuidOf(pair.b()))) {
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
        assertThat(MemberFixture.await(30, () -> !pair.a().securityStatus().serving())).isTrue();
        assertThat(pair.a().securityStatus().serving()).isFalse();
        assertThatThrownBy(pair.a()::servingInstance).isInstanceOf(ClusterOperationRefusedException.class);

        passOnExecutor(cards, () -> { });
        assertThat(MemberFixture.await(30, () -> pair.a().securityStatus().serving())).as("a good look serves again")
                .isTrue();
    }

    /** A member that locks the card key of another must not stall its refresh, its status or its close. */
    @Test
    @Timeout(120)
    void aLockedCardKeyDoesNotBlockTheRefreshAndTheMemberStopsServing() {
        Pair pair = pairWithShortWaitsOnA();
        MemberCards cards = pair.a().memberCards().orElseThrow();
        IMap<String, String> lockerView = MemberFixture.cardMap(pair.b());
        String keyA = cards.keyForTest(MemberFixture.uuidOf(pair.a()));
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
        UUID memberB = MemberFixture.uuidOf(pair.b());
        Card other = new Card(memberB, MemberCards.FORMAT_VERSION + 1, List.of("test-cluster-1"), Map.of(), 0L,
                fixture.clock.instant().plus(LEASE));
        MemberFixture.cardMap(pair.a()).set(cards.keyForTest(memberB), cards.sealForTest(memberB, other));

        cards.tick();
        assertThat(cards.verifiedMembers()).doesNotContain(memberB);
        assertThat(cards.unverifiedCount()).isEqualTo(1);
    }

    @Test
    void aReaderWhoseClockRunsAheadByLessThanTheSkewToleranceKeepsAHealthyMember() {
        Pair pair = pair();
        MemberCards cards = pair.a().memberCards().orElseThrow();
        UUID memberB = MemberFixture.uuidOf(pair.b());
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
        MemberFixture.cardMap(pair.b()).lock(cards.keyForTest(MemberFixture.uuidOf(pair.a())));

        fixture.clock.advance(LEASE.plusSeconds(1));
        cards.tick();

        assertThat(cards.verifiedMembers()).as("its own card is still readable").contains(MemberFixture.uuidOf(pair.a()));
        assertThat(pair.a().securityStatus().serving()).isFalse();
        assertThat(pair.a().securityStatus().reason()).isEqualTo(ClusterSecurityStatus.Reason.CARDS_UNAVAILABLE);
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
            assertThat(MemberFixture.await(30, () -> members[0].instance().getPartitionService().isClusterSafe())).isTrue();
            HazelcastInstance owner = members[1].instance();
            String[] key = new String[1];
            assertThat(MemberFixture.await(30, () -> {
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
        Pair pair = pair(MemberFixture.keys("test-cluster-1", 'c', "k0", 'x'), MemberFixture.keys("test-cluster-1", 'c', "k0", 'y'));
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
                MemberFixture.settings(UnverifiedMemberAction.REFUSE), new MemberFixture.Metrics(), new RecordingLogger(), false);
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
        HazelcastInstance impostor = startWithUuid(impostorConfig, MemberFixture.uuidOf(a));
        try {
            assertThat(joined.await(5, TimeUnit.SECONDS)).as("the impostor never joins").isFalse();
            MemberCards cards = a.memberCards().orElseThrow();
            cards.tick();
            assertThat(a.instance().getCluster().getMembers()).hasSize(1);
            assertThat(cards.verifiedMembers()).containsExactly(MemberFixture.uuidOf(a));
            assertThat(a.securityStatus().memberCount()).isEqualTo(1);
            assertThat(a.securityStatus().unverifiedCount()).isZero();
        } finally {
            impostor.shutdown();
        }
    }

    @Test
    void theStatusTextNamesNoUuidNoAddressAndNoKey() {
        Pair pair = pair();
        MemberFixture.cardMap(pair.a()).delete(pair.a().memberCards().orElseThrow().keyForTest(MemberFixture.uuidOf(pair.b())));
        fixture.clock.advance(GRACE);
        pair.a().memberCards().orElseThrow().tick();
        String text = pair.a().securityStatus().text() + " " + pair.a().securityStatus();
        assertThat(text).contains("not serving");
        assertThat(text).doesNotContain(MemberFixture.uuidOf(pair.a()).toString()).doesNotContain(MemberFixture.uuidOf(pair.b()).toString())
                .doesNotContain("127.0.0.1").doesNotContain("test-cluster-1").doesNotContain("test-name-1");
    }

    @Test
    void aVersionOneCardDoesNotOpenAsACardAndItsMemberReadsUnverified() throws Exception {
        Pair pair = pair();
        MemberCards cards = pair.a().memberCards().orElseThrow();
        UUID memberB = MemberFixture.uuidOf(pair.b());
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
        MemberFixture.cardMap(pair.a()).set(key, Sealer.builder(TestMembers.KEYS, PrivacyMetrics.none()).build()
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
                .open(PrivacyCluster.MEMBER_CARD_MAP, cards.keyForTest(MemberFixture.uuidOf(pair.b())),
                        MemberFixture.cardMap(pair.a()).get(cards.keyForTest(MemberFixture.uuidOf(pair.b())))).plaintext());
        assertThat(card.pauseDigest()).as("the no-document marker, never Digest(empty)").isNull();
        assertThat(cards.verifiedMembers()).contains(MemberFixture.uuidOf(pair.b()));
        PauseDocument.PeerView view = MemberCards.peers(pair.a()).snapshot();
        assertThat(view.peerDigests()).as("a valid no-document card carries no digest").isEmpty();
        assertThat(view.unverifiedCount()).isZero();
        assertThat(view.lookCompleted()).isTrue();
    }
}
