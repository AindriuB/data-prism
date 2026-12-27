package io.github.aindriub.dataprism.server.operator;

import io.github.aindriub.dataprism.audit.verify.AuditChainVerifier;
import io.github.aindriub.dataprism.core.metrics.PrivacyMetrics;
import io.github.aindriub.dataprism.core.spi.DataRequest;
import io.github.aindriub.dataprism.core.spi.DataSourceAdapter;
import io.github.aindriub.dataprism.core.spi.PassThroughIdentityResolver;
import io.github.aindriub.dataprism.server.DataPrismServerApplication;
import io.github.aindriub.dataprism.spring.boot.HmacKeyReferenceResolver;
import io.modelcontextprotocol.client.McpClient;
import io.modelcontextprotocol.client.McpSyncClient;
import io.modelcontextprotocol.client.transport.HttpClientStreamableHttpTransport;
import io.modelcontextprotocol.spec.McpSchema;
import jakarta.servlet.AsyncEvent;
import jakarta.servlet.AsyncListener;
import jakarta.servlet.Filter;
import jakarta.servlet.http.HttpServletRequest;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.web.server.servlet.context.ServletWebServerApplicationContext;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.context.SmartLifecycle;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Stopping the server while a real MCP client holds its listening stream (task 362). Its own start-up, because
 * it needs a source it can hold and the file audit sink, neither of which {@link OperatorHarness} offers.
 */
@ExtendWith(OutputCaptureExtension.class)
@Timeout(120)
class StopWithConnectedClientTest {

    private static final String TOKEN = "stop-test-token";
    private static final String STILL_RUNNING = "still running after timeout";

    @TempDir
    Path tempDir;

    @Test
    void stopWithAConnectedClientIsPrompt(CapturedOutput output) throws Exception {
        try (Server server = new Server(tempDir)) {
            server.connect();

            Duration stop = server.timedClose();

            System.out.println("stop with a connected client took " + stop.toMillis() + " ms");
            assertThat(stop).isLessThan(Duration.ofSeconds(5));
            assertThat(output.getAll()).doesNotContain(STILL_RUNNING);
        }
    }

    @Test
    void theShutdownCheckpointIsWrittenAndTheChainVerifies() throws Exception {
        try (Server server = new Server(tempDir)) {
            McpSyncClient client = server.connect();
            assertThat(call(client).isError()).isNotEqualTo(Boolean.TRUE);

            server.timedClose();

            assertThat(Files.readString(server.checkpointFile)).contains("\"SHUTDOWN\"");
            assertThat(AuditChainVerifier.verify(server.auditFile, server.checkpointFile).hasBreak()).isFalse();
        }
    }

    @Test
    void aCallRunningWhenTheStopBeginsCompletesAndIsAuditedOnce(CapturedOutput output) throws Exception {
        try (Server server = new Server(tempDir)) {
            server.holdSource();
            McpSyncClient client = server.connect();
            CompletableFuture<McpSchema.CallToolResult> answer = CompletableFuture.supplyAsync(() -> call(client));
            assertThat(server.entered.await(20, TimeUnit.SECONDS)).isTrue();

            CompletableFuture<Void> closing = CompletableFuture.runAsync(server.context::close);
            assertThat(server.stopBegun.await(20, TimeUnit.SECONDS)).isTrue();
            server.letWebServerStop.countDown();
            assertThat(closing).isNotDone();
            server.release.countDown();

            McpSchema.CallToolResult result = answer.get(20, TimeUnit.SECONDS);
            assertThat(result.isError()).isNotEqualTo(Boolean.TRUE);
            assertThat(OperatorHarness.text(result)).contains("ACTIVE");
            closing.get(10, TimeUnit.SECONDS);
            assertThat(Files.readAllLines(server.auditFile).stream()
                    .filter(line -> line.contains("get_entity_context"))).hasSize(1);
            assertThat(output.getAll()).doesNotContain(STILL_RUNNING);
        }
    }

    @Test
    void aRequestArrivingAfterTheStopBeganIsRefusedAndReachesNoSource() throws Exception {
        try (Server server = new Server(tempDir)) {
            server.holdSource();
            McpSyncClient client = server.connect();
            CompletableFuture<McpSchema.CallToolResult> answer = CompletableFuture.supplyAsync(() -> call(client));
            assertThat(server.entered.await(20, TimeUnit.SECONDS)).isTrue();
            CompletableFuture<Void> closing = CompletableFuture.runAsync(server.context::close);
            // The web server is still accepting while the test's lifecycle holds it, so only the guard can refuse.
            assertThat(server.stopBegun.await(20, TimeUnit.SECONDS)).isTrue();

            HttpResponse<String> call = server.send("POST");
            assertThat(server.fetches).as("source calls").hasValue(1);
            assertThat(call.statusCode()).isEqualTo(503);
            for (String method : List.of("GET", "DELETE")) {
                assertThat(server.send(method).statusCode()).as(method).isEqualTo(503);
            }

            server.letWebServerStop.countDown();
            server.release.countDown();
            answer.get(20, TimeUnit.SECONDS);
            closing.get(20, TimeUnit.SECONDS);
        }
    }

    @Test
    void aCallThatNeverFinishesDoesNotHoldTheStopPastThePhaseTimeout() throws Exception {
        try (Server server = new Server(tempDir, "--spring.lifecycle.timeout-per-shutdown-phase=4s")) {
            server.holdSource();
            McpSyncClient client = server.connect();
            CompletableFuture.runAsync(() -> call(client));
            assertThat(server.entered.await(20, TimeUnit.SECONDS)).isTrue();
            server.letWebServerStop.countDown();

            Duration stop = server.timedClose();

            System.out.println("stop with a call that never finishes took " + stop.toMillis() + " ms");
            // One phase timeout, not one for this lifecycle and another for the web server.
            assertThat(stop).isBetween(Duration.ofMillis(3500), Duration.ofMillis(7500));
        }
    }

    private static McpSchema.CallToolResult call(McpSyncClient client) {
        return client.callTool(new McpSchema.CallToolRequest("get_entity_context",
                Map.of("entityType", "CUSTOMER", "subjectId", "C-1")));
    }

    /** The application on a real port, with the probes the tests need. */
    private static final class Server implements AutoCloseable {

        final Path auditFile;
        final Path checkpointFile;
        final CountDownLatch entered = new CountDownLatch(1);
        final CountDownLatch release = new CountDownLatch(1);
        final CountDownLatch stopBegun = new CountDownLatch(1);
        /** Holds the phase between MCP's and the web server's, so the web server keeps accepting. */
        final CountDownLatch letWebServerStop = new CountDownLatch(1);
        final AtomicInteger fetches = new AtomicInteger();
        final AtomicInteger openStreams = new AtomicInteger();
        private final CountDownLatch listening = new CountDownLatch(1);
        private volatile boolean hold;
        private volatile String sessionId;
        private final List<McpSyncClient> clients = new ArrayList<>();
        final ConfigurableApplicationContext context;
        private final int port;

        Server(Path tempDir, String... extra) {
            auditFile = tempDir.resolve("audit.log");
            checkpointFile = tempDir.resolve("checkpoints.log");
            List<String> arguments = new ArrayList<>(List.of(
                    "--server.port=0", "--server.address=127.0.0.1", "--spring.main.banner-mode=off",
                    "--spring.security.oauth2.resourceserver.jwt.issuer-uri=https://issuer.example",
                    "--spring.security.oauth2.resourceserver.jwt.audiences=data-prism-mcp",
                    "--spring.security.oauth2.resourceserver.jwt.jwk-set-uri=https://issuer.example/jwks",
                    "--dataprism.security.caller-claims.principal=sub",
                    "--dataprism.security.caller-claims.roles=roles",
                    "--dataprism.security.caller-claims.investigation=case_id",
                    "--dataprism.security-policy.case-authorisation=token-trusted",
                    "--dataprism.security-policy.client-allowlist=unrestricted",
                    "--dataprism.security-policy.purposes[0]=investigation",
                    "--dataprism.security-policy.roles.investigator[0]=GET_ENTITY_CONTEXT",
                    "--dataprism.security-policy.role-sources.investigator[0]=*",
                    "--dataprism.privacy.profile=DEFAULT", "--dataprism.privacy.scope-lifetime=8h",
                    "--dataprism.privacy.hmac-key.key-id=v1",
                    "--dataprism.privacy.hmac-key.environment-variable=test-key",
                    "--dataprism.audit.sink=hash-chained", "--dataprism.audit.writer-id=stop-test",
                    "--dataprism.audit.file-path=" + auditFile,
                    "--dataprism.audit.checkpoint.file-path=" + checkpointFile,
                    "--dataprism.metrics.sink=micrometer",
                    "--dataprism.hazelcast.topology=single-node",
                    "--dataprism.sources.customer.base-url=https://customer.example",
                    "--dataprism.sources.customer.timeout=60s",
                    // Far past every test, so a held call is cut by the stop or by nothing.
                    "--dataprism.limits.per-source-timeout=60s", "--dataprism.limits.request-timeout=60s"));
            arguments.addAll(List.of(extra));
            context = new SpringApplicationBuilder(DataPrismServerApplication.class)
                    .web(WebApplicationType.SERVLET)
                    .logStartupInfo(false)
                    .initializers(applicationContext -> {
                        var beans = applicationContext.getBeanFactory();
                        beans.registerSingleton("testIdentityResolver", new PassThroughIdentityResolver());
                        beans.registerSingleton("testCustomerAdapter", adapter());
                        beans.registerSingleton("testKeys", (HmacKeyReferenceResolver) (keyId, reference) ->
                                ("task-362-" + reference + "-" + keyId + "-test-key-material-over-32-bytes")
                                        .getBytes(StandardCharsets.UTF_8));
                        beans.registerSingleton("testMetrics", PrivacyMetrics.none());
                        beans.registerSingleton("testJwtDecoder", decoder());
                        beans.registerSingleton("testStreamProbe", streamProbe());
                        beans.registerSingleton("testStopMarker", stopMarker());
                    })
                    .run(arguments.toArray(String[]::new));
            port = ((ServletWebServerApplicationContext) context).getWebServer().getPort();
        }

        void holdSource() {
            hold = true;
        }

        /** A connected client whose listening stream the server holds open. */
        McpSyncClient connect() throws InterruptedException {
            McpSyncClient client = McpClient.sync(HttpClientStreamableHttpTransport
                            .builder("http://127.0.0.1:" + port).endpoint("/mcp")
                            .requestBuilder(HttpRequest.newBuilder().header("Authorization", "Bearer " + TOKEN))
                            .build())
                    .clientInfo(new McpSchema.Implementation("stop-test", "1.0.0"))
                    .initializationTimeout(Duration.ofSeconds(30)).requestTimeout(Duration.ofSeconds(60))
                    .build();
            clients.add(client);
            client.initialize();
            assertThat(listening.await(20, TimeUnit.SECONDS)).as("listening stream open").isTrue();
            return client;
        }

        Duration timedClose() {
            assertThat(openStreams).as("listening streams open when the stop begins").hasValue(1);
            letWebServerStop.countDown();
            long start = System.nanoTime();
            context.close();
            return Duration.ofNanos(System.nanoTime() - start);
        }

        HttpResponse<String> send(String method) throws Exception {
            HttpRequest request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + "/mcp"))
                    .timeout(Duration.ofSeconds(10))
                    .header("Authorization", "Bearer " + TOKEN)
                    .header("Content-Type", "application/json")
                    .header("Accept", "application/json, text/event-stream")
                    // The client's live session: without it the SDK refuses the call, stopping or not.
                    .header("Mcp-Session-Id", sessionId)
                    .method(method, "POST".equals(method) ? HttpRequest.BodyPublishers.ofString(
                            "{\"jsonrpc\":\"2.0\",\"id\":9,\"method\":\"tools/call\",\"params\":{\"name\":"
                                    + "\"get_entity_context\",\"arguments\":{\"entityType\":\"CUSTOMER\","
                                    + "\"subjectId\":\"C-2\"}}}") : HttpRequest.BodyPublishers.noBody())
                    .build();
            return HttpClient.newHttpClient().send(request, HttpResponse.BodyHandlers.ofString());
        }

        private DataSourceAdapter<FixtureCustomer> adapter() {
            return new DataSourceAdapter<>() {
                @Override public String sourceName() {
                    return "customer";
                }

                @Override public Class<FixtureCustomer> responseType() {
                    return FixtureCustomer.class;
                }

                @Override public FixtureCustomer fetch(DataRequest request) {
                    int fetch = fetches.incrementAndGet();
                    entered.countDown();
                    // Only the first call is held, so one let in by mistake answers and is counted.
                    if (hold && fetch == 1) {
                        try {
                            release.await(90, TimeUnit.SECONDS);
                        } catch (InterruptedException e) {
                            Thread.currentThread().interrupt();
                            throw new IllegalStateException("interrupted", e);
                        }
                    }
                    return new FixtureCustomer(request.subjectId(), "Fixture Person", "ACTIVE");
                }
            };
        }

        private static JwtDecoder decoder() {
            return token -> Jwt.withTokenValue(token).header("alg", "RS256")
                    .subject("analyst").issuer("https://issuer.example").audience(List.of("data-prism-mcp"))
                    .claim("azp", "mcp-client").claim("roles", List.of("investigator"))
                    .claim("purpose", "investigation").claim("case_id", "CASE-1")
                    .issuedAt(Instant.parse("2020-01-01T00:00:00Z"))
                    .expiresAt(Instant.parse("2100-01-01T00:00:00Z")).build();
        }

        /** Counts the listening streams the server holds: a GET that went async and has not completed. */
        private Filter streamProbe() {
            return (request, response, chain) -> {
                chain.doFilter(request, response);
                HttpServletRequest http = (HttpServletRequest) request;
                if ("GET".equals(http.getMethod()) && http.isAsyncStarted()) {
                    openStreams.incrementAndGet();
                    sessionId = http.getHeader("Mcp-Session-Id");
                    http.getAsyncContext().addListener(new AsyncListener() {
                        @Override public void onComplete(AsyncEvent event) {
                            openStreams.decrementAndGet();
                        }

                        @Override public void onTimeout(AsyncEvent event) {
                        }

                        @Override public void onError(AsyncEvent event) {
                        }

                        @Override public void onStartAsync(AsyncEvent event) {
                        }
                    });
                    listening.countDown();
                }
            };
        }

        /** Stops after the MCP streams' phase and before the web server's (DEFAULT_PHASE - 1024). */
        private SmartLifecycle stopMarker() {
            return new SmartLifecycle() {
                private volatile boolean running;

                @Override public void start() {
                    running = true;
                }

                @Override public void stop() {
                    running = false;
                }

                @Override public void stop(Runnable callback) {
                    running = false;
                    stopBegun.countDown();
                    Thread waiter = new Thread(() -> {
                        try {
                            letWebServerStop.await(60, TimeUnit.SECONDS);
                        } catch (InterruptedException e) {
                            Thread.currentThread().interrupt();
                        }
                        callback.run();
                    }, "test-stop-marker");
                    waiter.setDaemon(true);
                    waiter.start();
                }

                @Override public boolean isRunning() {
                    return running;
                }

                @Override public int getPhase() {
                    return SmartLifecycle.DEFAULT_PHASE - 768;
                }
            };
        }

        @Override
        public void close() throws IOException {
            release.countDown();
            letWebServerStop.countDown();
            context.close();
            clients.forEach(McpSyncClient::close);
        }
    }
}
