package io.github.aindriub.dataprism.orchestration;

import io.github.aindriub.dataprism.core.correlation.CorrelationIdPolicy;
import io.github.aindriub.dataprism.core.correlation.CorrelationMdc;
import io.github.aindriub.dataprism.core.limits.RequestLimits;
import io.github.aindriub.dataprism.core.metrics.Metric;
import io.github.aindriub.dataprism.core.metrics.PrivacyMetrics;
import io.github.aindriub.dataprism.core.spi.DataRequest;
import io.github.aindriub.dataprism.core.spi.DataSourceAdapter;
import io.github.aindriub.dataprism.core.spi.SourceCallContext;
import org.junit.jupiter.api.Test;
import org.slf4j.spi.MDCAdapter;

import java.lang.reflect.Proxy;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;

/** Which calls the fan-out does not make, what it gives back for them, and what it remembers of the rest. */
class FanOutMutantsTest {

    private static final long WAIT_SECONDS = 10;

    private final SourceFanOutDeadlineTest.MutableClock clock = new SourceFanOutDeadlineTest.MutableClock();

    private SourceFanOut fanOut(Duration cancelGrace) {
        return new SourceFanOut(new SourceCircuitBreaker(5, Duration.ofSeconds(5), clock), clock,
                SourceFanOutOptions.defaults(), new SourceCallSlots(), cancelGrace);
    }

    private static RequestLimits limits(int concurrency) {
        return TestLimits.defaults().maxConcurrency(concurrency).perSourceTimeout(Duration.ofMinutes(10))
                .requestTimeout(Duration.ofMinutes(10)).build();
    }

    private static Map<String, DataRequest> ask(List<DataSourceAdapter<?>> adapters) {
        Map<String, DataRequest> requests = new LinkedHashMap<>();
        adapters.forEach(a -> requests.put(a.sourceName(), DataRequest.of("THING", "1")));
        return requests;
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
                    interrupted = true;
                }
            }
        } finally {
            if (interrupted) {
                Thread.currentThread().interrupt();
            }
        }
    }

    private static LinkedBlockingQueue<String> ends(SourceFanOut fanOut) {
        var ended = new LinkedBlockingQueue<String>();
        fanOut.callEndObserver(ended::add);
        return ended;
    }

    private static String next(LinkedBlockingQueue<String> queue) throws InterruptedException {
        String next = queue.poll(WAIT_SECONDS, TimeUnit.SECONDS);
        assertThat(next).as("a call ended").isNotNull();
        return next;
    }

    /** Ignores its interrupt until the test stops it. */
    private static final class Deaf implements DataSourceAdapter<String> {
        final CountDownLatch entered = new CountDownLatch(1);
        final CountDownLatch stop = new CountDownLatch(1);
        final AtomicInteger calls = new AtomicInteger();

        @Override public String sourceName() { return "s"; }
        @Override public Class<String> responseType() { return String.class; }
        @Override public String fetch(DataRequest request) {
            calls.incrementAndGet();
            entered.countDown();
            await(stop);
            return "late";
        }
    }

    // ------------------------------------------------------------------ permits

    @Test
    void aCallWithLessThanAMillisecondLeftIsNotMadeAndTakesNoPermit() throws Exception {
        var fanOut = fanOut(Duration.ofSeconds(WAIT_SECONDS));
        var source = new Deaf();
        source.stop.countDown();
        List<DataSourceAdapter<?>> adapters = List.of(source);
        var permits = new Semaphore(1);
        var queued = new CountDownLatch(1);
        var ended = ends(fanOut);
        var running = TestAsync.supply(() -> fanOut.execute(fanOut.plan(adapters, ask(adapters), limits(1)),
                limits(1), Duration.ofNanos(500_000), permits, queued::countDown));

        next(ended);
        clock.advance(Duration.ofSeconds(1));
        var execution = running.get(WAIT_SECONDS, TimeUnit.SECONDS);

        assertThat(source.calls.get()).isZero();
        assertThat(permits.availablePermits()).isEqualTo(1);
        assertThat(execution.notStarted()).isEqualTo(1);
        assertThat(queued.getCount()).as("a caller that waits for its turn is told").isZero();
    }

    @Test
    void aCallThatGetsNoPermitInTimeIsNotMade() throws Exception {
        var fanOut = fanOut(Duration.ofSeconds(WAIT_SECONDS));
        var one = new SourceFanOutDeadlineTest.Blocking("one");
        var two = new SourceFanOutDeadlineTest.Blocking("two");
        List<DataSourceAdapter<?>> adapters = List.of(one, two);
        var permits = new Semaphore(1);
        var ended = ends(fanOut);
        var running = TestAsync.supply(() -> fanOut.execute(fanOut.plan(adapters, ask(adapters), limits(1)),
                limits(1), Duration.ofMillis(100), permits, () -> { }));

        // The first call to end is the one that never held the permit.
        String without = next(ended);
        var holder = without.equals("one") ? two : one;
        var other = without.equals("one") ? one : two;
        holder.release.countDown();
        next(ended);
        clock.advance(Duration.ofSeconds(1));
        var execution = running.get(WAIT_SECONDS, TimeUnit.SECONDS);

        assertThat(other.calls.get()).isZero();
        assertThat(permits.availablePermits()).isEqualTo(1);
        assertThat(execution.notStarted()).isEqualTo(1);
    }

    @Test
    void aPermitThatComesAfterTheDeadlineIsGivenBack() throws Exception {
        var fanOut = fanOut(Duration.ofSeconds(WAIT_SECONDS));
        var order = new LinkedBlockingQueue<SourceFanOutDeadlineTest.Blocking>();
        var one = new SourceFanOutDeadlineTest.Blocking("one");
        var two = new SourceFanOutDeadlineTest.Blocking("two");
        one.order = order;
        two.order = order;
        List<DataSourceAdapter<?>> adapters = List.of(one, two);
        var permits = new Semaphore(1);
        var paused = new CountDownLatch(1);
        var resume = new CountDownLatch(1);
        var armed = new AtomicBoolean();
        fanOut.tickObserver(now -> {
            if (armed.compareAndSet(true, false)) {
                paused.countDown();
                await(resume);
            }
        });
        var ended = ends(fanOut);
        var running = TestAsync.supply(() -> fanOut.execute(fanOut.plan(adapters, ask(adapters), limits(1)),
                limits(1), Duration.ofMinutes(1), permits, () -> { }));
        var holder = order.poll(WAIT_SECONDS, TimeUnit.SECONDS);
        assertThat(holder).isNotNull();

        // The waiter is held, so only the call itself can see that the deadline has passed.
        armed.set(true);
        await(paused);
        clock.advance(Duration.ofMinutes(2));
        holder.release.countDown();
        next(ended);
        next(ended);
        resume.countDown();
        running.get(WAIT_SECONDS, TimeUnit.SECONDS);

        assertThat(one.calls.get() + two.calls.get()).isEqualTo(1);
        assertThat(permits.availablePermits()).isEqualTo(1);
    }

    // Another execution holds every permit, so only the interrupt can end the wait before its window does.
    @Test
    void aQueuedCallThatIsCancelledAtTheDeadlineStopsWaitingForItsPermit() throws Exception {
        var fanOut = fanOut(Duration.ZERO);
        List<DataSourceAdapter<?>> adapters = List.of(new Deaf());
        var permits = new Semaphore(0);
        var ended = ends(fanOut);
        var running = TestAsync.supply(() -> fanOut.execute(fanOut.plan(adapters, ask(adapters), limits(1)),
                limits(1), Duration.ofMinutes(10), permits, () -> { }));
        long giveUp = System.nanoTime() + TimeUnit.SECONDS.toNanos(WAIT_SECONDS);
        while (!permits.hasQueuedThreads() && System.nanoTime() < giveUp) {
            Thread.onSpinWait();
        }
        assertThat(permits.hasQueuedThreads()).isTrue();

        clock.advance(Duration.ofMinutes(11));
        running.get(WAIT_SECONDS, TimeUnit.SECONDS);

        next(ended);
    }

    @Test
    void aPlanWithNothingToCallTellsACallerThatWaitsForItsTurn() {
        var queued = new AtomicInteger();

        fanOut(Duration.ZERO).execute(fanOut(Duration.ZERO).plan(List.of(), Map.of(), limits(1)), limits(1),
                Duration.ofMinutes(1), new Semaphore(1), queued::incrementAndGet);

        assertThat(queued.get()).isEqualTo(1);
    }

    // ------------------------------------------------------------------ what is reported

    @Test
    void atTheDeadlineAQueuedCallIsReportedAsNeverStarted() throws Exception {
        var fanOut = fanOut(Duration.ofSeconds(WAIT_SECONDS));
        var order = new LinkedBlockingQueue<SourceFanOutDeadlineTest.Blocking>();
        var one = new SourceFanOutDeadlineTest.Blocking("one");
        var two = new SourceFanOutDeadlineTest.Blocking("two");
        one.order = order;
        two.order = order;
        List<DataSourceAdapter<?>> adapters = List.of(one, two);
        var running = TestAsync.supply(() -> fanOut.execute(fanOut.plan(adapters, ask(adapters), limits(1)),
                limits(1)));
        var holder = order.poll(WAIT_SECONDS, TimeUnit.SECONDS);
        assertThat(holder).isNotNull();

        clock.advance(Duration.ofMinutes(11));
        var execution = running.get(WAIT_SECONDS, TimeUnit.SECONDS);

        assertThat(execution.notStarted()).isEqualTo(1);
        assertThat(execution.results()).filteredOn(f -> !f.outcome().sourceName().equals(holder.sourceName()))
                .singleElement().satisfies(f ->
                        assertThat(f.outcome().detail()).isEqualTo("not started before the request deadline"));
    }

    @Test
    void aCallCancelledBeforeItReachedTheSourceSaysHowLongItWasHeld() throws Exception {
        var fanOut = fanOut(Duration.ZERO);
        var source = new Deaf();
        source.stop.countDown();
        List<DataSourceAdapter<?>> adapters = List.of(source);
        var started = new CountDownLatch(1);
        var go = new CountDownLatch(1);
        var ended = ends(fanOut);
        fanOut.callAfterStartObserver(name -> {
            started.countDown();
            await(go);
        });
        var limits = TestLimits.defaults().perSourceTimeout(Duration.ofSeconds(3)).maxConcurrency(1).build();
        var running = TestAsync.supply(() -> fanOut.execute(fanOut.plan(adapters, ask(adapters), limits), limits));
        await(started);

        clock.advance(Duration.ofSeconds(4));
        var execution = running.get(WAIT_SECONDS, TimeUnit.SECONDS);
        go.countDown();
        // Only once the call has ended is it known whether it reached the source.
        next(ended);

        assertThat(execution.results()).singleElement()
                .satisfies(f -> assertThat(f.outcome().took()).isEqualTo(Duration.ofSeconds(4)));
        assertThat(source.calls.get()).isZero();
    }

    // ------------------------------------------------------------------ failures on the call's own thread

    /** A clock that does what the test says on the next reading by a call's own thread. */
    private final class OnWorker extends Clock {
        final AtomicReference<Runnable> next = new AtomicReference<>();

        @Override public ZoneId getZone() { return ZoneOffset.UTC; }
        @Override public Clock withZone(ZoneId zone) { return this; }
        @Override public Instant instant() {
            if (!Thread.currentThread().isVirtual() && Thread.currentThread().getName().startsWith("dataprism-source-")) {
                Runnable action = next.getAndSet(null);
                if (action != null) {
                    action.run();
                }
            }
            return clock.instant();
        }
    }

    private static final class Errors implements PrivacyMetrics {
        final List<String> sources = Collections.synchronizedList(new ArrayList<>());

        @Override public void increment(Metric metric) { }
        @Override public void record(Metric metric, String sourceName, Duration duration) { }
        @Override public void increment(Metric metric, String sourceName) {
            if (metric == Metric.SOURCE_ERRORS) {
                sources.add(sourceName);
            }
        }
    }

    @Test
    void aThreadThatFailedBeforeTheCallIsReportedAsThatEvenWhereTheWaiterGaveUpFirst() throws Exception {
        var workerClock = new OnWorker();
        var errors = new Errors();
        MDCAdapter failingOnWorker = (MDCAdapter) Proxy.newProxyInstance(MDCAdapter.class.getClassLoader(),
                new Class<?>[] {MDCAdapter.class}, (proxy, method, args) -> {
                    if (!Thread.currentThread().isVirtual()) {
                        throw new IllegalStateException("mdc down");
                    }
                    return null;
                });
        var fanOut = new SourceFanOut(new SourceCircuitBreaker(5, Duration.ofSeconds(5), workerClock), workerClock,
                SourceFanOutOptions.defaults().withMetrics(errors)
                        .withMdc(CorrelationMdc.of("transaction_id", failingOnWorker)),
                new SourceCallSlots(), Duration.ZERO);
        var failing = new CountDownLatch(1);
        var go = new CountDownLatch(1);
        // Held after the thread has given the call up and before it says it finished.
        workerClock.next.set(() -> {
            failing.countDown();
            await(go);
        });
        var source = new Deaf();
        List<DataSourceAdapter<?>> adapters = List.of(source);
        var id = CorrelationIdPolicy.opaque("[A-Za-z0-9-]{1,64}").validate("ext-1");
        var request = Map.of("s", DataRequest.of("THING", "1").withContext(new SourceCallContext(id)));
        var running = TestAsync.supply(() -> fanOut.execute(fanOut.plan(adapters, request, limits(1)), limits(1)));
        await(failing);

        clock.advance(Duration.ofMinutes(11));
        var execution = running.get(WAIT_SECONDS, TimeUnit.SECONDS);
        go.countDown();

        assertThat(source.calls.get()).isZero();
        assertThat(execution.notStarted()).isEqualTo(1);
        assertThat(execution.results()).singleElement().satisfies(f -> {
            assertThat(f.outcome().status()).isEqualTo(SourceOutcome.Status.FAILED);
            assertThat(f.outcome().detail()).isEqualTo("IllegalStateException");
            assertThat(f.outcome().took()).isEqualTo(Duration.ofMinutes(11));
        });
        assertThat(errors.sources).containsExactly("s");
    }

    // ------------------------------------------------------------------ calls that outlive their request

    /** Makes the waiter fail once the source has been entered. */
    private static void failTheExecution(SourceFanOut fanOut, CountDownLatch entered) {
        fanOut.tickObserver(now -> {
            if (entered.getCount() == 0) {
                throw new IllegalStateException("observer down");
            }
        });
    }

    @Test
    void aFailedExecutionRemembersACallThatIgnoresItsInterrupt() throws Exception {
        var fanOut = fanOut(Duration.ZERO);
        var source = new Deaf();
        List<DataSourceAdapter<?>> adapters = List.of(source);
        failTheExecution(fanOut, source.entered);

        Throwable failure = catchThrowable(() -> fanOut.execute(fanOut.plan(adapters, ask(adapters), limits(1)),
                limits(1)));

        assertThat(failure).isInstanceOf(SourceFanOut.ExecutionFailure.class);
        assertThat(fanOut.leftovers("s")).isEqualTo(1);
        source.stop.countDown();
    }

    @Test
    void aFailedExecutionGivesACallTheTimeToEndBeforeItCountsIt() throws Exception {
        var fanOut = fanOut(Duration.ofSeconds(WAIT_SECONDS));
        var entered = new CountDownLatch(1);
        var stop = new CountDownLatch(1);
        var requester = new AtomicReference<Thread>();
        // Ends on its interrupt, once the request is waiting for it; a request that does not wait leaves it running.
        DataSourceAdapter<String> source = new DataSourceAdapter<>() {
            @Override public String sourceName() { return "s"; }
            @Override public Class<String> responseType() { return String.class; }
            @Override public String fetch(DataRequest request) {
                entered.countDown();
                try {
                    stop.await(WAIT_SECONDS, TimeUnit.SECONDS);
                } catch (InterruptedException e) {
                    Thread.State state;
                    do {
                        Thread.onSpinWait();
                        state = requester.get().getState();
                    } while (state != Thread.State.TIMED_WAITING && state != Thread.State.TERMINATED);
                    if (state == Thread.State.TERMINATED) {
                        await(stop);
                    }
                }
                return "x";
            }
        };
        List<DataSourceAdapter<?>> adapters = List.of(source);
        failTheExecution(fanOut, entered);
        var failure = new CompletableFuture<Throwable>();

        requester.set(Thread.ofPlatform().daemon().unstarted(() -> failure.complete(catchThrowable(
                () -> fanOut.execute(fanOut.plan(adapters, ask(adapters), limits(1)), limits(1))))));
        requester.get().start();

        assertThat(failure.get(WAIT_SECONDS, TimeUnit.SECONDS)).isInstanceOf(SourceFanOut.ExecutionFailure.class);
        assertThat(fanOut.leftovers("s")).isZero();
        stop.countDown();
    }

    @Test
    void aSourceStaysBusyWhileOneOfTwoLeftoverCallsStillRuns() throws Exception {
        var fanOut = fanOut(Duration.ZERO);
        var first = new Deaf();
        var second = new Deaf();
        var ended = ends(fanOut);
        for (Deaf source : List.of(first, second)) {
            List<DataSourceAdapter<?>> adapters = List.of(source);
            var running = TestAsync.supply(() -> fanOut.execute(fanOut.plan(adapters, ask(adapters), limits(2)),
                    limits(2)));
            await(source.entered);
            clock.advance(Duration.ofMinutes(11));
            assertThat(running.get(WAIT_SECONDS, TimeUnit.SECONDS).results()).singleElement().satisfies(f ->
                    assertThat(f.outcome().detail()).isEqualTo("no answer within 600000ms before the request deadline"));
        }
        assertThat(fanOut.leftovers("s")).isEqualTo(2);

        first.stop.countDown();
        next(ended);

        assertThat(fanOut.leftovers("s")).isEqualTo(1);
        List<DataSourceAdapter<?>> adapters = List.of(second);
        assertThat(fanOut.plan(adapters, ask(adapters), limits(1)).callable()).isEmpty();
        second.stop.countDown();
        next(ended);
        assertThat(fanOut.plan(adapters, ask(adapters), limits(1)).callable()).hasSize(1);
    }

    @Test
    void aTrialCallThatStillRunsKeepsASourceWithALeftoverBusy() throws Exception {
        var breaker = new SourceCircuitBreaker(1, Duration.ofSeconds(5), clock);
        var fanOut = new SourceFanOut(breaker, clock, SourceFanOutOptions.defaults(), new SourceCallSlots(),
                Duration.ZERO);
        var old = new Deaf();
        List<DataSourceAdapter<?>> first = List.of(old);
        var running = TestAsync.supply(() -> fanOut.execute(fanOut.plan(first, ask(first), limits(2)), limits(2)));
        await(old.entered);
        clock.advance(Duration.ofMinutes(11));
        running.get(WAIT_SECONDS, TimeUnit.SECONDS);

        // Past the open time: the next call is the breaker's trial, and the deadline cuts it.
        clock.advance(Duration.ofSeconds(6));
        var trial = new Deaf();
        List<DataSourceAdapter<?>> second = List.of(trial);
        var cut = TestAsync.supply(() -> fanOut.execute(fanOut.plan(second, ask(second), limits(2)), limits(2),
                Duration.ofSeconds(1)));
        await(trial.entered);
        clock.advance(Duration.ofSeconds(2));
        cut.get(WAIT_SECONDS, TimeUnit.SECONDS);

        assertThat(fanOut.plan(second, ask(second), limits(10)).callable()).isEmpty();
        old.stop.countDown();
        trial.stop.countDown();
    }
}
