package io.github.aindriub.dataprism.orchestration;

import io.github.aindriub.dataprism.core.metrics.Metric;
import io.github.aindriub.dataprism.core.metrics.PrivacyMetrics;
import io.github.aindriub.dataprism.core.spi.DataRequest;
import io.github.aindriub.dataprism.core.spi.DataSourceAdapter;
import io.github.aindriub.dataprism.core.spi.SourceCallRefusedException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;

import static org.assertj.core.api.Assertions.assertThat;

/** A call an adapter refuses before sending is a refusal of that source and no verdict for its breaker. */
class SourceFanOutPreSendRefusalTest {

    private static final String PATH = "SOURCE_PATH_NOT_ALLOWED";

    /** An adapter that counts its calls and throws what the test supplies. */
    private static final class Thrower implements DataSourceAdapter<String> {
        final AtomicInteger calls = new AtomicInteger();
        final String name;
        volatile Supplier<RuntimeException> next;

        Thrower(Supplier<RuntimeException> next) {
            this("loans", next);
        }

        Thrower(String name, Supplier<RuntimeException> next) {
            this.name = name;
            this.next = next;
        }

        @Override
        public String sourceName() {
            return name;
        }

        @Override
        public Class<String> responseType() {
            return String.class;
        }

        @Override
        public String fetch(DataRequest request) {
            calls.incrementAndGet();
            throw next.get();
        }
    }

    private static RuntimeException refusal() {
        return new SourceCallRefusedException(PATH, "source loans refused");
    }

    private static RuntimeException failure() {
        return new IllegalStateException("boom");
    }

    private static List<SourceFanOut.Fetched> call(SourceFanOut fanOut, DataSourceAdapter<?> adapter) {
        return fanOut.fetchAll(List.of(adapter), Map.of(adapter.sourceName(), DataRequest.of("THING", "s-1")),
                TestLimits.defaults().perSourceTimeout(Duration.ofSeconds(5)).build());
    }

    private static SourceOutcome.Status statusOf(SourceFanOut fanOut, DataSourceAdapter<?> adapter) {
        return call(fanOut, adapter).get(0).outcome().status();
    }

    @ParameterizedTest
    @ValueSource(strings = {PATH, "SOURCE_HEADER_NOT_ALLOWED"})
    void aRefusedCallIsRefusedWithItsCodeAndNoRecordAndNoErrorCount(String code) {
        List<Metric> errors = new ArrayList<>();
        PrivacyMetrics metrics = new PrivacyMetrics() {
            @Override
            public void increment(Metric metric) {
            }

            @Override
            public void increment(Metric metric, String sourceName) {
                errors.add(metric);
            }

            @Override
            public void record(Metric metric, String sourceName, Duration duration) {
            }
        };
        var fanOut = new SourceFanOut(SourceCircuitBreaker.disabled(), java.time.Clock.systemUTC(),
                SourceFanOutOptions.defaults().withMetrics(metrics));
        // A failing source in the same call proves the capture sees SOURCE_ERRORS when there is one.
        var broken = new Thrower("broken", SourceFanOutPreSendRefusalTest::failure);
        var refusing = new Thrower(() -> new SourceCallRefusedException(code, "source loans refused"));

        var results = fanOut.fetchAll(List.of(broken, refusing),
                Map.of("broken", DataRequest.of("THING", "s-1"), "loans", DataRequest.of("THING", "s-1")),
                TestLimits.defaults().perSourceTimeout(Duration.ofSeconds(5)).build());

        var refused = results.stream().filter(f -> f.outcome().sourceName().equals("loans")).findFirst().orElseThrow();
        assertThat(refused.outcome().status()).isEqualTo(SourceOutcome.Status.REFUSED);
        assertThat(refused.outcome().detail()).isEqualTo(code);
        assertThat(refused.record()).isNull();
        assertThat(errors).as("only the failing source is counted").containsExactly(Metric.SOURCE_ERRORS);
    }

    @Test
    void manyRefusalsNeverOpenTheBreakerAndTheNextCallReachesTheAdapter() {
        var breaker = new SourceCircuitBreaker(2, Duration.ofMinutes(5), java.time.Clock.systemUTC());
        var fanOut = new SourceFanOut(breaker, java.time.Clock.systemUTC(), SourceFanOutOptions.defaults());
        var adapter = new Thrower(SourceFanOutPreSendRefusalTest::refusal);

        for (int i = 0; i < 6; i++) {
            assertThat(statusOf(fanOut, adapter)).isEqualTo(SourceOutcome.Status.REFUSED);
        }
        assertThat(breaker.open("loans")).isFalse();
        assertThat(adapter.calls).hasValue(6);
        assertThat(statusOf(fanOut, adapter)).isEqualTo(SourceOutcome.Status.REFUSED);
        assertThat(adapter.calls).as("the call reached the adapter").hasValue(7);
    }

    @Test
    void aRefusalNeitherCountsNorResetsTheFailureStreak() {
        var breaker = new SourceCircuitBreaker(2, Duration.ofMinutes(5), java.time.Clock.systemUTC());
        var fanOut = new SourceFanOut(breaker, java.time.Clock.systemUTC(), SourceFanOutOptions.defaults());
        var adapter = new Thrower(SourceFanOutPreSendRefusalTest::failure);

        assertThat(statusOf(fanOut, adapter)).isEqualTo(SourceOutcome.Status.FAILED);
        adapter.next = SourceFanOutPreSendRefusalTest::refusal;
        assertThat(statusOf(fanOut, adapter)).isEqualTo(SourceOutcome.Status.REFUSED);
        assertThat(breaker.open("loans")).as("a refusal is not a failure").isFalse();
        adapter.next = SourceFanOutPreSendRefusalTest::failure;
        assertThat(statusOf(fanOut, adapter)).isEqualTo(SourceOutcome.Status.FAILED);
        assertThat(breaker.open("loans")).as("the refusal did not reset the streak").isTrue();
    }

    @Test
    void aRefusedHalfOpenTrialIsHandedBackAndTheBreakerStaysHalfOpen() {
        var clock = new SourceFanOutDeadlineTest.MutableClock();
        var breaker = new SourceCircuitBreaker(1, Duration.ofSeconds(5), clock);
        var fanOut = new SourceFanOut(breaker, clock, SourceFanOutOptions.defaults());
        var adapter = new Thrower(SourceFanOutPreSendRefusalTest::failure);
        assertThat(statusOf(fanOut, adapter)).isEqualTo(SourceOutcome.Status.FAILED);
        assertThat(breaker.open("loans")).isTrue();
        clock.advance(Duration.ofSeconds(6));

        adapter.next = SourceFanOutPreSendRefusalTest::refusal;
        assertThat(statusOf(fanOut, adapter)).as("the trial call").isEqualTo(SourceOutcome.Status.REFUSED);
        assertThat(adapter.calls).hasValue(2);
        // Half-open: admit hands out a trial, where a closed breaker admits with none.
        var probe = breaker.admit("loans");
        assertThat(probe.holdsTrial()).as("the breaker is still half-open").isTrue();
        breaker.releaseTrial("loans", probe);

        // The trial was handed back: the next call is admitted as the trial again.
        assertThat(statusOf(fanOut, adapter)).isEqualTo(SourceOutcome.Status.REFUSED);
        assertThat(adapter.calls).as("the next call was admitted").hasValue(3);
    }

    @Test
    void aPlainIllegalStateExceptionWithACodePrefixIsStillAFailureAndCounts() {
        var breaker = new SourceCircuitBreaker(2, Duration.ofMinutes(5), java.time.Clock.systemUTC());
        var fanOut = new SourceFanOut(breaker, java.time.Clock.systemUTC(), SourceFanOutOptions.defaults());
        var adapter = new Thrower(() -> new IllegalStateException(PATH + ": x"));

        var outcome = call(fanOut, adapter).get(0).outcome();
        assertThat(outcome.status()).isEqualTo(SourceOutcome.Status.FAILED);
        assertThat(outcome.detail()).isEqualTo("IllegalStateException");
        assertThat(statusOf(fanOut, adapter)).isEqualTo(SourceOutcome.Status.FAILED);
        assertThat(breaker.open("loans")).isTrue();
    }

    @Test
    void anExceptionCausedByTheTypeIsStillAFailureAndCounts() {
        var breaker = new SourceCircuitBreaker(1, Duration.ofMinutes(5), java.time.Clock.systemUTC());
        var fanOut = new SourceFanOut(breaker, java.time.Clock.systemUTC(), SourceFanOutOptions.defaults());
        var adapter = new Thrower(() -> new RuntimeException("wrapped", refusal()));

        var outcome = call(fanOut, adapter).get(0).outcome();
        assertThat(outcome.status()).isEqualTo(SourceOutcome.Status.FAILED);
        assertThat(outcome.detail()).isEqualTo("RuntimeException");
        assertThat(breaker.open("loans")).isTrue();
    }

    private static final class LatencyCapture implements PrivacyMetrics {
        final List<Metric> latencies = new ArrayList<>();

        @Override
        public void increment(Metric metric) {
        }

        @Override
        public void increment(Metric metric, String sourceName) {
        }

        @Override
        public void record(Metric metric, String sourceName, Duration duration) {
            latencies.add(metric);
        }
    }

    private static SourceFanOut.Execution execute(SourceFanOut fanOut, DataSourceAdapter<?> adapter) {
        var limits = TestLimits.defaults().perSourceTimeout(Duration.ofSeconds(5)).build();
        var plan = fanOut.plan(List.of(adapter), Map.of(adapter.sourceName(), DataRequest.of("THING", "s-1")), limits);
        return fanOut.execute(plan, limits);
    }

    @Test
    void aRefusedCallWasStartedSoItsReadStaysCharged() {
        var fanOut = new SourceFanOut(SourceCircuitBreaker.disabled(), java.time.Clock.systemUTC(),
                SourceFanOutOptions.defaults());

        var execution = execute(fanOut, new Thrower(SourceFanOutPreSendRefusalTest::refusal));

        assertThat(execution.results().get(0).outcome().status()).isEqualTo(SourceOutcome.Status.REFUSED);
        assertThat(execution.notStarted()).isZero();
    }

    @Test
    void aRefusedCallRecordsNoLatencySampleWhereAnAnsweredCallDoes() {
        var capture = new LatencyCapture();
        var fanOut = new SourceFanOut(SourceCircuitBreaker.disabled(), java.time.Clock.systemUTC(),
                SourceFanOutOptions.defaults().withMetrics(capture));

        statusOf(fanOut, new Thrower(SourceFanOutPreSendRefusalTest::refusal));
        assertThat(capture.latencies).as("a refusal is no timing of the source").isEmpty();

        statusOf(fanOut, new Thrower(SourceFanOutPreSendRefusalTest::failure));
        assertThat(capture.latencies).as("control: a failed call records one").containsExactly(Metric.SOURCE_LATENCY);
    }
}
