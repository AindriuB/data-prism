package io.github.aindriub.dataprism.hazelcast;

import com.hazelcast.config.Config;
import com.hazelcast.core.Hazelcast;
import com.hazelcast.core.HazelcastInstance;
import io.github.aindriub.dataprism.core.metrics.PrivacyMetrics;
import io.github.aindriub.dataprism.core.refusal.ClusterOperationRefusedException;
import io.github.aindriub.dataprism.hazelcast.ClusterSecuritySettings.UnverifiedMemberAction;
import io.github.aindriub.dataprism.hazelcast.MemberCards.Card;
import io.github.aindriub.dataprism.hazelcast.seal.Sealer;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Predicate;

import static io.github.aindriub.dataprism.hazelcast.MemberFixture.GRACE;
import static io.github.aindriub.dataprism.hazelcast.MemberFixture.LEASE;
import static io.github.aindriub.dataprism.hazelcast.MemberFixture.passOnExecutor;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Two wrappers of one instance: one gate and one card. */
class MemberCardWrappersTest extends MemberFixture.Cases {

    private static Map<String, Object> oversightEntries(PrivacyCluster wrapper) {
        return new HashMap<>(wrapper.instance().<String, Object>getMap(PrivacyCluster.OVERSIGHT_MAP));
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
        assertThat(MemberFixture.await(30, () -> !wrappers[0].securityStatus().serving())).isTrue();
        assertThat(wrappers[0].securityStatus().serving()).isFalse();
        assertThat(wrappers[1].securityStatus().serving()).as("the calling wrapper alone would serve").isTrue();
        Map<String, Object> before = oversightEntries(wrappers[1]);

        assertThatThrownBy(() -> state.resumeTool("search")).isInstanceOf(ClusterOperationRefusedException.class);
        assertThatThrownBy(() -> state.resumeScope("CASE-A")).isInstanceOf(ClusterOperationRefusedException.class);
        assertThatThrownBy(state::resumeAll).isInstanceOf(ClusterOperationRefusedException.class);
        assertThatThrownBy(() -> index.endScope("CASE-A")).isInstanceOf(ClusterOperationRefusedException.class);
        assertThat(oversightEntries(wrappers[1])).as("nothing was written").isEqualTo(before);

        passOnExecutor(faulty, () -> { });
        assertThat(MemberFixture.await(30, () -> wrappers[0].securityStatus().serving())).isTrue();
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

    @Test
    void aClosedWrapperRefusesAtOnce() {
        PrivacyCluster[] wrappers = twoWrappers();
        assertThat(wrappers[0].servingInstance()).isNotNull();
        wrappers[0].close();
        assertThatThrownBy(wrappers[0]::servingInstance).isInstanceOf(ClusterOperationRefusedException.class);
        assertThat(wrappers[1].servingInstance()).isNotNull();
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
        var environment = fixture.environment(new MemberFixture.Metrics(), new RecordingLogger());
        PrivacyCluster refusing = PrivacyCluster.using(instance, false, Duration.ofMinutes(1), TestMembers.KEYS,
                MemberFixture.settings(UnverifiedMemberAction.REFUSE), environment);
        PrivacyCluster alerting = PrivacyCluster.using(instance, false, Duration.ofMinutes(1), TestMembers.KEYS,
                MemberFixture.settings(UnverifiedMemberAction.ALERT), environment);
        HazelcastInstance outsider = MemberFixture.plain(config.getClusterName(), port + 1, everyone);
        assertThat(MemberFixture.awaitMembers(refusing, 2)).isTrue();
        // The partitions move to the joiner after it joined; do not look while they still do.
        assertThat(MemberFixture.await(30, () -> instance.getPartitionService().isClusterSafe())).isTrue();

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
        assertThat(MemberFixture.awaitMembers(refusing, 1)).isTrue();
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
        wrappers[0].memberCards().orElseThrow().addPurposeKey("test-link-a", MemberFixture.filled('a'));
        wrappers[1].memberCards().orElseThrow().addPurposeKey("test-link-b", MemberFixture.filled('b'));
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
        wrappers[0].memberCards().orElseThrow().addPurposeKey("test-link-a", MemberFixture.filled('a'));
        wrappers[1].memberCards().orElseThrow().addPurposeKey("test-link-b", MemberFixture.filled('b'));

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
            assertThat(MemberFixture.await(30, () -> {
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
            assertThat(MemberFixture.await(30, () -> {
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
        return MemberFixture.await(30, () -> {
            if (wanted.test(cardOf(wrapper)) && !cards.writeOutstanding()) {
                return true;
            }
            cards.submitPass();
            return false;
        });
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
        String keyA = first.keyForTest(MemberFixture.uuidOf(wrappers[0]));
        holdKey(wrappers[0].instance(), keyA);
        try {
            fixture.clock.advance(LEASE.dividedBy(2));
            first.tick();
            assertThat(first.writeOutstanding()).isTrue();
            fixture.clock.advance(LEASE.plusSeconds(1));
        } finally {
            releaseKey(wrappers[0].instance(), keyA);
        }
        assertThat(MemberFixture.await(30, () -> !first.writeOutstanding())).isTrue();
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
        MemberFixture.TestClock clockOne = new MemberFixture.TestClock();
        MemberFixture.TestClock clockTwo = new MemberFixture.TestClock();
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
        assertThat(MemberFixture.await(30, () -> !wrappers[0].memberCards().orElseThrow().writeOutstanding())).isTrue();
        wrappers[1].close();
        wrappers[0].close();
    }
}
