package io.github.aindriub.dataprism.connectors.rest.recordroute;

import com.sun.net.httpserver.HttpServer;
import io.github.aindriub.dataprism.annotations.DataPrismSource;
import io.github.aindriub.dataprism.annotations.InternalIdentifier;
import io.github.aindriub.dataprism.annotations.LlmExposedModel;
import io.github.aindriub.dataprism.annotations.NonSensitive;
import io.github.aindriub.dataprism.connectors.rest.declared.DeclaredSourcesInitializer;
import io.github.aindriub.dataprism.core.spi.DataRequest;
import io.github.aindriub.dataprism.core.spi.DataSourceAdapter;
import io.github.aindriub.dataprism.core.spi.SourceCallRefusedException;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurationPackage;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Configuration;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** The record route, booted as an application boots it, through the shared REST adapter. */
class RecordRouteDotSegmentTest {

    @Configuration
    @AutoConfigurationPackage
    public static class App {

        @DataPrismSource(name = "loans", path = "/loans/{subject}/history")
        @LlmExposedModel
        public record Loan(@InternalIdentifier String loanId, @NonSensitive(reason = "state") String status) {
        }
    }

    private HttpServer server;
    private final List<String> rawPaths = new CopyOnWriteArrayList<>();

    @BeforeEach
    void start() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            rawPaths.add(exchange.getRequestURI().getRawPath());
            byte[] body = "{\"loanId\":\"L-1\",\"status\":\"ACTIVE\"}".getBytes(StandardCharsets.UTF_8);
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

    @Test
    @DisplayName("the record route refuses subject .. and sends nothing")
    void refusesDotSegment() {
        new ApplicationContextRunner()
                .withInitializer(new DeclaredSourcesInitializer())
                .withUserConfiguration(App.class)
                .withPropertyValues("dataprism.transport.fixture-development=true",
                        "dataprism.sources.loans.base-url=http://127.0.0.1:" + server.getAddress().getPort() + "/api",
                        "dataprism.sources.loans.timeout=2s")
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    DataSourceAdapter<?> adapter = context.getBeansOfType(DataSourceAdapter.class)
                            .values().iterator().next();
                    assertThatThrownBy(() -> adapter.fetch(DataRequest.of("LOAN", "..")))
                            .isInstanceOf(SourceCallRefusedException.class)
                            .hasMessageStartingWith("SOURCE_PATH_NOT_ALLOWED: ");
                    assertThat(rawPaths).isEmpty();
                });
    }

    @Test
    @DisplayName("the record route serves L-1")
    void servesLoan() {
        new ApplicationContextRunner()
                .withInitializer(new DeclaredSourcesInitializer())
                .withUserConfiguration(App.class)
                .withPropertyValues("dataprism.transport.fixture-development=true",
                        "dataprism.sources.loans.base-url=http://127.0.0.1:" + server.getAddress().getPort() + "/api",
                        "dataprism.sources.loans.timeout=2s")
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    DataSourceAdapter<?> adapter = context.getBeansOfType(DataSourceAdapter.class)
                            .values().iterator().next();
                    assertThat(adapter.fetch(DataRequest.of("LOAN", "L-1"))).isNotNull();
                    assertThat(rawPaths).containsExactly("/api/loans/L-1/history");
                });
    }
}
