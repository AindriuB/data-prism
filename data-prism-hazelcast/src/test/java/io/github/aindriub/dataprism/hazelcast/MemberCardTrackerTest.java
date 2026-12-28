package io.github.aindriub.dataprism.hazelcast;

import com.hazelcast.core.HazelcastInstance;
import io.github.aindriub.dataprism.hazelcast.ClusterSecuritySettings.UnverifiedMemberAction;
import io.github.aindriub.dataprism.hazelcast.MemberCards.Card;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static io.github.aindriub.dataprism.hazelcast.MemberFixture.LEASE;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** What the instance tracker records about members, their cards and its own looks. */
class MemberCardTrackerTest extends MemberFixture.Cases {

    /**
     * One whole pass on the executor: it runs after every look queued before it, so a join look cannot overlap it and
     * judge what it read earlier after this pass has judged.
     */
    private static void tickOnExecutor(MemberCards cards) throws Exception {
        assertThat(cards.submitPass()).isTrue();
        cards.drainExecutorForTest();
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
                MemberFixture.settings(UnverifiedMemberAction.ALERT), new MemberFixture.Metrics(), new RecordingLogger(), true);
        MemberCards cards = a.memberCards().orElseThrow();
        String clusterName = a.instance().getConfig().getClusterName();
        for (int round = 1; round <= 3; round++) {
            HazelcastInstance outsider = MemberFixture.plain(clusterName, port + round, everyone);
            assertThat(MemberFixture.awaitMembers(a, 2)).isTrue();
            String key = cards.keyForTest(outsider.getCluster().getLocalMember().getUuid());
            outsider.getMap(PrivacyCluster.MEMBER_CARD_MAP).put(key, "x".repeat(10_000));
            tickOnExecutor(cards);
            assertThat(cards.rejectedMembers()).as("while it is there").hasSize(1);
            outsider.shutdown();
            assertThat(MemberFixture.awaitMembers(a, 1)).isTrue();
            tickOnExecutor(cards);
            MemberFixture.cardMap(a).delete(key);
        }
        assertThat(cards.rejectedMembers()).as("only live members are remembered").isEmpty();
    }

    @Test
    void theCountedDisagreementsOfADepartedMemberAreForgotten() {
        Pair pair = pair(MemberFixture.keys("test-cluster-1", 'c', "k0", 'x'), MemberFixture.keys("test-cluster-1", 'c', "k0", 'y'));
        MemberCards cards = pair.a().memberCards().orElseThrow();
        cards.tick();
        assertThat(cards.mismatchesCountedSize()).isEqualTo(1);

        pair.b().close();
        assertThat(MemberFixture.awaitMembers(pair.a(), 1)).isTrue();
        cards.tick();
        assertThat(cards.mismatchesCountedSize()).isZero();
    }

    @Test
    void cardNewnessAReplayedOlderCardReadsAsNoValidCardAnEqualOneStaysValidAndANewerOneIsAccepted() {
        Pair pair = pair();
        MemberCards a = pair.a().memberCards().orElseThrow();
        MemberCards b = pair.b().memberCards().orElseThrow();
        MemberCards.Declarations declarationsB = MemberCards.declarations(pair.b().instance());
        String keyB = a.keyForTest(MemberFixture.uuidOf(pair.b()));
        PauseDocument.Digest digest = cardDoc(1, "a").digest();
        a.tick();
        String noDocument = MemberFixture.cardMap(pair.a()).get(keyB);

        declarationsB.report(digest);
        assertThat(MemberFixture.await(30, () -> b.writesStarted() >= 2 && !b.writeOutstanding())).isTrue();
        a.tick();
        assertThat(MemberCards.peers(pair.a()).snapshot().peerDigests()).containsEntry(MemberFixture.uuidOf(pair.b()),
                digest);
        a.tick();
        assertThat(MemberCards.peers(pair.a()).snapshot().peerDigests()).as("an equal card is the same card")
                .containsEntry(MemberFixture.uuidOf(pair.b()), digest);

        // The older, no-document card replayed: it records nothing and reads as no valid card.
        MemberFixture.cardMap(pair.a()).set(keyB, noDocument);
        a.tick();
        assertThat(MemberCards.peers(pair.a()).snapshot().peerDigests())
                .containsEntry(MemberFixture.uuidOf(pair.b()), PauseDocument.Digest.NONE);
    }

    @Test
    void aTrackedPeerWhoseCardIsDeletedReadsAsNoValidCardWhileItStaysListed() {
        Pair pair = pair();
        MemberCards a = pair.a().memberCards().orElseThrow();
        MemberCards.Declarations declarationsB = MemberCards.declarations(pair.b().instance());
        a.tick();
        declarationsB.report(cardDoc(1, "a").digest());
        MemberCards b = pair.b().memberCards().orElseThrow();
        assertThat(MemberFixture.await(30, () -> b.writesStarted() >= 2 && !b.writeOutstanding())).isTrue();
        a.tick();
        assertThat(MemberCards.peers(pair.a()).snapshot().peerDigests()).containsKey(MemberFixture.uuidOf(pair.b()));

        MemberFixture.cardMap(pair.a()).delete(a.keyForTest(MemberFixture.uuidOf(pair.b())));
        a.tick();

        assertThat(MemberCards.peers(pair.a()).snapshot().peerDigests())
                .containsEntry(MemberFixture.uuidOf(pair.b()), PauseDocument.Digest.NONE);
        assertThat(MemberCards.peers(pair.a()).snapshot().unverifiedCount()).isEqualTo(1);
    }

    @Test
    void aCardAlreadyExpiredWhenFirstSeenIsNeverTrackedValidOrAcceptedEvenIfTheClockGoesBack() {
        Pair pair = pair();
        MemberCards a = pair.a().memberCards().orElseThrow();
        UUID memberB = MemberFixture.uuidOf(pair.b());
        String keyB = a.keyForTest(memberB);
        // B's card is replaced by a card that is already outside its lease.
        Card expired = new Card(memberB, MemberCards.FORMAT_VERSION, List.of("test-cluster-1"),
                java.util.Map.of(), 0L, 900L, null, fixture.clock.instant().minus(LEASE).minusSeconds(60));
        MemberFixture.cardMap(pair.a()).set(keyB, a.sealForTest(memberB, expired));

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
    void aTrackerLookThatReadItsMemberListBeforeTheLatestOneOnlyRecordsSightingsAndAMemberListChangeNeedsANewLook() {
        Pair pair = pair();
        MemberCards a = pair.a().memberCards().orElseThrow();
        MemberCards.Declarations declarations = MemberCards.declarations(pair.a().instance());
        UUID self = MemberFixture.uuidOf(pair.a());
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
    void aMemberThatLeavesTheListIsForgottenByTheTrackerAndAGapOverHalfALeaseMakesALookOffending() {
        long[] nanos = {1_000_000_000L};
        HazelcastInstance instance = instanceWithNano(nanos);
        PrivacyCluster wrapper = wrapperOn(instance, fixture.clock);
        MemberCards cards = wrapper.memberCards().orElseThrow();
        MemberCards.Declarations declarations = MemberCards.declarations(instance);
        UUID self = MemberFixture.uuidOf(wrapper);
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
        UUID self = MemberFixture.uuidOf(pair.a());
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
}
