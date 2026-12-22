package io.github.aindriub.dataprism.connectors.rest.declared;

import io.github.aindriub.dataprism.core.refusal.StartupRefusalException;
import io.github.aindriub.dataprism.core.spi.DataRequest;
import io.github.aindriub.dataprism.core.spi.DataSourceAdapter;
import io.github.aindriub.dataprism.core.spi.SourceCallRefusedException;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import org.springframework.http.client.ClientHttpRequest;

import java.net.URI;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** A refusal at call time is the SPI type, so the fan-out can tell it from a failure; a startup refusal is not. */
class RuntimeRefusalTypeTest {

    private final Harness server = new Harness();

    @AfterEach
    void stop() {
        server.close();
    }

    @Test
    void aDotSubjectOverLoopbackThrowsExactlyTheTypeWithThePathCodeAndSendsNothing() {
        server.runner(Fixtures.GetWithPathVariable.class)
                .withPropertyValues("dataprism.sources.loans.base-url=" + server.baseUrl() + "/api").run(context -> {
                    assertThat(context).hasNotFailed();
                    DataSourceAdapter<?> adapter = context.getBean(DataSourceAdapter.class);
                    assertThatThrownBy(() -> adapter.fetch(DataRequest.of("LOAN", "..")))
                            .isExactlyInstanceOf(SourceCallRefusedException.class)
                            .satisfies(e -> assertThat(((SourceCallRefusedException) e).code())
                                    .isEqualTo("SOURCE_PATH_NOT_ALLOWED"));
                    assertThat(server.seen).isEmpty();
                    // The capture works: an ordinary subject is sent.
                    adapter.fetch(DataRequest.of("LOAN", "L-8"));
                    assertThat(server.seen).hasSize(1);
                });
    }

    @Test
    void aTamperedHeaderOverLoopbackThrowsExactlyTheTypeWithTheHeaderCodeAndSendsNothing() {
        boolean[] tamper = {true};
        server.runnerFor(List.of(Fixtures.GetWithQueryParam.class), "2s", call -> call.requestInterceptor(
                (request, body, execution) -> {
                    if (tamper[0]) {
                        request.getHeaders().set("X-Client-Name", "tampered-sentinel");
                    }
                    return execution.execute(request, body);
                })).run(context -> {
                    assertThat(context).hasNotFailed();
                    DataSourceAdapter<?> adapter = context.getBean(DataSourceAdapter.class);
                    assertThatThrownBy(() -> adapter.fetch(DataRequest.of("LOAN", "L-7")))
                            .isExactlyInstanceOf(SourceCallRefusedException.class)
                            .satisfies(e -> assertThat(((SourceCallRefusedException) e).code())
                                    .isEqualTo("SOURCE_HEADER_NOT_ALLOWED"));
                    assertThat(server.seen).isEmpty();
                    tamper[0] = false;
                    adapter.fetch(DataRequest.of("LOAN", "L-8"));
                    assertThat(server.seen).hasSize(1);
                });
    }

    @Test
    void aProbeRefusalAtStartupIsNotTheType() throws Exception {
        OutboundHeaderGuard probe = new OutboundHeaderGuard("source loans", new ProbeTransport(), null, null, null, null)
                .within(URI.create("https://api.example.invalid/api")).recording();

        assertThatThrownBy(() -> probe.createRequest(URI.create("https://api.example.invalid/api/../x"), HttpMethod.GET))
                .isExactlyInstanceOf(StartupRefusalException.class)
                .hasMessageStartingWith("INVALID_DECLARED_SOURCE:");
        ClientHttpRequest request = probe.createRequest(URI.create("https://api.example.invalid/api/x"), HttpMethod.GET);
        request.getHeaders().add("Authorization", "value-sentinel");
        assertThatThrownBy(request::execute).isExactlyInstanceOf(StartupRefusalException.class)
                .hasMessageStartingWith("SOURCE_HEADER_NOT_ALLOWED:");
    }
}
