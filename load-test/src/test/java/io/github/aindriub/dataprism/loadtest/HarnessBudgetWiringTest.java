package io.github.aindriub.dataprism.loadtest;

import com.sun.net.httpserver.HttpServer;
import io.github.aindriub.dataprism.loadtest.resolver.HarnessKeyResolver;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import javax.net.ssl.SSLContext;
import javax.net.ssl.TrustManagerFactory;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.security.KeyStore;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Every call that feeds the budget ledger, through a whole run: a loopback MCP server reads the harness's own
 * source for each call it answers, and refuses a subject after {@value #BUDGET} reads.
 */
@Timeout(120)
class HarnessBudgetWiringTest {

    private static final int BUDGET = 2;

    private static String field(String request, String pattern) {
        Matcher m = Pattern.compile(pattern).matcher(request);
        return m.find() ? m.group(1) : "0";
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void theRunsBudgetBlockHasWhatTheSourcesServedAndWhatWasRefused(boolean mixed, @TempDir Path dir)
            throws Exception {
        // Three calls of one warm-up subject and three of one measured subject: two answered, one refused, each.
        Scenario scenario = new Scenario("t", 1, new Scenario.Latency(0, 0),
                new Scenario.Load(1, 3, 3, 0, 0, 30, 1),
                new Scenario.Limits(1, null, null, null, null, BUDGET), 1, 0, null,
                mixed ? new Scenario.Mix(1, 0, 0, 0, 0, 0) : null, null);
        List<SourceDefinition> definitions = SourceGenerator.generate(scenario);
        try (TokenIssuer issuer = new TokenIssuer(dir);
             LoadTestMain.Harness harness = new LoadTestMain.Harness(scenario, definitions, issuer);
             HttpClient client = HttpClient.newBuilder().sslContext(trusting(issuer)).build()) {
            CredentialRotation credentials = new CredentialRotation((lifetime, caseId) -> "token",
                    Duration.ofHours(12), Duration.ofHours(8), System::nanoTime);

            BudgetLedger.Report budget = run(scenario, harness, client, credentials, () -> { });

            assertThat(budget.mostReadsOneSubjectInOneScope()).isEqualTo(2);
            assertThat(budget.mostReadsOneScope()).isEqualTo(4);
            assertThat(budget.budgetRefusals()).isEqualTo(2);
            assertThat(budget.budgetRefusalsNotJudged()).isZero();
            assertThat(budget.refusedTooEarly().subjects()).isEmpty();
            assertThat(budget.tooLateNotJudged().subjects()).isEmpty();
        }
    }

    @Test
    void theResolversCallsReachTheRunsLedgerAndAreNotSourceReads(@TempDir Path dir) throws Exception {
        Scenario scenario = new Scenario("t", 1, new Scenario.Latency(0, 0),
                new Scenario.Load(1, 1, 0, 0, 0, 30, 1),
                new Scenario.Limits(1, null, null, null, null, BUDGET), 1, 0, null, null, null);
        try (TokenIssuer issuer = new TokenIssuer(dir);
             LoadTestMain.Harness harness = new LoadTestMain.Harness(scenario, SourceGenerator.generate(scenario),
                     issuer);
             HttpClient client = HttpClient.newBuilder().sslContext(trusting(issuer)).build()) {
            new HarnessKeyResolver(harness.sources().resolvedUrl(), client).resolve("a", null, 1);

            BudgetLedger.Report budget = harness.budget();

            assertThat(budget.resolverCalls()).isEqualTo(1);
            assertThat(budget.mostReadsOneScope()).isZero();
        }
    }

    @Test
    void readsAfterARotationCountInTheNewScope(@TempDir Path dir) throws Exception {
        // Warm-up: three calls in scope 1. Measured: three in scope 1, then three in scope 2.
        Scenario scenario = new Scenario("t", 1, new Scenario.Latency(0, 0),
                new Scenario.Load(1, 6, 3, 0, 0, 30, 1),
                new Scenario.Limits(1, null, null, null, null, BUDGET), 1, 0, null, null, null);
        AtomicLong clock = new AtomicLong();
        AtomicInteger calls = new AtomicInteger();
        try (TokenIssuer issuer = new TokenIssuer(dir);
             LoadTestMain.Harness harness = new LoadTestMain.Harness(scenario, SourceGenerator.generate(scenario),
                     issuer);
             HttpClient client = HttpClient.newBuilder().sslContext(trusting(issuer)).build()) {
            CredentialRotation credentials = new CredentialRotation((lifetime, caseId) -> caseId,
                    Duration.ofHours(12), Duration.ofHours(8), clock::get);

            BudgetLedger.Report budget = run(scenario, harness, client, credentials, () -> {
                if (calls.incrementAndGet() == 6) {
                    clock.set(Duration.ofHours(6).toNanos());
                }
            });

            assertThat(credentials.scopeNumber()).isEqualTo(2);
            assertThat(budget.mostReadsOneSubjectInOneScope()).isEqualTo(2);
            assertThat(budget.budgetRefusals()).isEqualTo(3);
            assertThat(budget.refusedTooLate().subjects()).isEmpty();
        }
    }

    /** A whole run against a loopback MCP server that counts each token's reads and refuses past the budget. */
    private static BudgetLedger.Report run(Scenario scenario, LoadTestMain.Harness harness, HttpClient client,
                                           CredentialRotation credentials, Runnable onToolCall) throws Exception {
        Map<String, Integer> reads = new ConcurrentHashMap<>();
        String source = harness.sources().baseUrl() + "/" + SourceGenerator.generate(scenario).get(0).name()
                + "/parcels/";
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/mcp", exchange -> {
            try (exchange) {
                String request = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
                String id = field(request, "\"id\"\\s*:\\s*(\"[^\"]*\"|\\d+)");
                String result = null;
                if (request.contains("\"initialize\"")) {
                    result = "{\"protocolVersion\":\""
                            + field(request, "\"protocolVersion\"\\s*:\\s*\"([^\"]*)\"")
                            + "\",\"capabilities\":{\"tools\":{}},"
                            + "\"serverInfo\":{\"name\":\"fake\",\"version\":\"1\"}}";
                } else if (request.contains("tools/call")) {
                    String subject = field(request, "\"subjectId\"\\s*:\\s*\"([^\"]*)\"");
                    onToolCall.run();
                    String token = exchange.getRequestHeaders().getFirst("Authorization");
                    boolean refuse = reads.merge(token + subject, 1, Integer::sum) > BUDGET;
                    if (!refuse) {
                        get(client, source + subject);
                    }
                    result = "{\"content\":[{\"type\":\"text\",\"text\":\""
                            + (refuse ? "SCOPE_READ_BUDGET"
                                    : "{\\\"sources\\\":{\\\"a\\\":{\\\"status\\\":\\\"ANSWERED\\\"}}}")
                            + "\"}],\"isError\":" + refuse + "}";
                }
                if (result == null) {
                    exchange.sendResponseHeaders(202, -1);
                    return;
                }
                byte[] body = ("{\"jsonrpc\":\"2.0\",\"id\":" + id + ",\"result\":" + result + "}")
                        .getBytes(StandardCharsets.UTF_8);
                exchange.getResponseHeaders().add("Content-Type", "application/json");
                exchange.sendResponseHeaders(200, body.length);
                exchange.getResponseBody().write(body);
            }
        });
        server.start();
        try {
            return harness.driver("http://127.0.0.1:" + server.getAddress().getPort(), credentials, () -> null,
                    () -> ServerJvmProbe.Reading.NONE).run().budget();
        } finally {
            server.stop(0);
        }
    }

    private static void get(HttpClient client, String url) throws IOException {
        try {
            client.send(HttpRequest.newBuilder(URI.create(url)).build(), HttpResponse.BodyHandlers.discarding());
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
        }
    }

    private static SSLContext trusting(TokenIssuer issuer) throws Exception {
        KeyStore trust = KeyStore.getInstance(issuer.trustStore().toFile(), issuer.trustStorePassword().toCharArray());
        TrustManagerFactory factory = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm());
        factory.init(trust);
        SSLContext context = SSLContext.getInstance("TLS");
        context.init(null, factory.getTrustManagers(), null);
        return context;
    }
}
