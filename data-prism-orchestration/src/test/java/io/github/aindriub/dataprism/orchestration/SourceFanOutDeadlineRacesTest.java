package io.github.aindriub.dataprism.orchestration;

import io.github.aindriub.dataprism.core.limits.RequestLimits;
import io.github.aindriub.dataprism.core.metrics.Metric;
import io.github.aindriub.dataprism.core.metrics.PrivacyMetrics;
import io.github.aindriub.dataprism.core.spi.DataRequest;
import io.github.aindriub.dataprism.core.spi.DataSourceAdapter;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;

/**
 * The two places the clock can move between a thread's check and its act: the waiter pausing across the deadline
 * while a call finishes, and a call's thread pausing between getting its permit and starting. Both are driven with
 * latches and a clock the test moves; nothing sleeps.
 */
class SourceFanOutDeadlineRacesTest {

    private static final long WAIT_SECONDS = 10;

    private static SourceOutcome failed(String name) {
        return new SourceOutcome(name, SourceOutcome.Status.FAILED, Duration.ZERO, "x");
    }

    private static Map<String, DataRequest> ask(List<DataSourceAdapter<?>> adapters) {
        Map<String, DataRequest> requests = new LinkedHashMap<>();
        adapters.forEach(a -> requests.put(a.sourceName(), DataRequest.of("THING", "1")));
        return requests;
    }

    /** Holds the waiting thread at its next pass until the test lets it go. */
    private static final class WaiterPause {
        final AtomicBoolean armed = new AtomicBoolean();
        final CountDownLatch reached = new CountDownLatch(1);
        final CountDownLatch resume = new CountDownLatch(1);

        void install(SourceFanOut fanOut) {
            fanOut.tickObserver(now -> {
                if (armed.compareAndSet(true, false)) {
                    reached.countDown();
                    await(resume);
                }
            });
        }

        void pauseNextPass() throws InterruptedException {
            armed.set(true);
            assertThat(reached.await(WAIT_SECONDS, TimeUnit.SECONDS)).as("the waiter is paused").isTrue();
        }
    }

    private static void await(CountDownLatch latch) {
        boolean interrupted = false;
        try {
            while (true) {
                try {
                    if (!latch.await(WAIT_SECONDS, TimeUnit.SECONDS)) {
                        throw new AssertionError("latch not released");
                    }
                    return;
                } catch (InterruptedException e) {
                    // A thread that is being cancelled keeps waiting: the test, not the interrupt, decides when it goes on.
                    interrupted = true;
                }
            }
        } finally {
            if (interrupted) {
                Thread.currentThread().interrupt();
            }
        }
    }

    /** No cancel grace: a call the test holds cannot unwind, so waiting for it only costs real time. */
    private static SourceFanOut noGrace(SourceCircuitBreaker breaker, SourceFanOutDeadlineTest.MutableClock clock,
                                        SourceFanOutOptions options) {
        return new SourceFanOut(breaker, clock, options, new SourceCallSlots(), Duration.ZERO);
    }

    private static CountDownLatch endOf(SourceFanOut fanOut, String source) {
        CountDownLatch ended = new CountDownLatch(1);
        fanOut.callEndObserver(name -> {
            if (name.equals(source)) {
                ended.countDown();
            }
        });
        return ended;
    }

    @Test
    @DisplayName("a result that arrives after the call's own timeout is a timeout of the source, however late the waiter looks")
    void aLateResultPastTheOwnTimeoutIsAFailure() throws Exception {
        var clock = new SourceFanOutDeadlineTest.MutableClock();
        var breaker = new SourceCircuitBreaker(1, Duration.ofSeconds(5), clock);
        var fanOut = new SourceFanOut(breaker, clock, SourceFanOutOptions.defaults());
        breaker.record(failed("s"));
        clock.advance(Duration.ofSeconds(6));
        var source = new SourceFanOutDeadlineTest.Blocking("s");
        List<DataSourceAdapter<?>> adapters = List.of(source);
        var limits = TestLimits.defaults().perSourceTimeout(Duration.ofSeconds(3)).maxConcurrency(1).build();
        var pause = new WaiterPause();
        pause.install(fanOut);
        var ended = endOf(fanOut, "s");
        var running = TestAsync.supply(() -> fanOut.execute(fanOut.plan(adapters, ask(adapters), limits), limits));
        assertThat(source.entered.await(WAIT_SECONDS, TimeUnit.SECONDS)).isTrue();

        pause.pauseNextPass();
        clock.advance(Duration.ofSeconds(10));
        source.release.countDown();
        await(ended);
        pause.resume.countDown();
        var execution = running.get(WAIT_SECONDS, TimeUnit.SECONDS);

        assertThat(execution.results()).singleElement().satisfies(f -> {
            assertThat(f.outcome().status()).isEqualTo(SourceOutcome.Status.TIMED_OUT);
            assertThat(f.record()).as("the late answer is not used").isNull();
        });
        assertThat(breaker.admit("s").allowed())
                .as("no success was recorded: the trial failed and the breaker is open again").isFalse();
    }

    @Test
    @DisplayName("a result that arrives after the overall deadline only is a cut call: not a success, not a failure")
    void aLateResultPastTheDeadlineOnlyIsACutCall() throws Exception {
        var clock = new SourceFanOutDeadlineTest.MutableClock();
        var breaker = new SourceCircuitBreaker(1, Duration.ofSeconds(5), clock);
        var fanOut = new SourceFanOut(breaker, clock, SourceFanOutOptions.defaults());
        breaker.record(failed("one"));
        breaker.record(failed("two"));
        clock.advance(Duration.ofSeconds(6));
        var order = new LinkedBlockingQueue<SourceFanOutDeadlineTest.Blocking>();
        var one = new SourceFanOutDeadlineTest.Blocking("one");
        var two = new SourceFanOutDeadlineTest.Blocking("two");
        one.order = order;
        two.order = order;
        List<DataSourceAdapter<?>> adapters = List.of(one, two);
        var limits = TestLimits.defaults().perSourceTimeout(Duration.ofSeconds(10)).maxConcurrency(1).build();
        var pause = new WaiterPause();
        pause.install(fanOut);
        var running = TestAsync.supply(() -> fanOut.execute(fanOut.plan(adapters, ask(adapters), limits), limits));

        var first = order.poll(WAIT_SECONDS, TimeUnit.SECONDS);
        assertThat(first).isNotNull();
        clock.advance(Duration.ofSeconds(8));
        first.release.countDown();
        var second = order.poll(WAIT_SECONDS, TimeUnit.SECONDS);
        assertThat(second).isNotNull();
        var ended = endOf(fanOut, second.sourceName());
        // The second call began 8 s into a 10 s deadline, so its own 10 s timeout outlasts the deadline.
        pause.pauseNextPass();
        clock.advance(Duration.ofSeconds(3));
        second.release.countDown();
        await(ended);
        pause.resume.countDown();
        var execution = running.get(WAIT_SECONDS, TimeUnit.SECONDS);

        assertThat(execution.results()).filteredOn(f -> f.outcome().sourceName().equals(first.sourceName()))
                .singleElement().satisfies(f -> assertThat(f.outcome().status()).isEqualTo(SourceOutcome.Status.ANSWERED));
        assertThat(execution.results()).filteredOn(f -> f.outcome().sourceName().equals(second.sourceName()))
                .singleElement().satisfies(f -> {
                    assertThat(f.outcome().status()).isEqualTo(SourceOutcome.Status.TIMED_OUT);
                    assertThat(f.record()).isNull();
                });
        assertThat(breaker.admit(second.sourceName()).holdsTrial())
                .as("neither a success nor a failure was recorded: the trial was handed back").isTrue();
    }

    @Test
    @DisplayName("a result that finished on time is still ANSWERED when the waiter only sees it after the deadline (it was in the queue)")
    void anOnTimeResultSeenLateIsStillAccepted() throws Exception {
        var clock = new SourceFanOutDeadlineTest.MutableClock();
        var breaker = new SourceCircuitBreaker(1, Duration.ofSeconds(5), clock);
        var fanOut = new SourceFanOut(breaker, clock, SourceFanOutOptions.defaults());
        breaker.record(failed("s"));
        clock.advance(Duration.ofSeconds(6));
        var source = new SourceFanOutDeadlineTest.Blocking("s");
        List<DataSourceAdapter<?>> adapters = List.of(source);
        var limits = TestLimits.defaults().perSourceTimeout(Duration.ofSeconds(3)).maxConcurrency(1).build();
        var pause = new WaiterPause();
        pause.install(fanOut);
        var ended = endOf(fanOut, "s");
        var running = TestAsync.supply(() -> fanOut.execute(fanOut.plan(adapters, ask(adapters), limits), limits));
        assertThat(source.entered.await(WAIT_SECONDS, TimeUnit.SECONDS)).isTrue();

        pause.pauseNextPass();
        source.release.countDown();
        await(ended);
        // It finished at 6 s; the waiter looks at 16 s, past the 10 s deadline and the 3 s timeout.
        clock.advance(Duration.ofSeconds(10));
        pause.resume.countDown();
        var execution = running.get(WAIT_SECONDS, TimeUnit.SECONDS);

        assertThat(execution.results()).singleElement().satisfies(f -> {
            assertThat(f.outcome().status()).isEqualTo(SourceOutcome.Status.ANSWERED);
            assertThat(f.record()).isEqualTo("answer-s");
        });
        assertThat(breaker.admit("s").holdsTrial()).as("a success closed the breaker").isFalse();
        assertThat(breaker.admit("s").allowed()).isTrue();
    }

    @Test
    @DisplayName("a result that finished on time is still ANSWERED when the deadline is found before the waiter hears of it")
    void anOnTimeResultFoundAtExpiryIsStillAccepted() throws Exception {
        var clock = new SourceFanOutDeadlineTest.MutableClock();
        var breaker = new SourceCircuitBreaker(1, Duration.ofSeconds(5), clock);
        var fanOut = noGrace(breaker, clock, SourceFanOutOptions.defaults());
        breaker.record(failed("s"));
        clock.advance(Duration.ofSeconds(6));
        var source = new SourceFanOutDeadlineTest.Blocking("s");
        List<DataSourceAdapter<?>> adapters = List.of(source);
        var limits = TestLimits.defaults().perSourceTimeout(Duration.ofSeconds(10)).maxConcurrency(1).build();
        var finishedAndHeld = new CountDownLatch(1);
        var letGo = new CountDownLatch(1);
        // The call has recorded its result and is held before it tells the waiter.
        fanOut.callFinishedObserver(name -> {
            finishedAndHeld.countDown();
            await(letGo);
        });
        var running = TestAsync.supply(() -> fanOut.execute(fanOut.plan(adapters, ask(adapters), limits), limits));
        assertThat(source.entered.await(WAIT_SECONDS, TimeUnit.SECONDS)).isTrue();

        source.release.countDown();
        await(finishedAndHeld);
        // Finished at 6 s; looked at 17 s: past the 16 s deadline, and past its own 16 s limit too.
        clock.advance(Duration.ofSeconds(11));
        var execution = running.get(WAIT_SECONDS, TimeUnit.SECONDS);
        letGo.countDown();

        assertThat(execution.results()).singleElement().satisfies(f -> {
            assertThat(f.outcome().status()).isEqualTo(SourceOutcome.Status.ANSWERED);
            assertThat(f.record()).isEqualTo("answer-s");
        });
        assertThat(breaker.admit("s").holdsTrial()).as("a success closed the breaker").isFalse();
    }

    /** Counts what the fan-out reports to the metrics. */
    private static final class Reported implements PrivacyMetrics {
        final List<String> errors = Collections.synchronizedList(new ArrayList<>());
        final List<String> latencies = Collections.synchronizedList(new ArrayList<>());

        @Override
        public void increment(Metric metric) {
        }

        @Override
        public void increment(Metric metric, String sourceName) {
            if (metric == Metric.SOURCE_ERRORS) {
                errors.add(sourceName);
            }
        }

        @Override
        public void record(Metric metric, String sourceName, Duration duration) {
            if (metric == Metric.SOURCE_LATENCY) {
                latencies.add(sourceName);
            }
        }
    }

    /** One source, a 3 s call timeout and a 10 s deadline, a breaker trial, the waiter held after the call starts. */
    private record Fixture(SourceFanOutDeadlineTest.MutableClock clock, SourceCircuitBreaker breaker,
                           SourceFanOut fanOut, SourceFanOutDeadlineTest.Blocking source, RequestLimits limits,
                           Reported reported) {
        static Fixture create() {
            var clock = new SourceFanOutDeadlineTest.MutableClock();
            var breaker = new SourceCircuitBreaker(1, Duration.ofSeconds(5), clock);
            breaker.record(failed("s"));
            clock.advance(Duration.ofSeconds(6));
            var limits = TestLimits.defaults().perSourceTimeout(Duration.ofSeconds(3)).maxConcurrency(1).build();
            var reported = new Reported();
            return new Fixture(clock, breaker,
                    noGrace(breaker, clock, SourceFanOutOptions.defaults().withMetrics(reported)),
                    new SourceFanOutDeadlineTest.Blocking("s"), limits, reported);
        }

        CompletableFuture<SourceFanOut.Execution> start() {
            List<DataSourceAdapter<?>> adapters = List.of(source);
            return TestAsync.supply(() -> fanOut.execute(fanOut.plan(adapters, ask(adapters), limits), limits));
        }
    }

    @Test
    @DisplayName("a result that finishes after the call's own timeout, seen by the waiter's per-source check, is a timeout of the source")
    void aLateResultFoundByThePerSourceCheckIsAFailure() throws Exception {
        var f = Fixture.create();
        var pause = new WaiterPause();
        pause.install(f.fanOut());
        var finishedAndHeld = new CountDownLatch(1);
        var letGo = new CountDownLatch(1);
        // The call records its result and is held before it tells the waiter, so the waiter finds it by looking.
        f.fanOut().callFinishedObserver(name -> {
            finishedAndHeld.countDown();
            await(letGo);
        });
        var running = f.start();
        assertThat(f.source().entered.await(WAIT_SECONDS, TimeUnit.SECONDS)).isTrue();

        pause.pauseNextPass();
        f.clock().advance(Duration.ofSeconds(4));
        f.source().release.countDown();
        await(finishedAndHeld);
        pause.resume.countDown();
        var execution = running.get(WAIT_SECONDS, TimeUnit.SECONDS);
        letGo.countDown();

        assertThat(execution.results()).singleElement().satisfies(r -> {
            assertThat(r.outcome().status()).isEqualTo(SourceOutcome.Status.TIMED_OUT);
            assertThat(r.record()).isNull();
        });
        assertThat(f.breaker().admit("s").allowed()).as("a failure, not a success, was recorded").isFalse();
    }

    @Test
    @DisplayName("a result that finishes exactly at the call's own timeout counts as expired, as it does everywhere else")
    void aResultExactlyAtTheOwnTimeoutIsExpired() throws Exception {
        var f = Fixture.create();
        var pause = new WaiterPause();
        pause.install(f.fanOut());
        var ended = endOf(f.fanOut(), "s");
        var running = f.start();
        assertThat(f.source().entered.await(WAIT_SECONDS, TimeUnit.SECONDS)).isTrue();

        pause.pauseNextPass();
        f.clock().advance(Duration.ofSeconds(3));
        f.source().release.countDown();
        await(ended);
        pause.resume.countDown();
        var execution = running.get(WAIT_SECONDS, TimeUnit.SECONDS);

        assertThat(execution.results()).singleElement()
                .satisfies(r -> assertThat(r.outcome().status()).isEqualTo(SourceOutcome.Status.TIMED_OUT));
        assertThat(f.breaker().admit("s").allowed()).as("a failure was recorded").isFalse();
    }

    @Test
    @DisplayName("a result that finishes just inside the call's own timeout is accepted")
    void aResultJustInsideTheOwnTimeoutIsAccepted() throws Exception {
        var f = Fixture.create();
        var pause = new WaiterPause();
        pause.install(f.fanOut());
        var ended = endOf(f.fanOut(), "s");
        var running = f.start();
        assertThat(f.source().entered.await(WAIT_SECONDS, TimeUnit.SECONDS)).isTrue();

        pause.pauseNextPass();
        f.clock().advance(Duration.ofSeconds(3).minusNanos(1));
        f.source().release.countDown();
        await(ended);
        pause.resume.countDown();
        var execution = running.get(WAIT_SECONDS, TimeUnit.SECONDS);

        assertThat(execution.results()).singleElement()
                .satisfies(r -> assertThat(r.outcome().status()).isEqualTo(SourceOutcome.Status.ANSWERED));
    }

    @Test
    @DisplayName("a result that finishes exactly at the overall deadline counts as expired: a cut call")
    void aResultExactlyAtTheDeadlineIsExpired() throws Exception {
        var clock = new SourceFanOutDeadlineTest.MutableClock();
        var breaker = new SourceCircuitBreaker(1, Duration.ofSeconds(5), clock);
        var fanOut = new SourceFanOut(breaker, clock, SourceFanOutOptions.defaults());
        breaker.record(failed("one"));
        breaker.record(failed("two"));
        clock.advance(Duration.ofSeconds(6));
        var order = new LinkedBlockingQueue<SourceFanOutDeadlineTest.Blocking>();
        var one = new SourceFanOutDeadlineTest.Blocking("one");
        var two = new SourceFanOutDeadlineTest.Blocking("two");
        one.order = order;
        two.order = order;
        List<DataSourceAdapter<?>> adapters = List.of(one, two);
        var limits = TestLimits.defaults().perSourceTimeout(Duration.ofSeconds(10)).maxConcurrency(1).build();
        var pause = new WaiterPause();
        pause.install(fanOut);
        var running = TestAsync.supply(() -> fanOut.execute(fanOut.plan(adapters, ask(adapters), limits), limits));
        var first = order.poll(WAIT_SECONDS, TimeUnit.SECONDS);
        assertThat(first).isNotNull();
        clock.advance(Duration.ofSeconds(8));
        first.release.countDown();
        var second = order.poll(WAIT_SECONDS, TimeUnit.SECONDS);
        assertThat(second).isNotNull();
        var ended = endOf(fanOut, second.sourceName());

        pause.pauseNextPass();
        clock.advance(Duration.ofSeconds(2));
        second.release.countDown();
        await(ended);
        pause.resume.countDown();
        var execution = running.get(WAIT_SECONDS, TimeUnit.SECONDS);

        assertThat(execution.results()).filteredOn(r -> r.outcome().sourceName().equals(second.sourceName()))
                .singleElement().satisfies(r -> assertThat(r.outcome().status()).isEqualTo(SourceOutcome.Status.TIMED_OUT));
        assertThat(breaker.admit(second.sourceName()).holdsTrial()).as("a cut call: the trial was handed back").isTrue();
    }

    /**
     * The call is STARTED and held before it reaches the adapter; the clock moves; the waiter cancels it. It must be
     * settled exactly like a call that never started.
     */
    private void interruptedBeforeTheCall(Duration clockMove) throws Exception {
        var f = Fixture.create();
        var reached = new CountDownLatch(1);
        var go = new CountDownLatch(1);
        f.fanOut().callAfterStartObserver(name -> {
            reached.countDown();
            await(go);
        });
        var ended = endOf(f.fanOut(), "s");
        var running = f.start();
        assertThat(reached.await(WAIT_SECONDS, TimeUnit.SECONDS)).as("the call is started, not yet calling").isTrue();

        f.clock().advance(clockMove);
        var execution = running.get(WAIT_SECONDS, TimeUnit.SECONDS);
        go.countDown();
        await(ended);

        assertThat(f.source().calls.get()).as("the adapter was never called").isZero();
        assertThat(execution.notStarted()).as("its read goes back, once").isEqualTo(1);
        assertThat(execution.results()).singleElement().satisfies(r -> {
            assertThat(r.outcome().status()).isEqualTo(SourceOutcome.Status.TIMED_OUT);
            assertThat(r.record()).isNull();
        });
        assertThat(f.breaker().admit("s").holdsTrial())
                .as("no breaker outcome was recorded and the trial is available again").isTrue();
        assertThat(f.reported().errors).as("no source error").isEmpty();
        assertThat(f.reported().latencies).as("no latency: the source was not called").isEmpty();
    }

    @Test
    @DisplayName("an expiry interrupt that lands between starting and calling means the source is never called, and it counts as never started")
    void anInterruptBetweenStartAndCallStopsTheCall() throws Exception {
        interruptedBeforeTheCall(Duration.ofSeconds(10));
    }

    @Test
    @DisplayName("the same when the call's own timeout has also passed: still no breaker failure and no read kept")
    void anInterruptBetweenStartAndCallPastTheOwnTimeoutIsNotAFailure() throws Exception {
        // 4 s after it began, past its own 3 s limit but short of the 10 s deadline: the per-source cut.
        interruptedBeforeTheCall(Duration.ofSeconds(4));
    }

    @Test
    @DisplayName("a call interrupted before it reaches the adapter, and found by the waiter already finished, is still never called")
    void aCallThatSkipsItselfIsSettledAsNeverCalled() throws Exception {
        var f = Fixture.create();
        // The call is interrupted on its own thread, as a cancellation landing in the gap would.
        f.fanOut().callAfterStartObserver(name -> Thread.currentThread().interrupt());

        var execution = f.start().get(WAIT_SECONDS, TimeUnit.SECONDS);

        assertThat(f.source().calls.get()).as("the adapter was never called").isZero();
        assertThat(execution.notStarted()).isEqualTo(1);
        assertThat(execution.results()).singleElement()
                .satisfies(r -> assertThat(r.outcome().status()).isEqualTo(SourceOutcome.Status.TIMED_OUT));
        assertThat(f.breaker().admit("s").holdsTrial()).as("no breaker outcome, trial free").isTrue();
        assertThat(f.reported().errors).isEmpty();
    }

    @Test
    @DisplayName("a caller that is interrupted before its call gets a worker starts none: nothing is called and every permit and the trial go back")
    void anInterruptedCallerStartsNoWorker() throws Exception {
        var created = new java.util.concurrent.atomic.AtomicInteger();
        var slots = new SourceCallSlots(2, 2, r -> {
            created.incrementAndGet();
            return new Thread(r);
        });
        var clock = new SourceFanOutDeadlineTest.MutableClock();
        var breaker = new SourceCircuitBreaker(1, Duration.ofSeconds(5), clock);
        breaker.record(failed("s"));
        clock.advance(Duration.ofSeconds(6));
        var limits = TestLimits.defaults().perSourceTimeout(Duration.ofSeconds(3)).maxConcurrency(1).build();
        var reported = new Reported();
        var fanOut = new SourceFanOut(breaker, clock, SourceFanOutOptions.defaults().withMetrics(reported), slots);
        var f = new Fixture(clock, breaker, fanOut, new SourceFanOutDeadlineTest.Blocking("s"), limits, reported);
        fanOut.callAfterStartObserver(name -> Thread.currentThread().interrupt());

        var execution = f.start().get(WAIT_SECONDS, TimeUnit.SECONDS);

        assertThat(created.get()).as("no worker thread was created").isZero();
        assertThat(f.source().calls.get()).as("the adapter was never called").isZero();
        assertThat(slots.poolPermits()).isEqualTo(2);
        assertThat(slots.sourcePermits("s")).isEqualTo(2);
        assertThat(execution.notStarted()).isEqualTo(1);
        assertThat(f.breaker().admit("s").holdsTrial()).as("trial free").isTrue();
    }

    @Test
    @DisplayName("an execution that fails while a call is started but not yet calling counts that call as never called")
    void anAbortCountsAStartedButUncalledSourceAsNotStarted() throws Exception {
        var f = Fixture.create();
        var reached = new CountDownLatch(1);
        var go = new CountDownLatch(1);
        f.fanOut().callAfterStartObserver(name -> {
            reached.countDown();
            await(go);
        });
        f.fanOut().tickObserver(now -> {
            if (reached.getCount() == 0) {
                throw new IllegalStateException("tick failed");
            }
        });

        var running = f.start();
        assertThat(reached.await(WAIT_SECONDS, TimeUnit.SECONDS)).isTrue();
        var failure = catchThrowable(() -> running.get(WAIT_SECONDS, TimeUnit.SECONDS));
        go.countDown();

        assertThat(failure).hasRootCauseInstanceOf(IllegalStateException.class);
        assertThat(failure.getCause()).isInstanceOfSatisfying(SourceFanOut.ExecutionFailure.class,
                e -> assertThat(e.notStarted()).as("its read goes back").isEqualTo(1));
        assertThat(f.source().calls.get()).isZero();
        assertThat(f.breaker().admit("s").holdsTrial()).as("the trial is free again").isTrue();
    }

    /** Holds a call's thread between getting its permit and starting, until the test lets it go. */
    private static final class WorkerPause {
        final CountDownLatch reached = new CountDownLatch(1);
        final CountDownLatch resume = new CountDownLatch(1);

        void install(SourceFanOut fanOut) {
            fanOut.callStartObserver(source -> {
                reached.countDown();
                await(resume);
            });
        }
    }

    @Test
    @DisplayName("a call that gets its permit and is held until after the deadline is never started: its read and trial go back once")
    void aCallThatStartsAfterTheDeadlineIsCancelledByItself() throws Exception {
        var clock = new SourceFanOutDeadlineTest.MutableClock();
        var breaker = new SourceCircuitBreaker(1, Duration.ofSeconds(5), clock);
        var fanOut = new SourceFanOut(breaker, clock, SourceFanOutOptions.defaults());
        breaker.record(failed("s"));
        clock.advance(Duration.ofSeconds(6));
        var source = new SourceFanOutDeadlineTest.Blocking("s");
        List<DataSourceAdapter<?>> adapters = List.of(source);
        var limits = TestLimits.defaults().maxConcurrency(1).build();
        var worker = new WorkerPause();
        worker.install(fanOut);
        var waiter = new WaiterPause();
        waiter.install(fanOut);
        var ended = endOf(fanOut, "s");
        var running = TestAsync.supply(() -> fanOut.execute(fanOut.plan(adapters, ask(adapters), limits), limits));
        assertThat(worker.reached.await(WAIT_SECONDS, TimeUnit.SECONDS)).as("the call holds a permit").isTrue();

        // The waiter is held before it can see the deadline, so the call's own check is what decides.
        waiter.pauseNextPass();
        clock.advance(Duration.ofSeconds(10));
        worker.resume.countDown();
        await(ended);
        waiter.resume.countDown();
        var execution = running.get(WAIT_SECONDS, TimeUnit.SECONDS);

        assertThat(source.calls.get()).as("the adapter was never called").isZero();
        assertThat(execution.notStarted()).as("the read goes back, once").isEqualTo(1);
        assertThat(execution.results()).singleElement().satisfies(f -> {
            assertThat(f.outcome().status()).isEqualTo(SourceOutcome.Status.TIMED_OUT);
            assertThat(f.outcome().detail()).isEqualTo("not started before the request deadline");
        });
        assertThat(breaker.admit("s").holdsTrial()).as("the trial was handed back").isTrue();
    }

    @Test
    @DisplayName("when the waiter's expiry gets there first, the held call is cancelled once and still never calls the source")
    void theWaitersExpiryAndTheCallsOwnCheckAgreeOnOneCancellation() throws Exception {
        var clock = new SourceFanOutDeadlineTest.MutableClock();
        var breaker = new SourceCircuitBreaker(1, Duration.ofSeconds(5), clock);
        var fanOut = noGrace(breaker, clock, SourceFanOutOptions.defaults());
        breaker.record(failed("s"));
        clock.advance(Duration.ofSeconds(6));
        var source = new SourceFanOutDeadlineTest.Blocking("s");
        List<DataSourceAdapter<?>> adapters = List.of(source);
        var limits = TestLimits.defaults().maxConcurrency(1).build();
        var worker = new WorkerPause();
        worker.install(fanOut);
        var ended = endOf(fanOut, "s");
        var running = TestAsync.supply(() -> fanOut.execute(fanOut.plan(adapters, ask(adapters), limits), limits));
        assertThat(worker.reached.await(WAIT_SECONDS, TimeUnit.SECONDS)).as("the call holds a permit").isTrue();

        clock.advance(Duration.ofSeconds(10));
        var execution = running.get(WAIT_SECONDS, TimeUnit.SECONDS);
        worker.resume.countDown();
        await(ended);

        assertThat(source.calls.get()).as("the adapter was never called").isZero();
        assertThat(execution.notStarted()).isEqualTo(1);
        assertThat(execution.results()).singleElement()
                .satisfies(f -> assertThat(f.outcome().status()).isEqualTo(SourceOutcome.Status.TIMED_OUT));
        assertThat(breaker.admit("s").holdsTrial()).as("the trial was handed back").isTrue();
        assertThat(fanOut.leftovers("s")).isZero();
    }
}
