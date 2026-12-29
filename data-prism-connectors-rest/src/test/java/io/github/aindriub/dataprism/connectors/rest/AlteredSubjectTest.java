package io.github.aindriub.dataprism.connectors.rest;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.classic.spi.ThrowableProxyUtil;
import ch.qos.logback.core.read.ListAppender;
import com.sun.net.httpserver.HttpServer;
import io.github.aindriub.dataprism.core.limits.RequestLimits;
import io.github.aindriub.dataprism.core.model.FieldMetadata;
import io.github.aindriub.dataprism.core.spi.DataRequest;
import io.github.aindriub.dataprism.core.spi.DataSourceAdapter;
import io.github.aindriub.dataprism.core.spi.SourceCallRefusedException;
import io.github.aindriub.dataprism.orchestration.SourceCircuitBreaker;
import io.github.aindriub.dataprism.orchestration.SourceFanOut;
import io.github.aindriub.dataprism.orchestration.SourceFanOutOptions;
import io.github.aindriub.dataprism.orchestration.SourceOutcome;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.slf4j.LoggerFactory;
import org.springframework.web.client.RestClient;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.catchThrowable;

/** A subject that would reach the source altered is refused before anything is sent. */
class AlteredSubjectTest {

    private static final String CODE = "SOURCE_SUBJECT_NOT_ALLOWED";

    private HttpServer server;
    private final List<String> rawPaths = new CopyOnWriteArrayList<>();

    @BeforeEach
    void start() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            rawPaths.add(exchange.getRequestURI().getRawPath());
            byte[] body = "{\"customerId\":\"L-1\"}".getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, body.length);
            try (OutputStream out = exchange.getResponseBody()) {
                out.write(body);
            }
        });
        server.start();
    }

    @AfterEach
    void stop() {
        server.stop(0);
    }

    private DataSourceAdapter<?> adapter(String kind) {
        URI base = URI.create("http://127.0.0.1:" + server.getAddress().getPort());
        RestSource transport = new RestSource("loans", base, "/loans/{subject}", Duration.ofSeconds(2));
        if (kind.equals("rest")) {
            return new RestDataSourceAdapter<>(transport, RestClient.create(), String.class);
        }
        Map<String, FieldMetadata> fields = Map.of("customerId",
                new FieldMetadata("customerId", true, FieldMetadata.SELF, List.of(),
                        io.github.aindriub.dataprism.annotations.PrivacyNamespace.NONE, null, "", null,
                        String.class, null));
        return new ConfiguredJsonDataSourceAdapter(
                new ConfiguredJsonSource(transport, "customer-v1", "customerId", fields), RestClient.create());
    }

    @ParameterizedTest
    @CsvSource({
            "rest,L\uD8001", "rest,L\uDC001", "rest,L1\uD800",
            "json,L\uD8001", "json,L\uDC001", "json,L1\uD800"})
    void anIllFormedSubjectIsRefusedAndNothingIsSent(String kind, String subject) {
        assertThatThrownBy(() -> adapter(kind).fetch(DataRequest.of("LOAN", subject)))
                .isExactlyInstanceOf(SourceCallRefusedException.class)
                .satisfies(e -> assertThat(((SourceCallRefusedException) e).code()).isEqualTo(CODE));
        assertThat(rawPaths).isEmpty();
    }

    @ParameterizedTest
    @CsvSource(ignoreLeadingAndTrailingWhitespace = false, value = {
            "rest,L\uD83D\uDE00", "rest, L\u00e9 1 ",
            "json,L\uD83D\uDE00", "json, L\u00e9 1 "})
    void aWellFormedSubjectArrivesUnchanged(String kind, String subject) {
        adapter(kind).fetch(DataRequest.of("LOAN", subject));

        assertThat(rawPaths).singleElement().satisfies(path -> assertThat(
                URLDecoder.decode(path.substring("/loans/".length()).replace("+", "%2B"), StandardCharsets.UTF_8))
                .isEqualTo(subject));
    }

    @Test
    void aRefusalByTheRestAdapterSaysNothingAboutTheSubject() {
        Logger root = (Logger) LoggerFactory.getLogger(org.slf4j.Logger.ROOT_LOGGER_NAME);
        Logger ours = (Logger) LoggerFactory.getLogger("io.github.aindriub");
        Level rootLevel = root.getLevel();
        Level ourLevel = ours.getLevel();
        ListAppender<ILoggingEvent> logs = new ListAppender<>();
        root.setLevel(Level.INFO);
        ours.setLevel(Level.TRACE);
        logs.start();
        root.addAppender(logs);
        try {
            Throwable refusal = catchThrowable(
                    () -> adapter("rest").fetch(DataRequest.of("LOAN", "subject-sentinel\uD800")));
            assertThat(refusal).isExactlyInstanceOf(SourceCallRefusedException.class).hasNoCause();
            assertThat(refusal.getMessage()).doesNotContain("subject-sentinel");
            // Controls: one line at each level the check covers, ours at TRACE and the rest at INFO.
            LoggerFactory.getLogger(RestDataSourceAdapter.class).trace("control-line");
            LoggerFactory.getLogger(RestClient.class).info("control-line-outside");
            assertThat(logs.list).extracting(ILoggingEvent::getFormattedMessage)
                    .contains("control-line", "control-line-outside");
            assertThat(logs.list).allSatisfy(event -> assertThat(event.getFormattedMessage()
                    + (event.getThrowableProxy() == null ? ""
                            : ThrowableProxyUtil.asString(event.getThrowableProxy())))
                    .doesNotContain("subject-sentinel"));
        } finally {
            root.detachAppender(logs);
            root.setLevel(rootLevel);
            ours.setLevel(ourLevel);
        }
    }

    @Test
    void refusalsByAConfiguredJsonSourceNeverOpenTheBreaker() {
        int threshold = 3;
        SourceCircuitBreaker breaker = new SourceCircuitBreaker(threshold, Duration.ofMinutes(5), Clock.systemUTC());
        SourceFanOut fanOut = new SourceFanOut(breaker, Clock.systemUTC(), SourceFanOutOptions.defaults());
        DataSourceAdapter<?> adapter = adapter("json");

        for (int i = 0; i < 3 * threshold; i++) {
            SourceOutcome outcome = fanOut.fetchAll(List.of(adapter),
                    Map.of("loans", DataRequest.of("LOAN", "L\uD8001")), RequestLimits.DEFAULT).get(0).outcome();
            assertThat(outcome.status()).isEqualTo(SourceOutcome.Status.REFUSED);
            assertThat(outcome.detail()).isEqualTo(CODE);
        }
        assertThat(rawPaths).isEmpty();
        fanOut.fetchAll(List.of(adapter), Map.of("loans", DataRequest.of("LOAN", "L-1")), RequestLimits.DEFAULT);
        assertThat(rawPaths).containsExactly("/loans/L-1");
    }
}
