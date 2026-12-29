package io.github.aindriub.dataprism.connectors.rest;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.sun.net.httpserver.HttpServer;
import io.github.aindriub.dataprism.core.model.FieldMetadata;
import io.github.aindriub.dataprism.core.spi.DataRequest;
import io.github.aindriub.dataprism.core.spi.SourceCallRefusedException;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.slf4j.LoggerFactory;
import org.springframework.web.client.RestClient;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** A subject that is a dot segment is refused before anything is sent. */
class RestDataSourceAdapterDotSegmentTest {

    private static final String HISTORY = "/loans/{subject}/history";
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

    private URI base(String path) {
        return URI.create("http://127.0.0.1:" + server.getAddress().getPort() + path);
    }

    private RestDataSourceAdapter<String> adapter(String basePath, String template) {
        return new RestDataSourceAdapter<>(new RestSource("loans", base(basePath), template, Duration.ofSeconds(2)),
                RestClient.create(), String.class);
    }

    private ConfiguredJsonDataSourceAdapter jsonAdapter() {
        RestSource transport = new RestSource("loans", base("/api"), HISTORY, Duration.ofSeconds(2));
        Map<String, FieldMetadata> fields = Map.of("customerId",
                new FieldMetadata("customerId", true, FieldMetadata.SELF, List.of(),
                        io.github.aindriub.dataprism.annotations.PrivacyNamespace.NONE, null, "", null,
                        String.class, null));
        return new ConfiguredJsonDataSourceAdapter(
                new ConfiguredJsonSource(transport, "customer-v1", "customerId", fields), RestClient.create());
    }

    @ParameterizedTest(name = "{0} under {1} with base path \"{2}\" is refused")
    @CsvSource({
            ".,/loans/{subject}/history,/api", "..,/loans/{subject}/history,/api",
            ".,/loans/{subject},/api", "..,/loans/{subject},/api",
            "..,/{subject},"})
    void refusesADotSegmentSubject(String subject, String template, String basePath) {
        assertThatThrownBy(() -> adapter(basePath == null ? "" : basePath, template)
                .fetch(DataRequest.of("LOAN", subject)))
                .isInstanceOf(SourceCallRefusedException.class)
                .hasMessageStartingWith("SOURCE_PATH_NOT_ALLOWED: ");
        assertThat(rawPaths).isEmpty();
    }

    @ParameterizedTest(name = "{0} is one encoded segment")
    @ValueSource(strings = {"...", ".hidden", "a.b", "%2E%2E", "../../admin"})
    void servesAnythingElseAsOneSegment(String subject) {
        adapter("/api", HISTORY).fetch(DataRequest.of("LOAN", subject));

        assertThat(rawPaths).hasSize(1);
        String path = rawPaths.get(0);
        assertThat(path).startsWith("/api/loans/").endsWith("/history");
        String middle = path.substring("/api/loans/".length(), path.length() - "/history".length());
        assertThat(middle).isNotEmpty().doesNotContain("/");
    }

    @Test
    @DisplayName("a refusal names the source only and nothing is logged with the path")
    void refusalLeaksNothing() {
        Logger logger = (Logger) LoggerFactory.getLogger(RestDataSourceAdapter.class);
        ListAppender<ILoggingEvent> logs = new ListAppender<>();
        logs.start();
        logger.addAppender(logs);
        Level before = logger.getLevel();
        logger.setLevel(Level.TRACE);
        try {
            assertThatThrownBy(() -> adapter("/api", HISTORY).fetch(DataRequest.of("LOAN", "..")))
                    .isInstanceOf(SourceCallRefusedException.class)
                    .hasMessageContaining("loans")
                    .message().doesNotContain("history", "127.0.0.1", "/api", "/loans/", "..");
            logger.trace("control-line");
            assertThat(logs.list).extracting(ILoggingEvent::getFormattedMessage).contains("control-line");
            assertThat(logs.list).allSatisfy(event -> assertThat(event.getFormattedMessage())
                    .doesNotContain("history", "/loans/", ".."));
        } finally {
            logger.detachAppender(logs);
            logger.setLevel(before);
        }
    }

    @Test
    @DisplayName("a configured JSON source refuses .. and sends nothing")
    void configuredJsonSourceRefuses() {
        assertThatThrownBy(() -> jsonAdapter().fetch(DataRequest.of("LOAN", "..")))
                .isInstanceOf(SourceCallRefusedException.class)
                .hasMessageStartingWith("SOURCE_PATH_NOT_ALLOWED: ");
        assertThat(rawPaths).isEmpty();
    }

    @Test
    @DisplayName("a configured JSON source serves L-1")
    void configuredJsonSourceServes() {
        assertThat(jsonAdapter().fetch(DataRequest.of("LOAN", "L-1"))).isNotNull();
        assertThat(rawPaths).containsExactly("/api/loans/L-1/history");
    }
}
