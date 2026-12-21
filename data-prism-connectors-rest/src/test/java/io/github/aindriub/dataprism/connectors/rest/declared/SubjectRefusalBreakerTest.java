package io.github.aindriub.dataprism.connectors.rest.declared;

import io.github.aindriub.dataprism.core.limits.RequestLimits;
import io.github.aindriub.dataprism.core.spi.DataRequest;
import io.github.aindriub.dataprism.core.spi.DataSourceAdapter;
import io.github.aindriub.dataprism.orchestration.SourceCircuitBreaker;
import io.github.aindriub.dataprism.orchestration.SourceFanOut;
import io.github.aindriub.dataprism.orchestration.SourceFanOutOptions;
import io.github.aindriub.dataprism.orchestration.SourceOutcome;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.time.Clock;
import java.time.Duration;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/** Refusals leave the shared breaker alone; a broken request record still opens it. */
class SubjectRefusalBreakerTest {

    private static final int THRESHOLD = 3;

    private final Harness server = new Harness();
    private final SourceCircuitBreaker breaker =
            new SourceCircuitBreaker(THRESHOLD, Duration.ofMinutes(5), Clock.systemUTC());
    private final SourceFanOut fanOut = new SourceFanOut(breaker, Clock.systemUTC(), SourceFanOutOptions.defaults());

    @AfterEach
    void stop() {
        SubjectRefusalTest.brokenConstructor = false;
        server.close();
    }

    private SourceOutcome call(DataSourceAdapter<?> adapter, String id) {
        return fanOut.fetchAll(List.of(adapter), Map.of("loans", DataRequest.of("LOAN", id)), RequestLimits.DEFAULT)
                .get(0).outcome();
    }

    @ParameterizedTest
    @CsvSource({
            "header,L\u0141,SOURCE_HEADER_NOT_ALLOWED",
            "constructor,reject-1,SOURCE_SUBJECT_NOT_ALLOWED",
            "accessor,accessor-1,SOURCE_SUBJECT_NOT_ALLOWED"})
    void refusalsNeverOpenTheBreaker(String route, String id, String code) {
        Class<?> declaration = route.equals("header") ? Fixtures.GetWithHeader.class
                : SubjectRefusalTest.PostQuery.class;
        server.runner(declaration).run(context -> {
            assertThat(context).hasNotFailed();
            DataSourceAdapter<?> adapter = context.getBean(DataSourceAdapter.class);
            for (int i = 0; i < 3 * THRESHOLD; i++) {
                SourceOutcome outcome = call(adapter, id);
                assertThat(outcome.status()).isEqualTo(SourceOutcome.Status.REFUSED);
                assertThat(outcome.detail()).isEqualTo(code);
            }
            assertThat(breaker.open("loans")).isFalse();
            assertThat(server.seen).isEmpty();
            call(adapter, "L-1");
            assertThat(server.seen).hasSize(1);
        });
    }

    @Test
    void aRecordBrokenForEverySubjectOpensTheBreaker() {
        server.runner(SubjectRefusalTest.PostQuery.class).run(context -> {
            assertThat(context).hasNotFailed();
            DataSourceAdapter<?> adapter = context.getBean(DataSourceAdapter.class);
            SubjectRefusalTest.brokenConstructor = true;
            for (int i = 0; i < THRESHOLD; i++) {
                assertThat(call(adapter, "L-1").status()).isEqualTo(SourceOutcome.Status.FAILED);
            }
            assertThat(breaker.open("loans")).isTrue();
        });
    }
}
