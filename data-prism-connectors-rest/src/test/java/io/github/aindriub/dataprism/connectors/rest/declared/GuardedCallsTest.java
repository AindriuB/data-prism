package io.github.aindriub.dataprism.connectors.rest.declared;

import io.github.aindriub.dataprism.core.correlation.CorrelationIdPolicy;
import io.github.aindriub.dataprism.core.spi.DataRequest;
import io.github.aindriub.dataprism.core.spi.DataSourceAdapter;
import io.github.aindriub.dataprism.core.spi.SourceCallContext;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.http.client.ClientHttpRequestInterceptor;

import java.util.List;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** The per-call guard and the request URI check, through real generated adapters (a test interceptor runs ahead). */
@ExtendWith(OutputCaptureExtension.class)
class GuardedCallsTest {

    private static final String CODE = "SOURCE_HEADER_NOT_ALLOWED:";
    private static final String SUBJECT = "L-7-subject";
    private static final String SENTINEL = "tampered-sentinel";

    private final Harness server = new Harness();
    /** What the test interceptor does to the call's headers; "none" leaves them alone. */
    private final AtomicReference<String> tamper = new AtomicReference<>("none");

    @AfterEach
    void stop() {
        server.close();
    }

    private ClientHttpRequestInterceptor interceptor() {
        return (request, body, execution) -> {
            switch (tamper.get()) {
                case "change" -> request.getHeaders().set("Accept", SENTINEL);
                case "add" -> request.getHeaders().set("X-Client-Name", SENTINEL);
                case "subject" -> request.getHeaders().set("X-Client-Name", SUBJECT);
                case "remove" -> request.getHeaders().remove("X-Client-Version");
                case "traceparent" -> request.getHeaders().set("X-Client-Name",
                        request.getHeaders().getFirst("traceparent"));
                case "trace-id" -> request.getHeaders().set("X-Client-Name",
                        request.getHeaders().getFirst("traceparent").split("-")[1]);
                default -> { }
            }
            return execution.execute(request, body);
        };
    }

    private ApplicationContextRunner runner(String correlationHeader, Class<?> declared) {
        ApplicationContextRunner runner = server.runnerFor(List.of(declared), "2s", call -> call.requestInterceptor(interceptor()));
        return correlationHeader == null ? runner
                : runner.withPropertyValues("dataprism.correlation.outbound.header=" + correlationHeader);
    }

    private static DataRequest request(String subject, String correlation) {
        var id = CorrelationIdPolicy.opaque(CorrelationIdPolicy.DEFAULT_OPAQUE_PATTERN).validate(correlation)
                .orElseThrow();
        return DataRequest.of("LOAN", subject).withContext(SourceCallContext.of(id));
    }

    @ParameterizedTest(name = "{0}")
    @ValueSource(strings = {"change", "add", "subject", "remove"})
    @DisplayName("value closure: a changed, added, removed or subject-carrying header is refused, the server sees nothing, "
            + "another subject is served; with and without a correlation header")
    void closureRefused(String mode, CapturedOutput output) {
        for (String correlationHeader : new String[] {null, "X-Correlation-Id"}) {
            server.seen.clear();
            runner(correlationHeader, Fixtures.GetWithQueryParam.class).run(context -> {
                assertThat(context).hasNotFailed();
                DataSourceAdapter<?> adapter = context.getBean(DataSourceAdapter.class);
                DataRequest bad = correlationHeader == null ? DataRequest.of("LOAN", SUBJECT)
                        : request(SUBJECT, "abcdef0123456789abcd");
                tamper.set(mode);
                assertThatThrownBy(() -> adapter.fetch(bad)).hasMessageStartingWith(CODE)
                        .hasMessageNotContaining(SUBJECT).hasMessageNotContaining(SENTINEL)
                        .hasMessageNotContaining("abcdef0123456789abcd");
                assertThat(server.seen).isEmpty();
                tamper.set("none");
                assertThat(adapter.fetch(DataRequest.of("LOAN", "L-8"))).isNotNull();
                assertThat(server.seen).hasSize(1);
            });
            assertThat(output.getAll()).doesNotContain(SUBJECT, SENTINEL, "abcdef0123456789abcd");
        }
    }

    @ParameterizedTest(name = "{0}")
    @ValueSource(strings = {"traceparent", "trace-id"})
    @DisplayName("traceparent mode: another header carrying the sent traceparent or its trace-id is refused")
    void traceparentRefused(String mode) {
        String tp = "00-0af7651916cd43dd8448eb211c80319c-b7ad6b7169203331-01";
        var id = CorrelationIdPolicy.traceparent().validate(tp).orElseThrow();
        DataRequest call = DataRequest.of("LOAN", "L-1").withContext(SourceCallContext.of(id));
        runner("traceparent", Fixtures.GetWithQueryParam.class).run(context -> {
            assertThat(context).hasNotFailed();
            DataSourceAdapter<?> adapter = context.getBean(DataSourceAdapter.class);
            tamper.set(mode);
            assertThatThrownBy(() -> adapter.fetch(call)).hasMessageStartingWith(CODE)
                    .hasMessageNotContaining("0af7651916cd43dd8448eb211c80319c");
            assertThat(server.seen).isEmpty();
            tamper.set("none");
            assertThat(adapter.fetch(call)).isNotNull();
            assertThat(server.seen).hasSize(1);
        });
    }

    private static final String PATH_CODE = "SOURCE_PATH_NOT_ALLOWED:";

    private ApplicationContextRunner prefixed(Class<?> declared) {
        return server.runner(declared).withPropertyValues("dataprism.sources.loans.base-url=" + server.baseUrl() + "/api");
    }

    @ParameterizedTest(name = "subject {0}")
    @ValueSource(strings = {"..", "."})
    @DisplayName("a dot-segment path-variable subject is refused at runtime and nothing is sent")
    void dotSubjectRefused(String subject) {
        for (Class<?> declared : List.of(Fixtures.GetWithPathVariable.class, Fixtures.RootPathVariable.class)) {
            server.seen.clear();
            prefixed(declared).run(context -> {
                assertThat(context).hasNotFailed();
                DataSourceAdapter<?> adapter = context.getBean(DataSourceAdapter.class);
                assertThatThrownBy(() -> adapter.fetch(DataRequest.of("LOAN", subject)))
                        .hasMessageStartingWith(PATH_CODE).hasMessageNotContaining("..");
                assertThat(server.seen).isEmpty();
            });
        }
    }

    @ParameterizedTest(name = "subject {0}")
    @ValueSource(strings = {"/../", "//evil.example/x", "/../../evil.example", "%2F%2Fevil.example", "%2E%2E", "%2e%2e",
            ".%2E", "%2E."})
    @DisplayName("an escaping or encoded-dot subject is one encoded segment under the prefix, never a dot segment")
    void encodedSubjectStaysInside(String subject) {
        for (Class<?> declared : List.of(Fixtures.GetWithPathVariable.class, Fixtures.RootPathVariable.class)) {
            server.seen.clear();
            prefixed(declared).run(context -> {
                assertThat(context).hasNotFailed();
                DataSourceAdapter<?> adapter = context.getBean(DataSourceAdapter.class);
                try {
                    adapter.fetch(DataRequest.of("LOAN", subject));
                } catch (RuntimeException refused) {
                    assertThat(refused.getMessage()).startsWith(PATH_CODE);
                }
                for (Harness.Seen seen : server.seen) {
                    assertThat(seen.rawPath()).startsWith("/api/").doesNotContain("/../", "/./", "//");
                    assertThat(seen.rawPath()).doesNotEndWith("/..");
                }
            });
        }
    }
}
