package io.github.aindriub.dataprism.orchestration.batch;

import io.github.aindriub.dataprism.core.metrics.Metric;
import io.github.aindriub.dataprism.core.refusal.PrivacyRefusedException;
import io.github.aindriub.dataprism.orchestration.ContextRequest;
import io.github.aindriub.dataprism.orchestration.SourceCircuitBreaker;
import io.github.aindriub.dataprism.orchestration.SourceOutcome;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import tools.jackson.databind.json.JsonMapper;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.OptionalInt;
import java.util.Random;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;
import java.util.stream.Stream;

import static io.github.aindriub.dataprism.orchestration.batch.BatchRig.context;
import static io.github.aindriub.dataprism.orchestration.batch.BatchRig.caller;
import static io.github.aindriub.dataprism.orchestration.batch.BatchRig.items;
import static io.github.aindriub.dataprism.orchestration.batch.BatchRig.outcomes;
import static io.github.aindriub.dataprism.orchestration.batch.BatchRig.rig;
import static io.github.aindriub.dataprism.orchestration.batch.BatchRig.statuses;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** {@code get_entity_contexts} in the orchestrator: sizes, order, per-item outcomes, budget, deadline and caps. */
@Timeout(60)
class EntityContextBatchTest {

    private static BatchSettings settings(int defaultSize, BatchSettings.ScopeSize... scopes) {
        return new BatchSettings(defaultSize, 64, List.of(scopes), OptionalInt.empty(), Duration.ofSeconds(30));
    }

    private static BatchSettings capped(int cap) {
        return new BatchSettings(16, 64, List.of(), OptionalInt.of(cap), Duration.ofSeconds(30));
    }

    private static int bytes(BatchResponse response) {
        return JsonMapper.builder().build().writeValueAsString(response).getBytes(StandardCharsets.UTF_8).length;
    }

    private static String code(Throwable thrown) {
        return ((PrivacyRefusedException) thrown).code();
    }

    private static void await(CountDownLatch latch) {
        try {
            assertThat(latch.await(20, TimeUnit.SECONDS)).isTrue();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    private static void join(Thread thread) {
        try {
            assertThat(thread.join(Duration.ofSeconds(20))).isTrue();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    // ---- AC1: size ----

    @Test
    @DisplayName("a batch of the scope's size runs")
    void batchOfTheScopesSizeRuns() {
        var rig = rig(r -> r.batch = settings(3));

        assertThat(outcomes(rig.run("1", "2", "3"))).containsExactly("DONE", "DONE", "DONE");
    }

    @Test
    @DisplayName("one item over the size refuses the call before anything is reserved, read or derived")
    void oneOverTheSizeIsRefusedBeforeAnything() {
        var rig = rig(r -> r.batch = settings(3));

        assertThatThrownBy(() -> rig.run("1", "2", "3", "4"))
                .satisfies(t -> assertThat(code(t)).isEqualTo("BATCH_TOO_LARGE"));

        assertThat(rig.journal).isEmpty();
        assertThat(rig.synthetics.get()).isZero();
        assertThat(rig.budget.delegate.scopeReads("S")).isZero();
    }

    @Test
    @DisplayName("the first matching scope pattern sets the size, and the response says it")
    void firstMatchingPatternSetsTheSize() {
        var rig = rig(r -> r.batch = settings(1, new BatchSettings.ScopeSize("other", 9),
                new BatchSettings.ScopeSize("S*", 2), new BatchSettings.ScopeSize("S", 5)));

        assertThat(rig.run("1", "2").limits().batchSize()).isEqualTo(2);
        assertThatThrownBy(() -> rig.run("1", "2", "3"))
                .satisfies(t -> assertThat(code(t)).isEqualTo("BATCH_TOO_LARGE"));
    }

    @Test
    @DisplayName("a scope no pattern names has the default size")
    void unnamedScopeHasTheDefaultSize() {
        assertThat(settings(2, new BatchSettings.ScopeSize("other", 9)).sizeFor("S")).isEqualTo(2);
        assertThat(BatchSettings.defaults().sizeFor("S")).isEqualTo(16);
    }

    static Stream<Arguments> badSettings() {
        Duration deadline = Duration.ofSeconds(30);
        return Stream.of(
                Arguments.of("zero size", (Runnable) () -> settings(0)),
                Arguments.of("default over ceiling", (Runnable) () -> settings(65)),
                Arguments.of("scope over ceiling",
                        (Runnable) () -> settings(16, new BatchSettings.ScopeSize("S", 65))),
                Arguments.of("zero scope size", (Runnable) () -> new BatchSettings.ScopeSize("S", 0)),
                Arguments.of("inner star", (Runnable) () -> new BatchSettings.ScopeSize("S*S", 2)),
                Arguments.of("zero cap", (Runnable) () -> capped(0)),
                Arguments.of("zero deadline", (Runnable) () -> new BatchSettings(16, 64, List.of(),
                        OptionalInt.empty(), Duration.ZERO)),
                Arguments.of("negative ceiling", (Runnable) () -> new BatchSettings(16, -1, List.of(),
                        OptionalInt.empty(), deadline)));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("badSettings")
    @DisplayName("a bad batch setting is a plain IllegalArgumentException")
    void badSettingIsRefused(String name, Runnable build) {
        assertThatThrownBy(build::run).isExactlyInstanceOf(IllegalArgumentException.class);
    }

    // ---- AC2: order and summary ----

    @Test
    @DisplayName("results are in input order although the items finish in another, and the summary counts them")
    void resultsAreInInputOrder() {
        var secondAnswered = new CountDownLatch(1);
        var rig = rig(r -> r.sourceNames = List.of("alpha"));
        rig.onFetch = (source, id) -> {
            if (id.equals("1")) {
                await(secondAnswered);
            } else if (id.equals("2")) {
                secondAnswered.countDown();
            }
        };

        BatchResponse response = rig.run("1", "2", "nodata-3");

        assertThat(response.results()).extracting(BatchResponse.ItemResult::index).containsExactly(0, 1, 2);
        assertThat(response.results()).extracting(BatchResponse.ItemResult::subject)
                .containsExactly("SUBJ-1", "SUBJ-2", null);
        assertThat(response.summary()).isEqualTo(new BatchResponse.Summary(2, 1, 0));
        assertThat(response.limits().batchSize()).isEqualTo(16);
    }

    @Test
    @DisplayName("the same entity twice is read and charged twice")
    void sameEntityTwiceIsChargedTwice() {
        var rig = rig();

        assertThat(outcomes(rig.run("1", "1"))).containsExactly("DONE", "DONE");

        assertThat(rig.fetches()).isEqualTo(4);
        assertThat(rig.reads("1")).isEqualTo(4);
    }

    // ---- AC3: one item's refusal ----

    record Cause(String name, String code, ContextRequest item, Consumer<BatchRig> setup) {
        @Override
        public String toString() {
            return name;
        }
    }

    static Stream<Cause> causes() {
        ContextRequest plain = ContextRequest.of("THING", "bad");
        return Stream.of(
                new Cause("selection", "SOURCE_SELECTION_TOO_LARGE",
                        plain.withTargetSources(List.of("x", "y", "z")), r -> r.maxSources = 2),
                new Cause("label", "SOURCE_NOT_AVAILABLE", plain.withTargetSources(List.of("no-such-label")),
                        r -> { }),
                new Cause("budget", "SCOPE_READ_BUDGET", plain, r -> {
                    r.subjectBudget = 2;
                    r.budget.delegate.reserve("S", "bad", 1, 2, 50_000);
                }),
                new Cause("no data", "NO_SOURCE_DATA", ContextRequest.of("THING", "nodata-bad"), r -> { }),
                new Cause("scrubbing", "UNCLASSIFIED_FIELD", ContextRequest.of("THING", "scrubrefused"), r -> { }),
                new Cause("validation", "VALIDATION_FAILED", ContextRequest.of("THING", "invalid"), r -> { }),
                new Cause("record limit", "TOO_MANY_RECORDS", ContextRequest.of("THING", "records"),
                        r -> r.maxRecords = 30),
                new Cause("size", "RESPONSE_TOO_LARGE", ContextRequest.of("THING", "big"),
                        r -> r.maxResponseBytes = 3000),
                new Cause("unexpected failure", "REQUEST_FAILED", ContextRequest.of("THING", "broken"),
                        r -> { }));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("causes")
    @DisplayName("a refused item has the single call's code and leaves the others DONE")
    void refusedItemLeavesTheOthersDone(Cause cause) {
        var rig = rig(cause.setup());
        var single = rig(cause.setup());

        BatchResponse response = rig.run(List.of(ContextRequest.of("THING", "1"), cause.item(),
                ContextRequest.of("THING", "2")));

        assertThatThrownBy(() -> single.orchestrator().buildContext(cause.item(), context("S"), caller()))
                .satisfies(t -> assertThat(code(t)).isEqualTo(cause.code()));
        assertThat(outcomes(response)).containsExactly("DONE", "REFUSED " + cause.code(), "DONE");
        assertThat(response.summary()).isEqualTo(new BatchResponse.Summary(2, 1, 0));
        assertThat(JsonMapper.builder().build().writeValueAsString(response)).doesNotContain("secret detail");
    }

    @Test
    @DisplayName("an item whose sources are all cut out by their breakers is refused as a single call is")
    void itemWithNothingToCallIsRefused() {
        var breaker = new SourceCircuitBreaker(1, Duration.ofMinutes(5), new BatchRig.SteppedClock());
        breaker.record(new SourceOutcome("alpha", SourceOutcome.Status.FAILED, Duration.ZERO, null));
        var rig = rig(r -> {
            r.sourceNames = List.of("alpha");
            r.breaker = breaker;
        });

        BatchResponse response = rig.run("1", "2");

        assertThat(outcomes(response)).containsExactly("REFUSED NO_SOURCE_DATA", "REFUSED NO_SOURCE_DATA");
        assertThat(rig.fetches()).isZero();
        assertThat(rig.budget.delegate.scopeReads("S")).isZero();
    }

    @Test
    @DisplayName("an item runs as get_entity_context does, whatever flavour its request has: no agreement findings")
    void itemIsNeverAComparison() {
        var rig = rig();
        var comparison = ContextRequest.comparison("THING", "1", java.util.Set.of(), "compare_entity_sources");

        BatchResponse response = rig.run(List.of(comparison));

        assertThat(response.results().get(0).findings()).isEmpty();
        assertThat(rig.events.get(0).tool()).isEqualTo("get_entity_contexts");
    }

    // ---- AC4: reservations ----

    @Test
    @DisplayName("every item's reads are reserved in input order, one step each, before any source is called")
    void reservationsComeFirstInInputOrder() {
        var rig = rig();

        rig.run("1", "2", "3");

        assertThat(rig.journal.subList(0, 3)).containsExactly("reserve 1 2", "reserve 2 2", "reserve 3 2");
        assertThat(rig.journal.subList(3, rig.journal.size())).hasSize(6).allMatch(line -> line.startsWith("fetch "));
    }

    @Test
    @DisplayName("an item that does not fit is refused, and a later item on another subject still runs")
    void unfittingItemDoesNotStopALaterSubject() {
        var rig = rig(r -> r.subjectBudget = 2);

        BatchResponse response = rig.run("1", "1", "2");

        assertThat(outcomes(response)).containsExactly("DONE", "REFUSED SCOPE_READ_BUDGET", "DONE");
        assertThat(rig.reads("1")).isEqualTo(2);
        assertThat(rig.reads("2")).isEqualTo(2);
        assertThat(rig.fetches()).isEqualTo(4);
    }

    // ---- AC5: deadline ----

    @Test
    @DisplayName("items not started at the deadline are deferred, their reads given back")
    void itemsAfterTheDeadlineAreDeferredAndReleased() {
        var rig = rig(r -> {
            r.maxConcurrency = 1;
            r.sourceNames = List.of("alpha");
        });
        rig.onFetch = (source, id) -> {
            if (id.equals("2")) {
                rig.clock.advance(Duration.ofSeconds(31));
            }
        };

        BatchResponse response = rig.run("1", "2", "3", "4");

        assertThat(outcomes(response)).containsExactly("DONE", "REFUSED NO_SOURCE_DATA", "DEFERRED DEADLINE",
                "DEFERRED DEADLINE");
        assertThat(response.summary()).isEqualTo(new BatchResponse.Summary(1, 1, 2));
        assertThat(rig.reads("1")).isEqualTo(1);
        assertThat(rig.reads("2")).isEqualTo(1);
        assertThat(rig.reads("3")).isZero();
        assertThat(rig.reads("4")).isZero();
        assertThat(rig.budget.delegate.scopeReads("S")).isEqualTo(2);
    }

    @Test
    @DisplayName("an item in flight at the deadline finishes with its open sources TIMED_OUT")
    void itemInFlightAtTheDeadlineHasItsOpenSourcesTimedOut() {
        var never = new CountDownLatch(1);
        var alphaCalling = new CountDownLatch(1);
        var alpha = new AtomicReference<Thread>();
        // Only the batch deadline can end the call that never answers.
        var rig = rig(r -> r.perSourceTimeout = Duration.ofHours(1));
        rig.onFetch = (source, id) -> {
            if (source.equals("alpha")) {
                alpha.set(Thread.currentThread());
                alphaCalling.countDown();
                return;
            }
            // The deadline passes only once alpha's call is over.
            await(alphaCalling);
            join(alpha.get());
            rig.clock.advance(Duration.ofSeconds(31));
            await(never);
        };

        BatchResponse response = rig.run("1");

        assertThat(outcomes(response)).containsExactly("DONE");
        assertThat(statuses(response.results().get(0))).containsExactly("ANSWERED", "TIMED_OUT");
    }

    @Test
    @DisplayName("an item that fails past the point of being refused gives back what it reserved")
    void errorBetweenStartAndFetchReleasesTheReads() {
        var rig = rig();
        rig.onPseudonym = id -> {
            if (id.equals("2")) {
                throw new AssertionError("broken");
            }
        };

        assertThatThrownBy(() -> rig.run("1", "2", "3")).isInstanceOf(AssertionError.class);

        assertThat(rig.reads("2")).isZero();
        assertThat(rig.reads("3")).isZero();
        assertThat(rig.reads("1")).isEqualTo(2);
    }

    @Test
    @DisplayName("DEFERRED items are always a suffix, whatever order the calls finish in")
    void deferredItemsAreAlwaysASuffix() {
        int cuts = 0;
        for (int seed = 0; seed < 60; seed++) {
            var random = new Random(seed);
            var rig = rig(r -> r.maxConcurrency = 1 + random.nextInt(4));
            rig.onFetch = (source, id) -> {
                int yields;
                Duration step;
                synchronized (random) {
                    yields = random.nextInt(20);
                    step = Duration.ofSeconds(random.nextInt(6));
                }
                for (int i = 0; i < yields; i++) {
                    Thread.yield();
                }
                rig.clock.advance(step);
            };

            BatchResponse response = rig.run("1", "2", "3", "4", "5", "6", "7", "8");

            var outcomes = outcomes(response);
            int first = outcomes.indexOf("DEFERRED DEADLINE");
            if (first >= 0) {
                cuts++;
                assertThat(first).as("seed %s: %s", seed, outcomes).isPositive();
                assertThat(outcomes.subList(first, 8)).as("seed %s", seed).containsOnly("DEFERRED DEADLINE");
                for (int i = first; i < 8; i++) {
                    assertThat(rig.reads(Integer.toString(i + 1))).as("seed %s item %s", seed, i).isZero();
                    assertThat(rig.journal).as("seed %s", seed)
                            .doesNotContain("fetch alpha " + (i + 1), "fetch beta " + (i + 1));
                }
            }
        }
        assertThat(cuts).as("the property was exercised").isGreaterThan(10);
    }

    @Test
    @DisplayName("a deferred item hands back the breaker trial its plan took")
    void deferredItemHandsBackItsTrial() {
        var breakerClock = new BatchRig.SteppedClock();
        var breaker = new SourceCircuitBreaker(1, Duration.ofSeconds(5), breakerClock);
        var rig = rig(r -> {
            r.maxConcurrency = 1;
            r.breaker = breaker;
        });
        rig.onFetch = (source, id) -> {
            if (id.equals("1")) {
                rig.clock.advance(Duration.ofSeconds(31));
            }
        };
        // Only the second item asks beta, so only its plan holds the trial.
        List<String> labels = new ArrayList<>(rig.orchestrator()
                .buildContext(ContextRequest.of("THING", "0"), context("S"), caller()).sources().keySet());
        String alpha = labelOf(rig, labels, "alpha");
        String beta = labels.stream().filter(label -> !label.equals(alpha)).findFirst().orElseThrow();
        breaker.record(new SourceOutcome("beta", SourceOutcome.Status.FAILED, Duration.ZERO, null));
        breakerClock.advance(Duration.ofSeconds(6));

        BatchResponse response = rig.run(List.of(ContextRequest.of("THING", "1").withTargetSources(List.of(alpha)),
                ContextRequest.of("THING", "2").withTargetSources(List.of(beta))));

        assertThat(outcomes(response).get(1)).isEqualTo("DEFERRED DEADLINE");
        assertThat(breaker.admit("beta").allowed()).isTrue();
    }

    /** The label under which the caller sees a source, found by asking for one label and seeing who is read. */
    private static String labelOf(BatchRig rig, List<String> labels, String source) {
        for (String label : labels) {
            rig.journal.clear();
            try {
                rig.orchestrator().buildContext(
                        ContextRequest.of("THING", "nodata-probe").withTargetSources(List.of(label)), context("S"),
                        caller());
            } catch (PrivacyRefusedException expected) {
                // No data: only which source was asked matters.
            }
            if (rig.journal.contains("fetch " + source + " nodata-probe")) {
                rig.journal.clear();
                return label;
            }
        }
        throw new AssertionError("no label for " + source);
    }

    // ---- AC6: the batch cap ----

    @Test
    @DisplayName("a body exactly at the batch cap leaves whole")
    void bodyAtTheCapLeavesWhole() {
        int whole = bytes(rig().run("1", "2", "3"));
        var rig = rig(r -> r.batch = capped(whole));

        BatchResponse response = rig.run("1", "2", "3");

        assertThat(outcomes(response)).containsExactly("DONE", "DONE", "DONE");
        assertThat(bytes(response)).isEqualTo(whole);
    }

    @Test
    @DisplayName("one byte over the cap defers the last item, whose reads stay charged")
    void oneByteOverDefersTheLastItem() {
        int whole = bytes(rig().run("1", "2", "3"));
        var rig = rig(r -> r.batch = capped(whole - 1));

        BatchResponse response = rig.run("1", "2", "3");

        assertThat(outcomes(response)).containsExactly("DONE", "DONE", "DEFERRED RESPONSE_CAP");
        assertThat(response.summary()).isEqualTo(new BatchResponse.Summary(2, 0, 1));
        assertThat(bytes(response)).isLessThan(whole);
        assertThat(rig.reads("3")).isEqualTo(2);
    }

    @Test
    @DisplayName("the body that leaves is within the cap at every cap, and everything from the first cut is deferred")
    void theBodyIsAlwaysWithinTheCap() {
        int whole = bytes(rig().run("1", "big", "invalid", "4"));
        for (int cap = 2500; cap <= whole; cap += 7) {
            int limit = cap;
            BatchResponse response = rig(r -> r.batch = capped(limit)).run("1", "big", "invalid", "4");

            assertThat(bytes(response)).as("cap %s", cap).isLessThanOrEqualTo(cap);
            var outcomes = outcomes(response);
            int first = outcomes.indexOf("DEFERRED RESPONSE_CAP");
            if (first >= 0) {
                assertThat(first).isPositive();
                assertThat(outcomes.subList(first, 4)).containsOnly("DEFERRED RESPONSE_CAP");
            }
        }
    }

    @Test
    @DisplayName("a first item that does not fit an empty response is refused, never deferred, and the next runs")
    void firstItemThatDoesNotFitIsRefused() {
        var rig = rig(r -> r.batch = capped(1500));

        BatchResponse response = rig.run("big", "2");

        assertThat(outcomes(response)).containsExactly("REFUSED RESPONSE_TOO_LARGE", "DONE");
        assertThat(rig.reads("big")).isEqualTo(2);
        assertThat(rig.count(Metric.BATCH_ITEMS_REFUSED)).isEqualTo(1);
    }

    @Test
    @DisplayName("a later item over the cap is deferred with everything after it")
    void laterItemOverTheCapDefersTheRest() {
        var rig = rig(r -> r.batch = capped(1500));

        assertThat(outcomes(rig.run("1", "big", "3")))
                .containsExactly("DONE", "DEFERRED RESPONSE_CAP", "DEFERRED RESPONSE_CAP");
    }

    @Test
    @DisplayName("a cap too small even for a refusal refuses the call")
    void capTooSmallForARefusalRefusesTheCall() {
        var rig = rig(r -> r.batch = capped(50));

        assertThatThrownBy(() -> rig.run("1"))
                .satisfies(t -> assertThat(code(t)).isEqualTo("RESPONSE_TOO_LARGE"));
    }

    @Test
    @DisplayName("without a batch cap of its own the single call's response cap applies to the whole body")
    void theSingleCallCapIsTheDefaultBatchCap() {
        // Each item fits the cap on its own; the two large ones do not fit it together.
        var rig = rig(r -> r.maxResponseBytes = 6000);

        assertThat(outcomes(rig.run("big", "bigger", "3")))
                .containsExactly("DONE", "DEFERRED RESPONSE_CAP", "DEFERRED RESPONSE_CAP");
    }

    // ---- AC7: concurrency ----

    @Test
    @DisplayName("never more than max-concurrency source calls of one batch are in flight, over all its items")
    void concurrencyIsSharedByTheItems() {
        var inFlight = new AtomicInteger();
        var peak = new AtomicInteger();
        var three = new CountDownLatch(3);
        var fourth = new CountDownLatch(4);
        var rig = rig(r -> r.maxConcurrency = 3);
        rig.onFetch = (source, id) -> {
            peak.accumulateAndGet(inFlight.incrementAndGet(), Math::max);
            three.countDown();
            fourth.countDown();
            // Three are in flight together, however slow the host.
            await(three);
            try {
                // A grace for a fourth call that must not come: a slow host cannot fail the test by it.
                fourth.await(200, TimeUnit.MILLISECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            inFlight.decrementAndGet();
        };

        BatchResponse response = rig.run("1", "2", "3", "4", "5", "6");

        assertThat(response.summary().done()).isEqualTo(6);
        assertThat(peak.get()).isEqualTo(3);
    }
}
