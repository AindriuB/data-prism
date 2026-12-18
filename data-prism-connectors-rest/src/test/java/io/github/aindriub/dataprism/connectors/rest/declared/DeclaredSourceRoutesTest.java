package io.github.aindriub.dataprism.connectors.rest.declared;

import io.github.aindriub.dataprism.core.correlation.CorrelationIdPolicy;
import io.github.aindriub.dataprism.core.limits.RequestLimits;
import io.github.aindriub.dataprism.core.spi.DataRequest;
import io.github.aindriub.dataprism.core.spi.DataSourceAdapter;
import io.github.aindriub.dataprism.core.spi.SourceCallContext;
import io.github.aindriub.dataprism.orchestration.ContextRequest;
import io.github.aindriub.dataprism.orchestration.ContextResponse;
import io.github.aindriub.dataprism.orchestration.SourceResult;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.Collection;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Both routes against an in-test HTTP server: the request each declares, and what the engine returns. */
class DeclaredSourceRoutesTest {

    private final Harness server = new Harness();

    @AfterEach
    void stop() {
        server.close();
    }

    private static String entities(ContextResponse response) {
        return response.sources().values().stream().filter(SourceResult::isAnswered)
                .map(r -> r.entity().toString()).collect(java.util.stream.Collectors.joining());
    }

    private ContextResponse ask(Collection<? extends DataSourceAdapter<?>> adapters) {
        return Harness.orchestrator(adapters, RequestLimits.DEFAULT)
                .buildContext(ContextRequest.of("LOAN", "L-1"), Harness.privacy(), Harness.caller());
    }

    private void assertScrubbed(ContextResponse response) {
        String shown = entities(response);
        assertThat(shown).contains("\"status\":\"ACTIVE\"").doesNotContain("Alice Raw", "loanId", "borrower\":\"Alice");
        assertThat(shown).contains("borrower");
    }

    @Test
    @DisplayName("record route: GET <base-url>/loans/<subject>, and the record comes back scrubbed")
    void recordRoute() {
        server.runner(Fixtures.RecordLoan.class).run(context -> {
            assertThat(context).hasNotFailed();
            assertScrubbed(ask(Harness.adapters(context)));
            assertThat(server.seen).hasSize(1);
            assertThat(server.seen.get(0).method()).isEqualTo("GET");
            assertThat(server.seen.get(0).rawPath()).isEqualTo("/loans/L-1");
        });
    }

    @Test
    @DisplayName("record route: a hostile subject reaches the server as one encoded path segment")
    void hostileSubject() {
        server.runner(Fixtures.RecordLoan.class).run(context -> {
            DataSourceAdapter<?> adapter = context.getBean(DataSourceAdapter.class);
            adapter.fetch(DataRequest.of("LOAN", "../../admin?x=1#f"));
            Harness.Seen seen = server.seen.get(0);
            assertThat(seen.rawQuery()).isNull();
            assertThat(seen.rawPath()).startsWith("/loans/").doesNotContain("?", "#");
            assertThat(seen.rawPath().chars().filter(c -> c == '/').count()).isEqualTo(2);
        });
    }

    @Test
    @DisplayName("a 404 is NO_DATA for that source, and the other source still answers")
    void notFoundIsNoData() {
        server.status = 404;
        DataSourceAdapter<Fixtures.Loan> other = new DataSourceAdapter<>() {
            @Override public String sourceName() { return "other"; }
            @Override public Class<Fixtures.Loan> responseType() { return Fixtures.Loan.class; }
            @Override public Fixtures.Loan fetch(DataRequest request) {
                return new Fixtures.Loan("L-1", "Bob Raw", "ACTIVE");
            }
        };
        server.runner(Fixtures.RecordLoan.class).run(context -> {
            List<DataSourceAdapter<?>> adapters = new java.util.ArrayList<>(Harness.adapters(context));
            adapters.add(other);
            ContextResponse response = ask(adapters);
            assertThat(response.sources().values()).extracting(SourceResult::status)
                    .containsExactlyInAnyOrder("NO_DATA", "ANSWERED");
        });
    }

    @Test
    @DisplayName("interface route: POST with the subject wrapped in a record sends exactly {\"loanId\":...}")
    void postWithRecordBody() {
        server.runner(Fixtures.PostWithRecordBody.class).run(context -> {
            assertScrubbed(ask(Harness.adapters(context)));
            Harness.Seen seen = server.seen.get(0);
            assertThat(seen.method()).isEqualTo("POST");
            assertThat(seen.rawPath()).isEqualTo("/loans/lookup");
            assertThat(seen.body()).isEqualTo("{\"loanId\":\"L-1\"}");
        });
    }

    @Test
    @DisplayName("interface route: GET with a query parameter and a static header from the exchange annotation")
    void getWithQueryParameter() {
        server.runner(Fixtures.GetWithQueryParam.class).run(context -> {
            assertScrubbed(ask(Harness.adapters(context)));
            Harness.Seen seen = server.seen.get(0);
            assertThat(seen.method()).isEqualTo("GET");
            assertThat(seen.rawPath()).isEqualTo("/loans");
            assertThat(seen.rawQuery()).isEqualTo("id=L-1");
            assertThat(seen.headers().getFirst("X-Client-Version")).isEqualTo("1.4.0");
            assertThat(seen.headers().getFirst("Accept")).isEqualTo("application/json");
        });
    }

    @Test
    @DisplayName("interface route: a hostile subject is one encoded query value, and a 404 is no data")
    void interfaceHostileAndNotFound() {
        server.runner(Fixtures.GetWithQueryParam.class).run(context -> {
            DataSourceAdapter<?> adapter = context.getBean(DataSourceAdapter.class);
            server.status = 404;
            assertThat(adapter.fetch(DataRequest.of("LOAN", "a&admin=1#f"))).isNull();
            assertThat(server.seen.get(0).rawQuery()).startsWith("id=").doesNotContain("&", "#");
        });
    }

    @Test
    @DisplayName("interface route: a server error propagates to the fan-out")
    void interfaceServerErrorPropagates() {
        server.status = 500;
        server.runner(Fixtures.GetWithQueryParam.class).run(context -> {
            DataSourceAdapter<?> adapter = context.getBean(DataSourceAdapter.class);
            assertThatThrownBy(() -> adapter.fetch(DataRequest.of("LOAN", "L-1")))
                    .isInstanceOf(org.springframework.web.client.HttpServerErrorException.class);
        });
    }

    @Test
    @DisplayName("the outbound correlation header is sent on both routes, for that call only")
    void correlationHeader() {
        var id = CorrelationIdPolicy.opaque(CorrelationIdPolicy.DEFAULT_OPAQUE_PATTERN)
                .validate("abcdef0123456789abcd").orElseThrow();
        server.runnerFor(List.of(Fixtures.GetWithQueryParam.class), "2s")
                .withPropertyValues("dataprism.correlation.outbound.header=X-Correlation-Id")
                .run(context -> {
                    DataSourceAdapter<?> adapter = context.getBean(DataSourceAdapter.class);
                    adapter.fetch(DataRequest.of("LOAN", "L-1").withContext(SourceCallContext.of(id)));
                    adapter.fetch(DataRequest.of("LOAN", "L-2"));
                    assertThat(server.seen.get(0).headers().getFirst("X-Correlation-Id")).isEqualTo(id.value());
                    assertThat(server.seen.get(1).headers().getFirst("X-Correlation-Id")).isNull();
                });
        server.seen.clear();
        server.runnerFor(List.of(Fixtures.RecordLoan.class), "2s")
                .withPropertyValues("dataprism.correlation.outbound.header=X-Correlation-Id")
                .run(context -> {
                    context.getBean(DataSourceAdapter.class)
                            .fetch(DataRequest.of("LOAN", "L-1").withContext(SourceCallContext.of(id)));
                    assertThat(server.seen.get(0).headers().getFirst("X-Correlation-Id")).isEqualTo(id.value());
                });
    }

    private static final String CORRELATION = "abcdef0123456789abcd";

    private void placement(Class<?> declared, boolean withCorrelation, String refusedSubject, boolean refusedByCorrelation) {
        var id = CorrelationIdPolicy.opaque(CorrelationIdPolicy.DEFAULT_OPAQUE_PATTERN).validate(CORRELATION)
                .orElseThrow();
        var runner = server.runnerFor(List.of(declared), "2s");
        if (withCorrelation) {
            runner = runner.withPropertyValues("dataprism.correlation.outbound.header=X-Correlation-Id");
        }
        runner.run(context -> {
            assertThat(context).hasNotFailed();
            DataSourceAdapter<?> adapter = context.getBean(DataSourceAdapter.class);
            DataRequest refused = DataRequest.of("LOAN", refusedSubject);
            if (refusedByCorrelation) {
                refused = refused.withContext(SourceCallContext.of(id));
            }
            DataRequest request = refused;
            assertThatThrownBy(() -> adapter.fetch(request)).hasMessageStartingWith("SOURCE_HEADER_NOT_ALLOWED:")
                    .hasMessageNotContaining(refusedSubject).hasMessageNotContaining(CORRELATION);
            assertThat(server.seen).isEmpty();
            assertThat(adapter.fetch(DataRequest.of("LOAN", "L-1"))).isNotNull();
            assertThat(server.seen).hasSize(1);
        });
    }

    @Test
    @DisplayName("per call: the subject in a static header other than its own refuses that call, with or without a correlation header")
    void subjectPlacement() {
        placement(Fixtures.StaticNameAcme.class, false, "acme-42", false);
        server.seen.clear();
        placement(Fixtures.StaticNameAcme.class, true, "acme-42", false);
    }

    @Test
    @DisplayName("per call: a correlation id equal to a static header value refuses that call")
    void correlationPlacement() {
        placement(Fixtures.StaticNameCorrelationValue.class, true, "L-9", true);
    }

    @Test
    @DisplayName("timeout takes effect on both routes, and a source slower than it gets a timed-out status")
    void timeoutTakesEffect() {
        server.delayMillis = 2500;
        for (Class<?> declared : List.of(Fixtures.RecordLoan.class, Fixtures.GetWithQueryParam.class)) {
            server.runnerFor(List.of(declared), "400ms").run(context -> {
                DataSourceAdapter<?> adapter = context.getBean(DataSourceAdapter.class);
                long started = System.nanoTime();
                assertThatThrownBy(() -> adapter.fetch(DataRequest.of("LOAN", "L-1")))
                        .hasRootCauseInstanceOf(java.net.http.HttpTimeoutException.class);
                assertThat(Duration.ofNanos(System.nanoTime() - started)).isLessThan(Duration.ofMillis(2000));
            });
        }
        server.runnerFor(List.of(Fixtures.RecordLoan.class), "400ms").run(context -> {
            RequestLimits limits = new RequestLimits(8, 500, 512 * 1024, Duration.ofMillis(400), 4, 100,
                    Duration.ofSeconds(5), 50_000);
            var orchestrator = Harness.orchestrator(Harness.adapters(context), limits);
            assertThatThrownBy(() -> orchestrator.buildContext(ContextRequest.of("LOAN", "L-1"),
                    Harness.privacy(), Harness.caller())).hasMessageContaining("NO_SOURCE_DATA");
        });
    }
}
