package io.github.aindriub.dataprism.hazelcast;

import com.hazelcast.core.HazelcastInstance;
import com.hazelcast.map.IMap;
import io.github.aindriub.dataprism.core.metrics.PrivacyMetrics;
import io.github.aindriub.dataprism.hazelcast.MemberCards.Card;
import io.github.aindriub.dataprism.hazelcast.seal.KeyCheckValue;
import io.github.aindriub.dataprism.hazelcast.seal.Opened;
import io.github.aindriub.dataprism.hazelcast.seal.Sealer;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

import static io.github.aindriub.dataprism.hazelcast.MemberFixture.LEASE;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** How a card is written: the one write in flight, its marks, {@code publishNow}, the digest and the stamps. */
class MemberCardWriteProtocolTest extends MemberFixture.Cases {

    @Test
    void aCardIsRefreshedWhenHalfItsLeaseIsSpent() {
        Pair pair = pair();
        String key = pair.a().memberCards().orElseThrow().keyForTest(MemberFixture.uuidOf(pair.a()));
        String first = MemberFixture.cardMap(pair.a()).get(key);

        fixture.clock.advance(LEASE.dividedBy(2).minusSeconds(1));
        pair.a().memberCards().orElseThrow().tick();
        assertThat(MemberFixture.cardMap(pair.a()).get(key)).as("less than half spent").isEqualTo(first);

        fixture.clock.advance(Duration.ofSeconds(1));
        pair.a().memberCards().orElseThrow().tick();
        assertThat(MemberFixture.cardMap(pair.a()).get(key)).as("half spent").isNotEqualTo(first);
    }

    @Test
    void aPurposeKeyAddedLaterIsCarriedByTheNextCard() {
        Pair pair = pair();
        pair.a().memberCards().orElseThrow().addPurposeKey("test-link-1", MemberFixture.filled('l'));
        MemberCards reader = pair.b().memberCards().orElseThrow();
        String key = reader.keyForTest(MemberFixture.uuidOf(pair.a()));
        Opened opened = Sealer.builder(TestMembers.KEYS, PrivacyMetrics.none()).build()
                .open(PrivacyCluster.MEMBER_CARD_MAP, key, MemberFixture.cardMap(pair.b()).get(key));
        assertThat(Card.decode(opened.plaintext()).keyCheckValues()).containsKey("test-link-1");
        assertThat(Card.decode(opened.plaintext()).keyCheckValues().get("test-link-1"))
                .isEqualTo(KeyCheckValue.compute("test-link-1", MemberFixture.filled('l')));
    }

    /** On a ForkJoinPool worker a plain future wait would be unbounded. */
    @Test
    @Timeout(120)
    void aTickOnACommonPoolThreadIsBoundedWhileTheCardKeyIsLocked() throws Exception {
        Pair pair = pairWithShortWaitsOnA();
        MemberCards cards = pair.a().memberCards().orElseThrow();
        MemberFixture.cardMap(pair.b()).lock(cards.keyForTest(MemberFixture.uuidOf(pair.a())));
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
        IMap<String, String> locker = MemberFixture.cardMap(pair.b());
        String keyA = cards.keyForTest(MemberFixture.uuidOf(pair.a()));
        locker.lock(keyA);
        fixture.clock.advance(LEASE.dividedBy(2));
        int before = cards.writesStarted();

        for (int i = 0; i < 11; i++) {
            cards.tick();
        }
        assertThat(cards.writesStarted() - before).as("writes started under the lock").isEqualTo(1);
        assertThat(cards.writeOutstanding()).isTrue();

        locker.unlock(keyA);
        assertThat(MemberFixture.await(30, () -> !cards.writeOutstanding())).as("the queued write completed").isTrue();
        cards.tick();
        assertThat(pair.a().securityStatus().serving()).as("the next tick publishes again").isTrue();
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
        assertThat(MemberFixture.await(30, () -> !cards.sentinelWriteOutstanding())).isTrue();
        cards.tick();
        assertThat(pair.a().securityStatus().serving()).isTrue();
    }

    /** A key added while a card write is under way is not in that card: the next tick must publish again. */
    @Test
    void aPurposeKeyAddedDuringACardWriteIsPublishedByTheNextTick() {
        Pair pair = pair();
        MemberCards cards = pair.a().memberCards().orElseThrow();
        UUID memberA = MemberFixture.uuidOf(pair.a());
        String key = cards.keyForTest(memberA);
        boolean[] added = new boolean[1];
        cards.afterCardBuilt = () -> {
            if (!added[0]) {
                added[0] = true;
                cards.addPurposeKey("test-link-1", MemberFixture.filled('l'));
            }
        };

        fixture.clock.advance(LEASE.dividedBy(2));
        cards.tick();
        cards.afterCardBuilt = () -> { };
        cards.tick();

        Opened opened = Sealer.builder(TestMembers.KEYS, PrivacyMetrics.none()).build()
                .open(PrivacyCluster.MEMBER_CARD_MAP, key, MemberFixture.cardMap(pair.b()).get(key));
        assertThat(Card.decode(opened.plaintext()).keyCheckValues()).containsKey("test-link-1");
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
    void aChangeOfTheReportedDigestPublishesACardBeforeHalfLeaseAndNeverTwoWritesAtOnce() {
        Pair pair = pair();
        MemberCards cards = pair.a().memberCards().orElseThrow();
        MemberCards.Declarations declarations = MemberCards.declarations(pair.a().instance());
        int before = cards.writesStarted();
        PauseDocument.Digest digest = cardDoc(1, "a").digest();

        declarations.report(digest);

        assertThat(MemberFixture.await(30, () -> cards.writesStarted() == before + 1 && !cards.writeOutstanding()))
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
        IMap<String, String> locker = MemberFixture.cardMap(pair.b());
        String keyA = cards.keyForTest(MemberFixture.uuidOf(pair.a()));
        locker.lock(keyA);
        int before = cards.writesStarted();
        long sequenceBefore = cardOf(pair.a()).cardSequence();

        declarations.report(cardDoc(1, "a").digest());
        // The write is counted after the flag is taken, on the wrapper's executor: wait for both.
        assertThat(MemberFixture.await(30, () -> cards.writeOutstanding() && cards.writesStarted() - before == 1)).isTrue();
        PauseDocument.Digest latest = cardDoc(3, "a", "b", "c").digest();
        declarations.report(cardDoc(2, "a", "b").digest());
        declarations.report(latest);
        cards.tick();
        assertThat(cards.writesStarted() - before).as("never two writes at once").isEqualTo(1);
        assertThat(declarations.marked()).as("the mark is held for the next pass").isTrue();

        locker.unlock(keyA);
        assertThat(MemberFixture.await(30, () -> !cards.writeOutstanding() && cards.writesStarted() - before == 2))
                .as("exactly one further write").isTrue();
        Card card = cardOf(pair.a());
        assertThat(card.pauseDigest()).isEqualTo(latest);
        assertThat(card.cardSequence()).isGreaterThan(sequenceBefore + 1);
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
        assertThat(MemberFixture.await(30, () -> !cards.writeOutstanding())).isTrue();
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
            assertThat(MemberFixture.await(30, () -> !cards.writeOutstanding())).as("the flag is clear").isTrue();
            assertThat(declarations.marked()).as("the mark is set").isTrue();
            declarations.stampingFault = () -> { };
            int before = cards.writesStarted();
            cards.tick();
            assertThat(cards.writesStarted()).isEqualTo(before + 1);
            assertThat(MemberFixture.await(30, () -> !cards.writeOutstanding())).isTrue();
        }
    }

    /** The tick that started the held write; it returns when the write completes or its wait times out. */
    private CompletableFuture<Void> heldTick;

    /** Holds a card write of A in flight by locking its card key from B, and returns the key. */
    private String holdAWriteOfA(Pair pair) {
        MemberCards cards = pair.a().memberCards().orElseThrow();
        String keyA = cards.keyForTest(MemberFixture.uuidOf(pair.a()));
        MemberFixture.cardMap(pair.b()).lock(keyA);
        fixture.clock.advance(LEASE.dividedBy(2));
        int before = cards.writesStarted();
        heldTick = CompletableFuture.runAsync(cards::tick);
        assertThat(MemberFixture.await(30, () -> cards.writesStarted() > before)).as("the write was started").isTrue();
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

        assertThat(MemberFixture.await(2, waiting::isDone)).as("it does not return while the write is held").isFalse();
        MemberFixture.cardMap(pair.b()).unlock(keyA);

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
            MemberFixture.cardMap(pair.b()).unlock(keyA);
        }
        assertThat(MemberFixture.await(30, () -> !cards.writeOutstanding())).isTrue();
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
        assertThat(MemberFixture.await(10, () -> waiter.getState() == Thread.State.TIMED_WAITING
                || waiter.getState() == Thread.State.WAITING)).as("the waiter is waiting").isTrue();
        waiter.interrupt();
        waiter.join(30_000);

        assertThat(threw.get()).isTrue();
        assertThat(interruptedAfter.get()).as("the interrupt flag is set again").isTrue();
        assertThat(cards.writeOutstanding()).isTrue();
        assertThat(declarations.marked()).isEqualTo(markBefore);
        MemberFixture.cardMap(pair.b()).unlock(keyA);
        assertThat(MemberFixture.await(30, () -> !cards.writeOutstanding())).isTrue();
        heldTick.get(30, TimeUnit.SECONDS);
    }

    @Test
    @Timeout(240)
    void entryPointsUnderAHeldFlagNeverThrowSetOnlyTheMarkTheySpecifyAndCloseSetsNone() {
        fixture.writeTimeout = SHORT_WAIT;
        PrivacyCluster[] wrappers = twoWrappers();
        MemberCards first = wrappers[0].memberCards().orElseThrow();
        MemberCards second = wrappers[1].memberCards().orElseThrow();
        MemberCards.Declarations declarations = MemberCards.declarations(wrappers[0].instance());
        String keyA = first.keyForTest(MemberFixture.uuidOf(wrappers[0]));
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
            second.addPurposeKey("test-link-5", MemberFixture.filled('5'));
            assertThat(declarations.marked()).isTrue();

            // T3: a pass due because the mark is set loses the race; the mark stays.
            second.tick();
            assertThat(declarations.marked()).isTrue();

            // T7: a wrapper's close() sets no mark (checked on a clean mark below).
        } finally {
            releaseKey(wrappers[0].instance(), keyA);
        }
        assertThat(MemberFixture.await(30, () -> !first.writeOutstanding())).isTrue();
        // X1: the generation moved while the write was held, so the mark is set; one further write carries the key.
        second.tick();
        assertThat(MemberFixture.await(30, () -> !first.writeOutstanding() && !second.writeOutstanding())).isTrue();
        assertThat(cardOf(wrappers[0]).keyCheckValues()).containsKey("test-link-5");
        wrappers[1].close();
        assertThat(declarations.marked()).as("close sets no mark").isFalse();
        wrappers[0].close();
    }

    @Test
    @Timeout(240)
    void aJoinerBehindAHeldWriteIsSeededWhenTheLastBuildIsUnderALeaseOldAndNotSeededWhenOlder() {
        long[] nanos = {1_000_000_000L};
        HazelcastInstance instance = instanceWithNano(nanos);
        fixture.writeTimeout = SHORT_WAIT;
        PrivacyCluster first = wrapperOn(instance, fixture.clock);
        fixture.writeTimeout = PrivacyCluster.DEFAULT_CARD_WRITE_TIMEOUT;
        String keyA = first.memberCards().orElseThrow().keyForTest(MemberFixture.uuidOf(first));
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
        assertThat(MemberFixture.await(30, () -> !first.memberCards().orElseThrow().writeOutstanding())).isTrue();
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
            assertThat(MemberFixture.await(30, () -> !cards.writeOutstanding())).isTrue();
            // Finish the pass report(d2) woke: beside the next tick it can write a third card, or count one late.
            cards.drainExecutorForTest();
            cards.tick();
            assertThat(MemberFixture.await(30, () -> !cards.writeOutstanding())).isTrue();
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
        MemberFixture.cardMap(pair.b()).unlock(keyA);
        assertThat(MemberFixture.await(30, () -> !cards.writeOutstanding())).isTrue();
        assertThat(declarations.marked()).as("X1's atomic step saw the digest move").isTrue();
        fixture.clock.advance(Duration.ofSeconds(1));
        cards.tick();
        assertThat(MemberFixture.await(30, () -> !cards.writeOutstanding())).isTrue();
        assertThat(cardOf(pair.a()).pauseDigest()).isEqualTo(moved);
    }

    @Test
    @Timeout(240)
    void aCardLeaseRunsFromTheWritersOwnReadingAtW2NotFromASecondReadingTakenLater() {
        Pair pair = pair();
        MemberCards cards = pair.a().memberCards().orElseThrow();
        assertThat(MemberFixture.await(30, () -> !cards.writeOutstanding())).isTrue();
        fixture.clock.advance(LEASE.dividedBy(2));
        Instant reading = fixture.clock.instant();
        cards.writeStage = at -> {
            if (at.equals("readings")) {
                fixture.clock.advance(Duration.ofSeconds(20));
            }
        };

        cards.tick();
        assertThat(MemberFixture.await(30, () -> !cards.writeOutstanding())).isTrue();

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
        assertThat(MemberFixture.await(30, () -> !second.memberCards().orElseThrow().writeOutstanding())).isTrue();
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
            assertThat(MemberFixture.await(30, () -> !cards.writeOutstanding())).isTrue();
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
        assertThat(MemberFixture.await(10, () -> waiter.getState() == Thread.State.TIMED_WAITING
                || waiter.getState() == Thread.State.WAITING)).as("the waiter is waiting").isTrue();
        assertThat(MemberFixture.await(10, () -> System.nanoTime() - start >= releaseAfter.toNanos())).isTrue();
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
        MemberFixture.TestClock clockOne = new MemberFixture.TestClock();
        MemberFixture.TestClock clockTwo = new MemberFixture.TestClock();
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
        assertThat(MemberFixture.await(30, () -> !second.writeOutstanding())).isTrue();

        clockTwo.advance(LEASE.dividedBy(2));
        int c = second.writesStarted();
        second.tick();
        assertThat(second.writesStarted()).as("only its own clock passed L/2").isEqualTo(c + 1);
        two.close();
        one.close();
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
    void aPauseCommittingWhileACardWriteIsHeldReturnsAtOnceAndOneWriteFollowsCarryingTheLatestDigest() {
        Pair pair = pair();
        HazelcastOversightState state = new HazelcastOversightState(pair.a());
        try {
            String keyA = holdAWriteOfA(pair);
            long started = System.nanoTime();
            state.pauseTool("held-write");
            assertThat(Duration.ofNanos(System.nanoTime() - started)).as("the change notice never waits for a write")
                    .isLessThan(Duration.ofSeconds(3));
            MemberFixture.cardMap(pair.b()).unlock(keyA);
            heldTick.join();
            MemberCards cards = pair.a().memberCards().orElseThrow();
            assertThat(MemberFixture.await(30, () -> !cards.writeOutstanding())).isTrue();
            fixture.clock.advance(Duration.ofSeconds(1));
            cards.tick();
            assertThat(MemberFixture.await(30, () -> !cards.writeOutstanding()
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
        String keyA = first.keyForTest(MemberFixture.uuidOf(wrappers[0]));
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
        assertThat(MemberFixture.await(30, () -> !first.writeOutstanding())).isTrue();
        assertThat(declarations.marked()).as("X1: the generation moved while the write was held").isTrue();
        wrappers[0].close();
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
