package io.github.aindriub.dataprism.server.operator;

import com.hazelcast.core.Hazelcast;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.RSASSASigner;
import com.nimbusds.jose.jwk.JWKSet;
import com.nimbusds.jose.jwk.RSAKey;
import com.nimbusds.jose.jwk.gen.RSAKeyGenerator;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import com.sun.net.httpserver.HttpsConfigurator;
import com.sun.net.httpserver.HttpsServer;
import io.github.aindriub.dataprism.audit.AuditEvent;
import io.github.aindriub.dataprism.audit.AuditSink;
import io.github.aindriub.dataprism.core.spi.DataRequest;
import io.github.aindriub.dataprism.core.spi.DataSourceAdapter;
import io.github.aindriub.dataprism.core.spi.PassThroughIdentityResolver;
import io.github.aindriub.dataprism.core.metrics.PrivacyMetrics;
import io.github.aindriub.dataprism.server.DataPrismServerApplication;
import io.github.aindriub.dataprism.spring.boot.HmacKeyReferenceResolver;
import io.modelcontextprotocol.client.McpClient;
import io.modelcontextprotocol.client.McpSyncClient;
import io.modelcontextprotocol.client.transport.HttpClientStreamableHttpTransport;
import io.modelcontextprotocol.spec.McpSchema;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.web.server.servlet.context.ServletWebServerApplicationContext;
import org.springframework.context.ConfigurableApplicationContext;

import javax.net.ssl.HttpsURLConnection;
import javax.net.ssl.KeyManagerFactory;
import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLSocketFactory;
import javax.net.ssl.TrustManagerFactory;
import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.channels.FileChannel;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.security.KeyStore;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * Starts the real standalone application on two real ports, with an HTTPS JWKS endpoint of its own
 * and a fixture source. Nothing is mocked: tokens are signed, decoded and audience-checked by the
 * production decoder.
 */
public final class OperatorHarness implements AutoCloseable {

    static final String ISSUER = "https://issuer.example";
    static final String MCP_AUDIENCE = "data-prism-mcp";
    static final String OPERATOR_AUDIENCE = "data-prism-operator";
    static final String OPERATOR_SCOPE = "dataprism.operate";
    private static final String STORE_PASSWORD = "task-105-test-only";

    public final List<AuditEvent> audit = new CopyOnWriteArrayList<>();
    /** While true the audit sink refuses every event, to exercise the audit-unavailable paths. */
    volatile boolean failAudit;
    public final int mcpPort;
    public final int operatorPort;
    public final ConfigurableApplicationContext context;

    private HttpsServer identityServer;
    private final RSAKey signingKey;
    private final boolean embedded;
    private final boolean clusterMember;
    private boolean closed;

    // JVM-wide state is saved by the first live harness and restored by the last, so several
    // harnesses (cluster members) can run in one JVM and close in any order.
    private static final Object SHARED = new Object();
    private static int live;
    private static String previousTrustStore;
    private static String previousTrustStorePassword;
    private static String previousTrustStoreType;
    private static SSLContext previousDefaultSslContext;
    private static SSLSocketFactory previousDefaultSocketFactory;

    static OperatorHarness start(Path tempDir, boolean embedded, String... extraArguments) throws Exception {
        return new OperatorHarness(tempDir, embedded, null, null, null, extraArguments);
    }

    /**
     * One member of an embedded cluster. {@code clusterArguments} replace the default cluster name,
     * join mode and member port (they are not appended, because a repeated command-line option is
     * comma-joined). Every harness of a JVM uses the same identity-server certificate, so the
     * JVM-wide default trust works for every member; each member still has its own signing key,
     * so a token is only valid on the member that minted it.
     */
    public static OperatorHarness startMember(Path tempDir, List<String> clusterArguments,
                                              String... extraArguments) throws Exception {
        return new OperatorHarness(tempDir, true, null, null, clusterArguments, extraArguments);
    }

    /**
     * Embedded, with a configured-JSON source (task 127) served over this harness's own HTTPS
     * endpoint, which the application already trusts. {@code catalogueTemplate} may contain
     * {@code @HOST@}, replaced by {@code https://127.0.0.1:<port>}; every {@code /records/*} request
     * answers {@code recordJson}. The location is passed as a system property, as the packaged
     * server is run, because {@code DataPrismProperties} refuses unknown {@code dataprism.*} keys
     * from every other source.
     */
    static OperatorHarness startWithJsonSource(Path tempDir, String catalogueTemplate, String recordJson,
                                               String... extraArguments) throws Exception {
        return new OperatorHarness(tempDir, true, catalogueTemplate, recordJson, null, extraArguments);
    }

    private static final String CATALOGUE_LOCATION_PROPERTY = "dataprism.json-sources.config-location";
    private final boolean catalogueLocationSet;

    private OperatorHarness(Path tempDir, boolean embedded, String catalogueTemplate, String recordJson,
                            List<String> clusterArguments, String... extraArguments) throws Exception {
        this.embedded = embedded;
        this.clusterMember = clusterArguments != null;
        this.catalogueLocationSet = catalogueTemplate != null;
        signingKey = new RSAKeyGenerator(2048).keyID("task-105-key").algorithm(JWSAlgorithm.RS256).generate();
        Path keyStore = tempDir.resolve("identity-server.p12");
        Path trustStore = tempDir.resolve("identity-trust.p12");
        if (!Files.exists(trustStore)) {
            IdentityStores stores = identityStores();
            Files.write(keyStore, stores.keyStore());
            Files.write(trustStore, stores.trustStore());
        }
        synchronized (SHARED) {
            if (live++ == 0) {
                previousTrustStore = System.getProperty("javax.net.ssl.trustStore");
                previousTrustStorePassword = System.getProperty("javax.net.ssl.trustStorePassword");
                previousTrustStoreType = System.getProperty("javax.net.ssl.trustStoreType");
                previousDefaultSslContext = SSLContext.getDefault();
                previousDefaultSocketFactory = HttpsURLConnection.getDefaultSSLSocketFactory();
            }
        }
        try {
            System.setProperty("javax.net.ssl.trustStore", trustStore.toString());
            System.setProperty("javax.net.ssl.trustStorePassword", STORE_PASSWORD);
            System.setProperty("javax.net.ssl.trustStoreType", "PKCS12");

            SSLContext tls = SSLContext.getInstance("TLS");
            KeyStore serverKeys = KeyStore.getInstance("PKCS12");
            try (var input = Files.newInputStream(keyStore)) {
                serverKeys.load(input, STORE_PASSWORD.toCharArray());
            }
            KeyManagerFactory keyManagers = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm());
            keyManagers.init(serverKeys, STORE_PASSWORD.toCharArray());
            tls.init(keyManagers.getKeyManagers(), null, null);
            KeyStore trusted = KeyStore.getInstance("PKCS12");
            try (var input = Files.newInputStream(trustStore)) {
                trusted.load(input, STORE_PASSWORD.toCharArray());
            }
            TrustManagerFactory trustManagers = TrustManagerFactory.getInstance(
                    TrustManagerFactory.getDefaultAlgorithm());
            trustManagers.init(trusted);
            SSLContext clientTls = SSLContext.getInstance("TLS");
            clientTls.init(null, trustManagers.getTrustManagers(), null);
            // The JVM default context is built once, so each harness installs its own explicitly.
            SSLContext.setDefault(clientTls);
            HttpsURLConnection.setDefaultSSLSocketFactory(clientTls.getSocketFactory());
            identityServer = HttpsServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            identityServer.setHttpsConfigurator(new HttpsConfigurator(tls));
            byte[] jwks = new JWKSet(signingKey.toPublicJWK()).toString().getBytes(StandardCharsets.UTF_8);
            identityServer.createContext("/jwks", exchange -> {
                exchange.getResponseHeaders().add("Content-Type", "application/json");
                exchange.sendResponseHeaders(200, jwks.length);
                try (var out = exchange.getResponseBody()) {
                    out.write(jwks);
                }
            });
            if (recordJson != null) {
                byte[] record = recordJson.getBytes(StandardCharsets.UTF_8);
                identityServer.createContext("/records/", exchange -> {
                    exchange.getResponseHeaders().add("Content-Type", "application/json");
                    exchange.sendResponseHeaders(200, record.length);
                    try (var out = exchange.getResponseBody()) {
                        out.write(record);
                    }
                });
            }
            identityServer.start();
            if (catalogueTemplate != null) {
                Path catalogue = tempDir.resolve("json-sources.yaml");
                Files.writeString(catalogue, catalogueTemplate.replace("@HOST@",
                        "https://127.0.0.1:" + identityServer.getAddress().getPort()));
                System.setProperty(CATALOGUE_LOCATION_PROPERTY, "file:" + catalogue.toAbsolutePath());
            }
            operatorPort = freePort();
        } catch (Exception | Error failure) {
            if (identityServer != null) {
                identityServer.stop(0);
            }
            if (catalogueTemplate != null) {
                System.clearProperty(CATALOGUE_LOCATION_PROPERTY);
            }
            releaseSharedState();
            throw failure;
        }
        String jwksUri = "https://127.0.0.1:" + identityServer.getAddress().getPort() + "/jwks";

        List<String> arguments = new ArrayList<>(List.of(
                "--server.port=0", "--spring.main.banner-mode=off",
                "--spring.security.oauth2.resourceserver.jwt.issuer-uri=" + ISSUER,
                "--spring.security.oauth2.resourceserver.jwt.audiences=" + MCP_AUDIENCE,
                "--spring.security.oauth2.resourceserver.jwt.jwk-set-uri=" + jwksUri,
                "--dataprism.security.caller-claims.principal=sub",
                "--dataprism.security.caller-claims.roles=roles",
                "--dataprism.security.caller-claims.investigation=case_id",
                // A real deployment supplies a CaseAuthorizer bean and lists its allowed clients; this one trusts the token.
                "--dataprism.security-policy.case-authorisation=token-trusted",
                "--dataprism.security-policy.client-allowlist=unrestricted",
                "--dataprism.security-policy.purposes[0]=investigation",
                "--dataprism.security-policy.roles.investigator[0]=GET_ENTITY_CONTEXT",
                "--dataprism.security-policy.role-sources.investigator[0]=*",
                "--dataprism.privacy.profile=DEFAULT", "--dataprism.privacy.scope-lifetime=8h",
                "--dataprism.privacy.hmac-key.key-id=v1",
                "--dataprism.privacy.hmac-key.environment-variable=test-key",
                "--dataprism.audit.sink=approved-sink", "--dataprism.audit.writer-id=operator-test",
                "--dataprism.metrics.sink=micrometer",
                "--dataprism.hazelcast.topology=" + (embedded ? "embedded" : "single-node"),
                "--dataprism.sources.customer.base-url=https://customer.example",
                "--dataprism.sources.customer.timeout=2s",
                "--dataprism.operator.enabled=true",
                "--dataprism.operator.port=" + operatorPort,
                "--dataprism.operator.required-audience=" + OPERATOR_AUDIENCE,
                "--dataprism.operator.required-scope=" + OPERATOR_SCOPE));
        if (embedded) {
            if (clusterMember) {
                arguments.addAll(clusterArguments);
            } else {
                arguments.addAll(List.of(
                        "--dataprism.hazelcast.cluster-name=operator-harness-" + System.nanoTime(),
                        "--dataprism.hazelcast.join.mode=none",
                        "--dataprism.hazelcast.member.port=" + freePort()));
            }
            arguments.addAll(List.of(
                    "--dataprism.hazelcast.reidentification-enabled=true",
                    "--dataprism.hazelcast.reidentification-controls-reference=REVIEWED_CONTROLS",
                    "--dataprism.reidentification.enabled=true",
                    "--dataprism.reidentification.purposes[0]=fraud-review",
                    "--dataprism.reidentification.roles.requester[0]=REQUEST",
                    "--dataprism.reidentification.roles.approver[0]=APPROVE"));
        }
        arguments.addAll(List.of(extraArguments));
        // Clients call 127.0.0.1, so listen there: on macOS another process's 127.0.0.1 listener
        // shadows a wildcard one on the same port. A caller's own value replaces the default,
        // because a repeated option is comma-joined.
        for (String option : List.of("--server.address=", "--dataprism.operator.address=")) {
            if (arguments.stream().noneMatch(a -> a.startsWith(option))) {
                arguments.add(option + "127.0.0.1");
            }
        }
        try {
            context = new SpringApplicationBuilder(DataPrismServerApplication.class)
                .web(WebApplicationType.SERVLET)
                .logStartupInfo(false)
                .initializers(applicationContext -> {
                    var beans = applicationContext.getBeanFactory();
                    beans.registerSingleton("testIdentityResolver", new PassThroughIdentityResolver());
                    beans.registerSingleton("testCustomerAdapter", adapter());
                    // The privacy key keeps its fixed bytes; every other reference (the cluster and name keys)
                    // resolves to material of its own, because a key shared with the privacy key is refused.
                    beans.registerSingleton("testKeys", (HmacKeyReferenceResolver) (keyId, reference) ->
                            ("test-key".equals(reference)
                                    ? "task-105-test-key-material-longer-than-thirty-two-bytes"
                                    : "task-222-" + reference + "-" + keyId + "-test-key-material-over-32-bytes")
                                    .getBytes(StandardCharsets.UTF_8));
                    beans.registerSingleton("testAudit", (AuditSink) event -> {
                        if (failAudit) throw new IllegalStateException("audit down");
                        audit.add(event);
                    });
                    beans.registerSingleton("testMetrics", PrivacyMetrics.none());
                })
                .run(arguments.toArray(String[]::new));
        } catch (RuntimeException | Error failure) {
            System.clearProperty(CATALOGUE_LOCATION_PROPERTY);
            identityServer.stop(0);
            releaseSharedState();
            throw failure;
        }
        mcpPort = ((ServletWebServerApplicationContext) context).getWebServer().getPort();
    }

    private static DataSourceAdapter<FixtureCustomer> adapter() {
        return new DataSourceAdapter<>() {
            @Override public String sourceName() { return "customer"; }
            @Override public Class<FixtureCustomer> responseType() { return FixtureCustomer.class; }
            @Override public FixtureCustomer fetch(DataRequest request) {
                return new FixtureCustomer(request.subjectId(), "Fixture Person", "ACTIVE");
            }
        };
    }

    // ---- tokens --------------------------------------------------------------------------------

    /** A token for the MCP endpoint: MCP audience, no operator scope. */
    public String mcpToken(String principal, String caseId) throws Exception {
        return token(principal, "mcp-client", MCP_AUDIENCE, null, List.of("investigator"), caseId);
    }

    /** A token for the operator port. */
    public String operatorToken(String principal, String... roles) throws Exception {
        return token(principal, "operator-console", OPERATOR_AUDIENCE, OPERATOR_SCOPE, List.of(roles), "CASE-OPS");
    }

    String token(String principal, String client, String audience, String scope, List<String> roles,
                 String caseId) throws Exception {
        JWTClaimsSet.Builder claims = new JWTClaimsSet.Builder()
                .subject(principal).issuer(ISSUER).audience(audience)
                .claim("azp", client).claim("roles", roles).claim("purpose", "investigation")
                .claim("case_id", caseId)
                .notBeforeTime(Date.from(Instant.parse("2020-01-01T00:00:00Z")))
                .expirationTime(Date.from(Instant.parse("2100-01-01T00:00:00Z")));
        if (scope != null) {
            claims.claim("scope", scope);
        }
        SignedJWT jwt = new SignedJWT(new JWSHeader.Builder(JWSAlgorithm.RS256).keyID(signingKey.getKeyID())
                .build(), claims.build());
        jwt.sign(new RSASSASigner(signingKey));
        return jwt.serialize();
    }

    // ---- requests ------------------------------------------------------------------------------

    public HttpResponse<String> operator(String method, String path, String token, String body) throws Exception {
        return send(operatorPort, method, path, token, body);
    }

    HttpResponse<String> mcpPort(String method, String path, String token, String body) throws Exception {
        return send(mcpPort, method, path, token, body);
    }

    private static HttpResponse<String> send(int port, String method, String path, String token, String body)
            throws Exception {
        HttpRequest.Builder request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path))
                .header("Content-Type", "application/json").header("Accept", "application/json");
        if (token != null) {
            request.header("Authorization", "Bearer " + token);
        }
        request.method(method, body == null ? HttpRequest.BodyPublishers.noBody()
                : HttpRequest.BodyPublishers.ofString(body));
        return HttpClient.newHttpClient().send(request.build(), HttpResponse.BodyHandlers.ofString());
    }

    /** A request with extra headers and a caller-chosen body publisher (e.g. unknown length, so chunked). */
    HttpResponse<String> raw(boolean onOperatorPort, String method, String path, String token,
                             HttpRequest.BodyPublisher body, String... headers) throws Exception {
        HttpRequest.Builder request = HttpRequest.newBuilder(
                        URI.create("http://127.0.0.1:" + (onOperatorPort ? operatorPort : mcpPort) + path))
                .header("Content-Type", "application/json").header("Accept", "application/json");
        if (token != null) {
            request.header("Authorization", "Bearer " + token);
        }
        for (int i = 0; i < headers.length; i += 2) {
            request.header(headers[i], headers[i + 1]);
        }
        request.method(method, body);
        return HttpClient.newHttpClient().send(request.build(), HttpResponse.BodyHandlers.ofString());
    }

    public McpSyncClient mcpClient(String token) {
        return mcpClient(token, null);
    }

    /** As {@link #mcpClient(String)}, with the given initialization and request timeouts when non-null. */
    public McpSyncClient mcpClient(String token, java.time.Duration timeout) {
        HttpClientStreamableHttpTransport transport = HttpClientStreamableHttpTransport
                .builder("http://127.0.0.1:" + mcpPort).endpoint("/mcp")
                .requestBuilder(HttpRequest.newBuilder().header("Authorization", "Bearer " + token)).build();
        McpClient.SyncSpec spec = McpClient.sync(transport)
                .clientInfo(new McpSchema.Implementation("operator-test", "1.0.0"));
        if (timeout != null) {
            spec = spec.initializationTimeout(timeout).requestTimeout(timeout);
        }
        McpSyncClient client = spec.build();
        client.initialize();
        return client;
    }

    public McpSchema.CallToolResult getEntityContext(McpSyncClient client, String subjectId) {
        return client.callTool(new McpSchema.CallToolRequest("get_entity_context",
                Map.of("entityType", "CUSTOMER", "subjectId", subjectId)));
    }

    public static String text(McpSchema.CallToolResult result) {
        return ((McpSchema.TextContent) result.content().get(0)).text();
    }

    List<AuditEvent> auditFor(String tool) {
        return audit.stream().filter(e -> e.tool().equals(tool)).toList();
    }

    // ---- lifecycle -----------------------------------------------------------------------------

    @Override
    public void close() {
        if (closed) {
            return;
        }
        closed = true;
        context.close();
        identityServer.stop(0);
        if (catalogueLocationSet) {
            System.clearProperty(CATALOGUE_LOCATION_PROPERTY);
        }
        if (embedded && !clusterMember) {
            // A cluster member's own context close already shut its instance; shutdownAll would
            // take the other members down with it.
            Hazelcast.shutdownAll();
        }
        releaseSharedState();
    }

    private static void releaseSharedState() {
        synchronized (SHARED) {
            if (--live > 0) {
                return;
            }
            SSLContext.setDefault(previousDefaultSslContext);
            HttpsURLConnection.setDefaultSSLSocketFactory(previousDefaultSocketFactory);
            restore("javax.net.ssl.trustStore", previousTrustStore);
            restore("javax.net.ssl.trustStorePassword", previousTrustStorePassword);
            restore("javax.net.ssl.trustStoreType", previousTrustStoreType);
        }
    }

    // Ports below the OS ephemeral range (no outgoing connection or port-0 bind takes one), probed on
    // loopback and wildcard, then claimed with a FileLock that every test JVM on this machine honours
    // and that is held until this JVM exits. A port is therefore never handed out twice, in this build
    // or in a concurrent one. The port is drawn only among ports this JVM has not claimed (a second channel
    // on a file it holds would drop our own lock), and that never costs an attempt. An attempt is spent on a
    // failed probe or a lock held by another JVM only.
    private static final Path PORT_CLAIMS = Path.of(System.getProperty("java.io.tmpdir"), "dataprism-test-ports");
    private static final List<FileChannel> CLAIMED = new ArrayList<>();
    private static final java.util.Set<Integer> CLAIMED_PORTS = new java.util.HashSet<>();
    private static final Random PORT_CHOICE = new Random();
    // The limit of FreePorts: high enough that another JVM's claims do not use the attempts up.
    private static final int ATTEMPTS = 100;

    /**
     * The first of {@code count} consecutive ports inside {@code [low, low + range)} that this JVM has not claimed. A
     * random start, then a scan that wraps once round the range, so a run that overlaps this JVM's own claims is
     * skipped and never costs an attempt. Opens no socket. Throws when no unclaimed run is left.
     */
    static int pick(java.util.Set<Integer> claimed, int low, int range, int count, Random random) {
        int bases = range - count + 1;
        if (bases > 0) {
            int start = random.nextInt(bases);
            for (int i = 0; i < bases; i++) {
                int base = low + (start + i) % bases;
                boolean free = true;
                for (int port = base; port < base + count && free; port++) {
                    free = !claimed.contains(port);
                }
                if (free) {
                    return base;
                }
            }
        }
        throw new IllegalStateException("no unclaimed run of " + count + " ports left in this JVM");
    }

    /** A port the caller may bind on 127.0.0.1 and nothing else in any concurrent build will be given. */
    public static synchronized int freePort() throws Exception {
        Files.createDirectories(PORT_CLAIMS);
        IOException last = null;
        for (int attempt = 0; attempt < ATTEMPTS; attempt++) {
            int port = pick(CLAIMED_PORTS, 20000, 12000, 1, PORT_CHOICE);
            // One after the other: Linux refuses a wildcard bind while a loopback one is open. A foreign
            // loopback listener fails the first probe; a foreign wildcard one (which on macOS the
            // loopback probe cannot see) fails the second.
            try (ServerSocket loopback = new ServerSocket(port, 1, InetAddress.getLoopbackAddress())) {
                // free on loopback
            } catch (IOException e) {
                last = e;
                continue;
            }
            try (ServerSocket wildcard = new ServerSocket(port, 1)) {
                // free on every address
            } catch (IOException e) {
                last = e;
                continue;
            }
            FileChannel channel = FileChannel.open(PORT_CLAIMS.resolve("port-" + port),
                    StandardOpenOption.CREATE, StandardOpenOption.WRITE);
            if (channel.tryLock() != null) {
                CLAIMED.add(channel);
                CLAIMED_PORTS.add(port);
                return port;
            }
            channel.close(); // another build holds it; this JVM holds no lock on this file
        }
        throw new IllegalStateException("no free loopback port after " + ATTEMPTS + " attempts", last);
    }

    private static void restore(String name, String value) {
        if (value == null) System.clearProperty(name);
        else System.setProperty(name, value);
    }

    private record IdentityStores(byte[] keyStore, byte[] trustStore) { }

    private static IdentityStores identityStores;

    /** The identity server's stores, made by {@code keytool} once per JVM. */
    private static synchronized IdentityStores identityStores() throws Exception {
        if (identityStores != null) {
            return identityStores;
        }
        Path work = Files.createTempDirectory("operator-harness-tls");
        Path keyStore = work.resolve("identity-server.p12");
        Path trustStore = work.resolve("identity-trust.p12");
        Path certificate = work.resolve("identity-server.cer");
        keytool("-genkeypair", "-alias", "identity", "-keyalg", "RSA", "-keysize", "2048", "-validity", "2",
                "-keystore", keyStore.toString(), "-storetype", "PKCS12", "-storepass", STORE_PASSWORD,
                "-keypass", STORE_PASSWORD, "-dname", "CN=127.0.0.1", "-ext", "san=ip:127.0.0.1");
        keytool("-exportcert", "-alias", "identity", "-keystore", keyStore.toString(), "-storetype", "PKCS12",
                "-storepass", STORE_PASSWORD, "-file", certificate.toString());
        keytool("-importcert", "-alias", "identity", "-file", certificate.toString(), "-keystore",
                trustStore.toString(), "-storetype", "PKCS12", "-storepass", STORE_PASSWORD, "-noprompt");
        IdentityStores made = new IdentityStores(Files.readAllBytes(keyStore), Files.readAllBytes(trustStore));
        for (Path file : List.of(keyStore, trustStore, certificate, work)) {
            Files.delete(file);
        }
        identityStores = made;
        return identityStores;
    }

    private static void keytool(String... arguments) throws Exception {
        List<String> command = new ArrayList<>();
        command.add(Path.of(System.getProperty("java.home"), "bin", "keytool").toString());
        command.addAll(List.of(arguments));
        Process process = new ProcessBuilder(command).redirectErrorStream(true).start();
        String output = new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
        if (process.waitFor() != 0) throw new IllegalStateException("keytool failed: " + output);
    }
}
