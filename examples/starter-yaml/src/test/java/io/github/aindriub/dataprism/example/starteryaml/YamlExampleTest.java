package io.github.aindriub.dataprism.example.starteryaml;

import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.RSASSASigner;
import com.nimbusds.jose.jwk.JWKSet;
import com.nimbusds.jose.jwk.RSAKey;
import com.nimbusds.jose.jwk.gen.RSAKeyGenerator;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpsConfigurator;
import com.sun.net.httpserver.HttpsServer;
import io.modelcontextprotocol.client.McpClient;
import io.modelcontextprotocol.client.McpSyncClient;
import io.modelcontextprotocol.client.transport.HttpClientStreamableHttpTransport;
import io.modelcontextprotocol.spec.McpSchema;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import javax.net.ssl.KeyManagerFactory;
import javax.net.ssl.SSLContext;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.InetSocketAddress;
import java.net.http.HttpRequest;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyStore;
import java.security.SecureRandom;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Date;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Starts the example as its own process, as an operator would: the key arrives in an environment variable and no
 * bean is replaced. One throwaway HTTPS server plays both the upstream API and the JWT issuer. Every key is
 * generated per run into a directory that is deleted afterwards. All data is invented.
 */
class YamlExampleTest {

    private static final String LOAN_ID = "LN-4471-QX";
    private static final String NAME = "Orla Testwright";
    private static final String EMAIL = "orla.testwright@example.invalid";
    private static final String NOTE = "Left at the desk by a neighbour of Testwright";

    @TempDir
    static Path dir;

    private static final List<String> requests = new CopyOnWriteArrayList<>();
    private static HttpsServer fixture;
    private static RSAKey signingKey;
    private static Path trustStore;
    private static String storePassword;

    @BeforeAll
    static void startUpstreamAndIssuer() throws Exception {
        signingKey = new RSAKeyGenerator(2048).keyID("example-test-key").algorithm(JWSAlgorithm.RS256).generate();
        storePassword = random();
        Path keyStore = dir.resolve("fixture-server.p12");
        Path certificate = dir.resolve("fixture-server.cer");
        trustStore = dir.resolve("fixture-trust.p12");
        keytool("-genkeypair", "-alias", "fixture", "-keyalg", "RSA", "-keysize", "2048", "-validity", "2",
                "-keystore", keyStore.toString(), "-dname", "CN=127.0.0.1", "-ext", "san=ip:127.0.0.1");
        keytool("-exportcert", "-alias", "fixture", "-keystore", keyStore.toString(), "-file", certificate.toString());
        keytool("-importcert", "-alias", "fixture", "-keystore", trustStore.toString(), "-file",
                certificate.toString(), "-noprompt");

        KeyStore keys = KeyStore.getInstance("PKCS12");
        try (InputStream in = Files.newInputStream(keyStore)) {
            keys.load(in, storePassword.toCharArray());
        }
        KeyManagerFactory keyManagers = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm());
        keyManagers.init(keys, storePassword.toCharArray());
        SSLContext tls = SSLContext.getInstance("TLS");
        tls.init(keyManagers.getKeyManagers(), null, null);

        fixture = HttpsServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        fixture.setHttpsConfigurator(new HttpsConfigurator(tls));
        fixture.createContext("/jwks",
                exchange -> respond(exchange, new JWKSet(signingKey.toPublicJWK()).toString()));
        fixture.createContext("/loans", exchange -> {
            requests.add(exchange.getRequestMethod() + " " + exchange.getRequestURI().getPath());
            respond(exchange, """
                    {"loanId":"%s","status":"ON_LOAN","borrower":{"name":"%s","email":"%s"},\
                    "items":[{"shelfCode":"QA-76","note":"%s"}]}"""
                    .formatted(LOAN_ID, NAME, EMAIL, NOTE));
        });
        fixture.start();
    }

    @AfterAll
    static void stopUpstreamAndIssuer() {
        fixture.stop(0);
    }

    @Test
    void getEntityContextReturnsAScrubbedAnswerOverMcp() throws Exception {
        // The example's own catalogue, with only the base-url pointed at the fixture.
        String catalogue = resource("library-sources.yaml");
        assertThat(catalogue).contains("https://library.example.invalid");
        Path edited = Files.writeString(dir.resolve("library-sources.yaml"),
                catalogue.replace("https://library.example.invalid", upstreamUrl()));
        String sourceArgument = "--dataprism.json-sources.config-location=file:" + edited;

        RunningApplication app = start(sourceArgument);
        String body;
        try {
            McpSyncClient client = client(app.port().get(90, TimeUnit.SECONDS));
            try {
                McpSchema.CallToolResult result = client.callTool(new McpSchema.CallToolRequest(
                        "get_entity_context", Map.of("entityType", "LOAN", "subjectId", LOAN_ID)));
                body = ((McpSchema.TextContent) result.content().get(0)).text();
                assertThat(result.isError()).as(body).isNotEqualTo(Boolean.TRUE);
            } finally {
                client.closeGracefully();
            }
        } finally {
            app.stop();
        }

        assertThat(requests).containsExactly("GET /loans/" + LOAN_ID);
        JsonNode sources = JsonMapper.builder().build().readTree(body).path("sources");
        assertThat(sources.size()).isEqualTo(1);
        JsonNode source = sources.values().iterator().next();
        assertThat(source.path("status").asString()).isEqualTo("ANSWERED");
        JsonNode entity = source.path("entity");
        assertThat(entity.path("status").asString()).isEqualTo("ON_LOAN");
        JsonNode borrower = entity.path("borrower");
        assertThat(borrower.path("name").asString()).isNotBlank().isNotEqualTo(NAME);
        assertThat(borrower.path("email").asString()).isEqualTo("[REDACTED]");
        assertThat(entity.path("items").get(0).path("shelfCode").asString()).isEqualTo("QA-76");
        assertThat(entity.path("items").get(0).path("note").asString()).isEqualTo("[REDACTED]");
        try {
            assertThat(body).doesNotContain(LOAN_ID, NAME, EMAIL, NOTE);
            // Only the audit event names the caller, so this shows the capture is live before an absence counts.
            assertThat(app.log()).contains("principal=example-librarian client=example-client")
                    .doesNotContain(LOAN_ID, NAME, EMAIL, NOTE);
        } catch (AssertionError e) {
            preserve(app.log());
            throw e;
        }
    }

    @Test
    void startupIsRefusedWithoutTheHmacKeyReference() throws Exception {
        String configuration = resource("application.yaml");
        String withoutKeyId = configuration.replaceAll("(?m)^ *key-id:.*\\R", "");
        assertThat(withoutKeyId).isNotEqualTo(configuration);
        Path edited = Files.writeString(dir.resolve("application.yaml"), withoutKeyId);

        RunningApplication app = start("--spring.config.location=file:" + edited);
        try {
            assertThat(app.process().waitFor(90, TimeUnit.SECONDS)).isTrue();
        } finally {
            app.stop();
        }

        assertThat(app.process().exitValue()).isNotZero();
        assertThat(app.log()).contains(
                "dataprism.privacy.hmac-key.key-id",
                "{key-id: privacy1, environment-variable: DATAPRISM_HMAC_KEY}",
                "https://aindriub.github.io/data-prism/configuration/#missing_hmac_key_reference");
    }

    /** A failed leak scan keeps what it read, in {@code logs/} at the repository root (docs/conventions.md). */
    private static void preserve(String log) throws IOException {
        Path root = Path.of("").toAbsolutePath();
        while (root.getParent() != null && !Files.exists(root.resolve(".git"))) {
            root = root.getParent();
        }
        Path logs = Files.createDirectories(root.resolve("logs"));
        Files.writeString(logs.resolve("example-yaml-" + System.currentTimeMillis() + ".log"), log);
    }

    private static RunningApplication start(String... arguments) throws IOException {
        List<String> command = new ArrayList<>(List.of(
                Path.of(System.getProperty("java.home"), "bin", "java").toString(),
                "-Xmx384m",
                "-Djavax.net.ssl.trustStore=" + trustStore,
                "-Djavax.net.ssl.trustStorePassword=" + storePassword,
                "-cp", System.getProperty("java.class.path"),
                YamlExampleApplication.class.getName(),
                "--server.port=0",
                "--spring.security.oauth2.resourceserver.jwt.jwk-set-uri=" + upstreamUrl() + "/jwks"));
        command.addAll(List.of(arguments));
        ProcessBuilder builder = new ProcessBuilder(command).redirectErrorStream(true);
        builder.environment().put("DATAPRISM_EXAMPLE_HMAC_KEY", random());
        Process process = builder.start();

        StringBuffer log = new StringBuffer();
        CompletableFuture<Integer> port = new CompletableFuture<>();
        Pattern listening = Pattern.compile("Tomcat started on port (\\d+)");
        Thread drain = new Thread(() -> {
            try (BufferedReader lines = new BufferedReader(
                    new InputStreamReader(process.getInputStream(), StandardCharsets.UTF_8))) {
                for (String line = lines.readLine(); line != null; line = lines.readLine()) {
                    log.append(line).append('\n');
                    Matcher matcher = listening.matcher(line);
                    if (matcher.find()) {
                        port.complete(Integer.valueOf(matcher.group(1)));
                    }
                }
            } catch (IOException ignored) {
                // The process was stopped.
            }
            port.completeExceptionally(new AssertionError("the application did not start:\n" + log));
        });
        drain.start();
        return new RunningApplication(process, port, drain, log);
    }

    private record RunningApplication(Process process, CompletableFuture<Integer> port, Thread drain,
                                      StringBuffer output) {

        void stop() throws InterruptedException {
            process.destroy();
            if (!process.waitFor(30, TimeUnit.SECONDS)) {
                process.destroyForcibly();
            }
            drain.join(30_000);
        }

        String log() {
            return output.toString();
        }
    }

    private static McpSyncClient client(int port) throws Exception {
        McpSyncClient client = McpClient.sync(HttpClientStreamableHttpTransport
                        .builder("http://localhost:" + port)
                        .endpoint("/mcp")
                        .requestBuilder(HttpRequest.newBuilder().header("Authorization", "Bearer " + token()))
                        .build())
                .clientInfo(new McpSchema.Implementation("example-test", "1.0.0"))
                .build();
        client.initialize();
        return client;
    }

    private static String token() throws Exception {
        SignedJWT jwt = new SignedJWT(
                new JWSHeader.Builder(JWSAlgorithm.RS256).keyID(signingKey.getKeyID()).build(),
                new JWTClaimsSet.Builder()
                        .subject("example-librarian")
                        .claim("azp", "example-client")
                        .claim("roles", List.of("librarian"))
                        .claim("purpose", "loan-enquiry")
                        .claim("case_id", "CASE-1")
                        .issuer("https://issuer.example.invalid")
                        .audience("data-prism-mcp")
                        .expirationTime(Date.from(Instant.now().plusSeconds(600)))
                        .build());
        jwt.sign(new RSASSASigner(signingKey));
        return jwt.serialize();
    }

    private static String upstreamUrl() {
        return "https://127.0.0.1:" + fixture.getAddress().getPort();
    }

    private static void respond(HttpExchange exchange, String json) throws IOException {
        byte[] body = json.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().add("Content-Type", "application/json");
        exchange.sendResponseHeaders(200, body.length);
        try (var out = exchange.getResponseBody()) {
            out.write(body);
        }
    }

    private static String resource(String name) throws IOException {
        try (InputStream in = YamlExampleTest.class.getResourceAsStream("/" + name)) {
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
    }

    private static String random() {
        byte[] bytes = new byte[32];
        new SecureRandom().nextBytes(bytes);
        return Base64.getEncoder().encodeToString(bytes);
    }

    private static void keytool(String... arguments) throws Exception {
        List<String> command = new ArrayList<>(List.of(
                Path.of(System.getProperty("java.home"), "bin", "keytool").toString()));
        command.addAll(List.of(arguments));
        command.addAll(List.of("-storetype", "PKCS12", "-storepass", storePassword));
        Process process = new ProcessBuilder(command).redirectErrorStream(true).start();
        String output = new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
        assertThat(process.waitFor()).as(output).isZero();
    }
}
