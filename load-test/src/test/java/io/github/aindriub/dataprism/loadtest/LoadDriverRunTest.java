package io.github.aindriub.dataprism.loadtest;

import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicLong;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.assertj.core.api.Assertions.assertThat;

/** A whole {@link LoadDriver#run} against a loopback MCP server, with a scope rotation in the middle. */
@Timeout(120)
class LoadDriverRunTest {

    private static String field(String request, String pattern) {
        Matcher m = Pattern.compile(pattern).matcher(request);
        return m.find() ? m.group(1) : "0";
    }

    @Test
    void theRunSendsTheNewScopesTokenAndSamplesWhatIsInFlight() throws Exception {
        AtomicLong clock = new AtomicLong();
        List<String> tokens = new CopyOnWriteArrayList<>();
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/mcp", exchange -> {
            try (exchange) {
                String request = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
                String id = field(request, "\"id\"\\s*:\\s*(\"[^\"]*\"|\\d+)");
                String result = null;
                if (request.contains("\"initialize\"")) {
                    result = "{\"protocolVersion\":\"" + field(request, "\"protocolVersion\"\\s*:\\s*\"([^\"]*)\"")
                            + "\",\"capabilities\":{\"tools\":{}},\"serverInfo\":{\"name\":\"fake\",\"version\":\"1\"}}";
                } else if (request.contains("tools/call")) {
                    tokens.add(exchange.getRequestHeaders().getFirst("Authorization"));
                    if (tokens.size() == 1) {
                        clock.set(Duration.ofHours(7).toNanos());
                    } else {
                        sleep(Duration.ofMillis(1500));
                    }
                    result = "{\"content\":[{\"type\":\"text\",\"text\":\"{}\"}],\"isError\":false}";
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
            CredentialRotation credentials = new CredentialRotation((lifetime, caseId) -> "token-" + caseId,
                    Duration.ofHours(12), Duration.ofHours(8), clock::get);
            Scenario scenario = new Scenario("t", 3, null, new Scenario.Load(1, 2, 0, 0, 0, 30, 0, 1), null, 1, 0,
                    null);

            LoadDriver.Run run = new LoadDriver("http://127.0.0.1:" + server.getAddress().getPort(), credentials,
                    scenario).run();

            assertThat(tokens).containsExactly("Bearer token-" + TokenIssuer.CASE_ID_PREFIX + 1,
                    "Bearer token-" + TokenIssuer.CASE_ID_PREFIX + 2);
            assertThat(run.intervals()).anySatisfy(row -> {
                assertThat(row.inFlight()).isEqualTo(Map.of("entityContext", 1));
                assertThat(row.scope()).isEqualTo(2);
            });
        } finally {
            server.stop(0);
        }
    }

    private static void sleep(Duration duration) {
        try {
            Thread.sleep(duration);
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
        }
    }
}
