package io.github.aindriub.dataprism.example.http;

import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.RSASSASigner;
import com.nimbusds.jose.jwk.RSAKey;
import com.nimbusds.jose.jwk.gen.RSAKeyGenerator;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import com.sun.net.httpserver.HttpsConfigurator;
import com.sun.net.httpserver.HttpsServer;
import io.github.aindriub.dataprism.audit.AuditEvent;
import io.github.aindriub.dataprism.audit.AuditSink;
import io.github.aindriub.dataprism.spring.boot.HmacKeyReferenceResolver;
import io.modelcontextprotocol.client.McpClient;
import io.modelcontextprotocol.client.McpSyncClient;
import io.modelcontextprotocol.client.transport.HttpClientStreamableHttpTransport;
import io.modelcontextprotocol.spec.McpSchema;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.web.server.servlet.context.ServletWebServerApplicationContext;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;

import java.net.InetSocketAddress;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyStore;
import java.security.interfaces.RSAPublicKey;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import javax.net.ssl.KeyManagerFactory;
import javax.net.ssl.SSLContext;
import javax.net.ssl.TrustManagerFactory;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * A refusal of a configured JSON source reaches a caller who sees aliases without the source's name, over the real
 * HTTP transport, and the audit entry still names it (task 402). The caller's role grants one source only, so it is
 * the only source asked and its refusal is the answer. The TLS upstream is the one of
 * {@link ConfiguredJsonNestedHttpTest}.
 */
class SourceNameInRefusalHttpTest {

    private static final String SOURCE = "parcel-ledger-api";
    private static final String ISSUER = "data-prism-example";
    private static final String AUDIENCE = "data-prism-mcp";

    /** As in {@link ConfiguredJsonNestedHttpTest}: a throwaway key pair, named by the module POM's variable. */
    private static final String STORE_PASSWORD = "dp-test-only-not-a-real-secret";
    private static final String TLS_PASSWORD_ENV = "TASK61_TLS_PASSWORD";

    @TempDir
    static Path tempDir;

    private static HttpsServer upstreamServer;
    private static RSAKey signingKey;
    private static ConfigurableApplicationContext context;
    private static int port;
    private static Path clientKeyStore;
    private static Path clientTrustStore;

    private static final Map<String, String> UPSTREAM_BODIES = new ConcurrentHashMap<>();
    private static final List<AuditEvent> AUDIT = new CopyOnWriteArrayList<>();

    @BeforeAll
    static void startFixturesAndApplication() throws Exception {
        assertThat(System.getenv(TLS_PASSWORD_ENV)).isEqualTo(STORE_PASSWORD);
        // See McpHttpEndToEndTest for why this is forced before Tomcat's webapp classloader exists.
        reactor.core.scheduler.Schedulers.boundedElastic().schedule(() -> { });
        clientKeyStore = tempDir.resolve("upstream-client-keystore.p12");
        clientTrustStore = tempDir.resolve("upstream-client-truststore.p12");
        startUpstreamFixture(clientKeyStore, clientTrustStore);
        signingKey = new RSAKeyGenerator(2048).keyID("test-signing-key-task-402").algorithm(JWSAlgorithm.RS256)
                .generate();
        context = start(writeSourceConfig("sources.yaml", ""));
        port = ((ServletWebServerApplicationContext) context).getWebServer().getPort();
    }

    @AfterAll
    static void stopFixturesAndApplication() {
        context.close();
        upstreamServer.stop(0);
    }

    private static ConfigurableApplicationContext start(Path config) throws Exception {
        // Distinct material per reference: the link key may not share bytes with the pseudonymisation key.
        HmacKeyReferenceResolver testKeys = (keyId, reference) ->
                ("task-402-test-only-key-material-for-" + reference + "-0123456789").getBytes(StandardCharsets.UTF_8);
        JwtDecoder testDecoder = NimbusJwtDecoder.withPublicKey((RSAPublicKey) signingKey.toRSAPublicKey()).build();
        AuditSink recording = AUDIT::add;
        System.setProperty("dataprism.json-sources.config-location", "file:" + config);
        try {
            return new SpringApplicationBuilder(ResourceServerApplication.class)
                    .web(WebApplicationType.SERVLET)
                    .initializers(applicationContext -> {
                        applicationContext.getBeanFactory().registerSingleton("testKeys", testKeys);
                        applicationContext.getBeanFactory().registerSingleton("testJwtDecoder", testDecoder);
                        applicationContext.getBeanFactory().registerSingleton("testAuditSink", recording);
                    })
                    .run("--server.port=0",
                            "--dataprism.security-policy.roles.investigator[0]=GET_ENTITY_CONTEXT",
                            "--dataprism.security-policy.roles.investigator[1]=LIST_SOURCES",
                            "--dataprism.security-policy.roles.investigator[2]=FOLLOW",
                            "--dataprism.security-policy.role-sources.investigator[0]=" + SOURCE,
                            "--dataprism.links.enabled=true", "--dataprism.links.key-id=link1",
                            "--dataprism.links.keys.link1.environment-variable=LINK_REF");
        } finally {
            System.clearProperty("dataprism.json-sources.config-location");
        }
    }

    /**
     * A real TLS upstream, key pair generated fresh for this run -- see
     * {@code MutualTlsRestClientsHttpsTest} (data-prism-connectors-rest) for
     * the same pattern. The server never demands a client certificate
     * ({@code needClientAuth} defaults to {@code false}), so only its own
     * key pair is generated; {@code clientKeyStore}/{@code clientTrustStore}
     * are populated with a throwaway client key pair and the server's own
     * certificate respectively, since {@link
     * io.github.aindriub.dataprism.connectors.rest.TlsSettings}'s compact
     * constructor requires both regardless of whether the server end ever
     * validates the client's certificate.
     */
    private static void startUpstreamFixture(Path clientKeyStore, Path clientTrustStore) throws Exception {
        Path serverKeyStore = tempDir.resolve("upstream-server-keystore.p12");
        Path serverCert = tempDir.resolve("upstream-server.cer");
        Path clientCert = tempDir.resolve("upstream-client.cer");

        keytool("-genkeypair", "-alias", "upstream-server", "-keyalg", "RSA", "-keysize", "2048",
                "-validity", "2", "-keystore", serverKeyStore.toString(), "-storetype", "PKCS12",
                "-storepass", STORE_PASSWORD, "-keypass", STORE_PASSWORD,
                "-dname", "CN=127.0.0.1", "-ext", "san=ip:127.0.0.1");
        keytool("-exportcert", "-alias", "upstream-server", "-keystore", serverKeyStore.toString(),
                "-storetype", "PKCS12", "-storepass", STORE_PASSWORD, "-file", serverCert.toString());

        keytool("-genkeypair", "-alias", "upstream-client", "-keyalg", "RSA", "-keysize", "2048",
                "-validity", "2", "-keystore", clientKeyStore.toString(), "-storetype", "PKCS12",
                "-storepass", STORE_PASSWORD, "-keypass", STORE_PASSWORD,
                "-dname", "CN=source-name-refusal-test-client");
        keytool("-exportcert", "-alias", "upstream-client", "-keystore", clientKeyStore.toString(),
                "-storetype", "PKCS12", "-storepass", STORE_PASSWORD, "-file", clientCert.toString());

        keytool("-importcert", "-alias", "upstream-server", "-file", serverCert.toString(),
                "-keystore", clientTrustStore.toString(), "-storetype", "PKCS12",
                "-storepass", STORE_PASSWORD, "-noprompt");

        SSLContext serverContext = SSLContext.getInstance("TLS");
        KeyManagerFactory keyManagers = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm());
        KeyStore serverKeys = KeyStore.getInstance("PKCS12");
        try (var input = Files.newInputStream(serverKeyStore)) {
            serverKeys.load(input, STORE_PASSWORD.toCharArray());
        }
        keyManagers.init(serverKeys, STORE_PASSWORD.toCharArray());
        serverContext.init(keyManagers.getKeyManagers(), null, null);

        upstreamServer = HttpsServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        upstreamServer.setHttpsConfigurator(new HttpsConfigurator(serverContext));
        upstreamServer.createContext("/ledger", exchange -> {
            String requestPath = exchange.getRequestURI().getPath();
            String subject = requestPath.substring(requestPath.lastIndexOf('/') + 1);
            String responseBody = UPSTREAM_BODIES.get(subject);
            byte[] body = (responseBody == null ? "{}" : responseBody).getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, body.length);
            try (var out = exchange.getResponseBody()) {
                out.write(body);
            }
        });
        upstreamServer.start();
    }

    /** One source with a subject below the root, so that the connector reserves a key; {@code extra} adds more. */
    private static Path writeSourceConfig(String file, String extra) throws Exception {
        String yaml = """
                json-sources:
                  %s:
                    base-url: https://127.0.0.1:%d
                    path: /ledger/{subject}
                    timeout: PT2S
                    model-version: ledger-v1
                    subject-json-path: $.party.id
                    fields:
                      $.party.id:
                        identifier: true
                      $.party.name:
                        classifications: [PII]
                        namespace: PERSON_NAME
                        action: SYNTHESIZE
                      $.address.ssn:
                        classifications: [PII]
                        namespace: PERSON_IDENTITY
                        action: SYNTHESIZE
                      $.note:
                        nonSensitive: "a remark, reviewed as inert"
                      $.scans[*].code:
                        nonSensitive: "a scan code, reviewed as inert"
                %stls:
                  key-store: %s
                  key-store-password-env: %s
                  trust-store: %s
                  trust-store-password-env: %s
                  store-type: PKCS12
                """.formatted(SOURCE, upstreamServer.getAddress().getPort(), extra, clientKeyStore,
                TLS_PASSWORD_ENV, clientTrustStore, TLS_PASSWORD_ENV);
        Path config = tempDir.resolve(file);
        Files.writeString(config, yaml);
        return config;
    }

    private static void keytool(String... arguments) throws Exception {
        List<String> command = new ArrayList<>();
        command.add(Path.of(System.getProperty("java.home"), "bin", "keytool").toString());
        command.addAll(List.of(arguments));
        Process process = new ProcessBuilder(command).redirectErrorStream(true).start();
        String output = new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
        boolean finished = process.waitFor(30, TimeUnit.SECONDS);
        if (!finished || process.exitValue() != 0) {
            throw new IllegalStateException("keytool failed: " + output);
        }
    }

    private static McpSyncClient client() throws Exception {
        JWTClaimsSet claims = new JWTClaimsSet.Builder().subject("principal-task-402")
                .claim("azp", "client-task-402").claim("roles", List.of("investigator"))
                .claim("purpose", "investigation").claim("case_id", "CASE-TASK-402")
                .issuer(ISSUER).audience(AUDIENCE)
                .expirationTime(Date.from(Instant.now().plus(10, ChronoUnit.MINUTES))).build();
        SignedJWT jwt = new SignedJWT(
                new JWSHeader.Builder(JWSAlgorithm.RS256).keyID(signingKey.getKeyID()).build(), claims);
        jwt.sign(new RSASSASigner(signingKey));
        // An explicit SSLContext: see ConfiguredJsonNestedHttpTest for why.
        TrustManagerFactory trustManagers = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm());
        trustManagers.init((KeyStore) null);
        SSLContext explicitDefault = SSLContext.getInstance("TLS");
        explicitDefault.init(null, trustManagers.getTrustManagers(), null);
        McpSyncClient client = McpClient.sync(HttpClientStreamableHttpTransport
                        .builder("http://localhost:" + port).endpoint("/mcp")
                        .clientBuilder(HttpClient.newBuilder().sslContext(explicitDefault))
                        .requestBuilder(HttpRequest.newBuilder().header("Authorization", "Bearer " + jwt.serialize()))
                        .build())
                .clientInfo(new McpSchema.Implementation("source-name-refusal-test", "1.0.0")).build();
        client.initialize();
        return client;
    }

    private static McpSchema.CallToolResult call(McpSyncClient client, String tool, Map<String, Object> arguments) {
        return client.callTool(new McpSchema.CallToolRequest(tool, arguments));
    }

    private static McpSchema.CallToolResult entityContext(McpSyncClient client, String subject) {
        return call(client, "get_entity_context", Map.of("entityType", "CUSTOMER", "subjectId", subject));
    }

    private static String text(McpSchema.CallToolResult result) {
        return result.content().stream().map(content -> ((McpSchema.TextContent) content).text())
                .collect(Collectors.joining("\n"));
    }

    @ParameterizedTest(name = "{0}")
    @CsvSource(delimiter = '|', textBlock = """
            NESTED_LEAF_NOT_SCALAR       | $.address.ssn  | "address":{"ssn":{"unexpected":"structure"}}
            NESTED_FIELD_NOT_STRUCTURED  | $.address      | "address":"a scalar now"
            UNKNOWN_FIELD                | $.<undeclared> | "brandNewKey":"a new value"
            CONFIGURED_JSON_RESERVED_KEY | $              | "$dataprism.subject":"a new value"
            RAW_SOURCE_VALUE             | $.note         | "note":"Zorvana Quillfeather"
            """)
    @DisplayName("a refusal of the only source names no source to the caller, and the audit entry names it")
    void refusalNamesNoSource(String code, String path, String stale) throws Exception {
        String subject = "SUBJECT-" + code;
        UPSTREAM_BODIES.put(subject, """
                {"party":{"id":"%s","name":"Zorvana Quillfeather"},%s}
                """.formatted(subject, stale));

        McpSyncClient client = client();
        try {
            AUDIT.clear();
            McpSchema.CallToolResult result = entityContext(client, subject);

            assertRefusedWithoutSourceName(result, code, path);
            assertAuditNamesSource(code);
        } finally {
            client.closeGracefully();
        }
    }

    @Test
    @DisplayName("follow refuses the same way when the next page of the only source is stale")
    void followNamesNoSource() throws Exception {
        String subject = "SUBJECT-PAGED";
        String scans = IntStream.range(0, 90).mapToObj(i -> "{\"code\":\"scan-" + i + "\"}")
                .collect(Collectors.joining(","));
        UPSTREAM_BODIES.put(subject, """
                {"party":{"id":"%s"},"scans":[%s]}
                """.formatted(subject, scans));

        McpSyncClient client = client();
        try {
            McpSchema.CallToolResult first = entityContext(client, subject);
            assertThat(first.isError()).isNotEqualTo(Boolean.TRUE);
            String link = tools.jackson.databind.json.JsonMapper.builder().build().readTree(text(first))
                    .findValue("_truncated").findValue("next").findValue("link").asString();
            UPSTREAM_BODIES.put(subject, """
                    {"party":{"id":"%s"},"address":{"ssn":{"unexpected":"structure"}},"scans":[%s]}
                    """.formatted(subject, scans));

            AUDIT.clear();
            McpSchema.CallToolResult followed = call(client, "follow", Map.of("link", link));

            assertRefusedWithoutSourceName(followed, "NESTED_LEAF_NOT_SCALAR", "$.address.ssn");
            assertAuditNamesSource("NESTED_LEAF_NOT_SCALAR");
        } finally {
            client.closeGracefully();
        }
    }

    @Test
    @DisplayName("the caller of these cases sees an alias, not the name of the source")
    void callerSeesAliases() throws Exception {
        McpSyncClient client = client();
        try {
            McpSchema.CallToolResult listed = call(client, "list_sources", Map.of());

            assertThat(listed.isError()).isNotEqualTo(Boolean.TRUE);
            assertThat(text(listed)).contains("\"source\"").doesNotContain("parcel");
        } finally {
            client.closeGracefully();
        }
    }

    @Test
    @DisplayName("a JSON source file whose real description names another source does not start")
    void realDescriptionNamingAnotherSourceRefusesStartup() throws Exception {
        Path config = writeSourceConfig("leaking.yaml",
                "    description:\n      real-description: \"A nightly copy of Order_API.\"\n");

        assertThatThrownBy(() -> start(config).close()).satisfies(failure -> {
            StringBuilder messages = new StringBuilder();
            for (Throwable cause = failure; cause != null; cause = cause.getCause()) {
                messages.append(cause.getMessage()).append('\n');
            }
            assertThat(messages.toString()).contains("SOURCE_DESCRIPTION_LEAKS_NAME: source " + SOURCE + " rule 5")
                    .doesNotContain("nightly copy").doesNotContainIgnoringCase("order");
        });
    }

    private static void assertRefusedWithoutSourceName(McpSchema.CallToolResult result, String code, String path) {
        assertThat(result.isError()).isEqualTo(Boolean.TRUE);
        assertThat(text(result)).isEqualTo("refused: " + code + " at " + path);
        // Text, structured content and meta together, with punctuation and case dropped.
        assertThat((text(result) + result.structuredContent() + result.meta()).toLowerCase(Locale.ROOT)
                .replaceAll("[^a-z0-9]", "")).doesNotContain("parcel").doesNotContain("ledger")
                .doesNotContain("adapter").doesNotContain("payload");
    }

    private static void assertAuditNamesSource(String code) {
        assertThat(AUDIT).isNotEmpty();
        AuditEvent entry = AUDIT.get(AUDIT.size() - 1);
        assertThat(entry.policyDecision()).isEqualTo("DENY:" + code);
        assertThat(entry.sourceSystems()).containsExactly(SOURCE + ":REFUSED");
        assertThat(entry.fieldDispositions()).containsEntry(SOURCE + ":<refused>", "REFUSED:" + code);
    }
}
