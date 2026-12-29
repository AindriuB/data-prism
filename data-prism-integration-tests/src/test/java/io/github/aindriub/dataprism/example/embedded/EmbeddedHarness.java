package io.github.aindriub.dataprism.example.embedded;

import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.RSASSASigner;
import com.nimbusds.jose.jwk.RSAKey;
import com.nimbusds.jose.jwk.gen.RSAKeyGenerator;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import com.sun.net.httpserver.HttpsConfigurator;
import com.sun.net.httpserver.HttpsServer;
import io.modelcontextprotocol.client.McpClient;
import io.modelcontextprotocol.client.McpSyncClient;
import io.modelcontextprotocol.client.transport.HttpClientStreamableHttpTransport;
import io.modelcontextprotocol.spec.McpSchema;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.web.server.servlet.context.ServletWebServerApplicationContext;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.core.io.DefaultResourceLoader;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;

import javax.net.ssl.KeyManagerFactory;
import javax.net.ssl.SSLContext;
import javax.net.ssl.TrustManagerFactory;
import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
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
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;

/**
 * Starts {@link EmbeddedApplication} against a real TLS upstream fixture and talks to it over the real MCP HTTP
 * transport. The shape follows {@code ConfiguredJsonNestedHttpTest}: a system property carries
 * {@code config-location}, the JWT key is in-process, and the MCP client gets an explicit {@code SSLContext}.
 */
final class EmbeddedHarness implements AutoCloseable {

    /** Must match the module POM's surefire {@code environmentVariables} entry. */
    static final String STORE_PASSWORD = "dp-test-only-not-a-real-secret";
    static final String TLS_PASSWORD_ENV = "TASK61_TLS_PASSWORD";
    static final String LOCATION_PROPERTY = "dataprism.json-sources.config-location";
    private static final String SERVER_KEY_STORE = "upstream-server-keystore.p12";
    private static final String CLIENT_KEY_STORE = "upstream-client-keystore.p12";
    private static final String CLIENT_TRUST_STORE = "upstream-client-truststore.p12";

    /** Upstream bodies by subject id. */
    final Map<String, String> upstreamBodies = new ConcurrentHashMap<>();

    private final Path dir;
    private final RSAKey signingKey;
    private HttpsServer upstream;
    private ConfigurableApplicationContext context;
    private int port;
    private Path clientKeyStore;
    private Path clientTrustStore;

    EmbeddedHarness(Path dir) throws Exception {
        if (!STORE_PASSWORD.equals(System.getenv(TLS_PASSWORD_ENV))) {
            throw new IllegalStateException("module POM surefire env " + TLS_PASSWORD_ENV + " must be set");
        }
        this.dir = dir;
        // See McpHttpEndToEndTest for why this is forced before Tomcat's webapp classloader exists.
        reactor.core.scheduler.Schedulers.boundedElastic().schedule(() -> { });
        signingKey = new RSAKeyGenerator(2048).keyID("embedded-signing-key").algorithm(JWSAlgorithm.RS256)
                .generate();
        startUpstream();
    }

    /** The {@code json-sources:} document: one source, with the {@code tls:} block for the fixture. */
    Path writeSourceConfig() throws Exception {
        return writeSourceConfig("json-sources.yaml", "embedded-customer-api", true);
    }

    /** As {@link #writeSourceConfig()}; only one file of a list may carry the {@code tls:} block. */
    Path writeSourceConfig(String fileName, String sourceName, boolean withTls) throws Exception {
        Files.createDirectories(dir.resolve(fileName).getParent());
        String yaml = """
                json-sources:
                  %s:
                    base-url: https://127.0.0.1:%d
                    path: /customer/{subject}
                    timeout: PT2S
                    model-version: embedded-customer-v1
                    subject-json-path: id
                    fields:
                      id:
                        identifier: true
                      name:
                        classifications: [PII]
                        namespace: PERSON_NAME
                        action: SYNTHESIZE
                      tier:
                        nonSensitive: "enumerated service tier, reviewed as inert"
                """.formatted(sourceName, upstream.getAddress().getPort());
        if (withTls) {
            yaml += """
                    tls:
                      key-store: %s
                      key-store-password-env: %s
                      trust-store: %s
                      trust-store-password-env: %s
                      store-type: PKCS12
                    """.formatted(clientKeyStore, TLS_PASSWORD_ENV, clientTrustStore, TLS_PASSWORD_ENV);
        }
        Path config = dir.resolve(fileName);
        Files.writeString(config, yaml);
        return config;
    }

    /** An {@code application.yaml} of the application's own, as a {@code --spring.config.additional-location} argument. */
    String writeApplicationYaml(String content) throws Exception {
        Path yaml = dir.resolve("app-config/application.yaml");
        Files.createDirectories(yaml.getParent());
        Files.writeString(yaml, content);
        return "--spring.config.additional-location=file:" + yaml;
    }

    /**
     * Starts the application. {@code javaAdapter} adds the Java-first customer adapter and the settings that go
     * with two sources; {@code configLocation} may be null to leave the connector inert.
     */
    void start(boolean javaAdapter, Path configLocation, ClassLoader classLoader, String... extraArgs)
            throws Exception {
        JwtDecoder decoder = NimbusJwtDecoder.withPublicKey((RSAPublicKey) signingKey.toRSAPublicKey()).build();
        List<String> args = new ArrayList<>(List.of("--spring.config.location=classpath:/embedded/application.yaml"));
        if (javaAdapter) {
            args.add("--embedded.java-adapter=true");
            args.add("--dataprism.sources.customer-api.base-url=https://customer.example.invalid");
            args.add("--dataprism.sources.customer-api.timeout=2s");
        }
        if (javaAdapter && configLocation != null) {
            // Two sources: the pass-through resolver must be asked for, not defaulted.
            args.add("--dataprism.identity.resolver=pass-through");
        }
        args.addAll(List.of(extraArgs));
        if (configLocation != null) {
            System.setProperty(LOCATION_PROPERTY, "file:" + configLocation);
        }
        try {
            // The loader goes in at construction: the initializers are read from it there, not later.
            SpringApplicationBuilder builder = new SpringApplicationBuilder(
                    classLoader == null ? new DefaultResourceLoader() : new DefaultResourceLoader(classLoader),
                    EmbeddedApplication.class)
                    .web(WebApplicationType.SERVLET)
                    .initializers(applicationContext ->
                            applicationContext.getBeanFactory().registerSingleton("testJwtDecoder", decoder));
            context = builder.run(args.toArray(String[]::new));
        } finally {
            System.clearProperty(LOCATION_PROPERTY);
        }
        port = ((ServletWebServerApplicationContext) context).getWebServer().getPort();
    }

    ConfigurableApplicationContext context() {
        return context;
    }

    McpSyncClient client() throws Exception {
        TrustManagerFactory trust = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm());
        trust.init((KeyStore) null);
        SSLContext explicit = SSLContext.getInstance("TLS");
        explicit.init(null, trust.getTrustManagers(), null);
        HttpClientStreamableHttpTransport transport = HttpClientStreamableHttpTransport
                .builder("http://localhost:" + port)
                .endpoint("/mcp")
                .clientBuilder(HttpClient.newBuilder().sslContext(explicit))
                .requestBuilder(HttpRequest.newBuilder().header("Authorization", "Bearer " + mintToken()))
                .build();
        McpSyncClient client = McpClient.sync(transport)
                .clientInfo(new McpSchema.Implementation("embedded-harness", "1.0.0"))
                .build();
        client.initialize();
        return client;
    }

    /** Runs {@code action} with {@code System.err} captured and returns what the loggers wrote to it. */
    static String captureLog(Consumer<ByteArrayOutputStream> action) {
        PrintStream original = System.err;
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        System.setErr(new PrintStream(bytes, true, StandardCharsets.UTF_8));
        try {
            action.accept(bytes);
        } finally {
            System.setErr(original);
        }
        return bytes.toString(StandardCharsets.UTF_8);
    }

    /** Writes what was captured to {@code logs/}, so a failure can be read afterwards (docs/conventions.md). */
    static void preserveCapture(String name, String text) {
        try {
            Path root = Path.of("").toAbsolutePath();
            while (root != null && !Files.exists(root.resolve(".git"))) {
                root = root.getParent();
            }
            Path logs = (root == null ? Path.of("").toAbsolutePath() : root).resolve("logs");
            Files.createDirectories(logs);
            Files.writeString(logs.resolve("embedded-" + name + "-" + System.currentTimeMillis() + ".log"), text,
                    StandardCharsets.UTF_8);
        } catch (java.io.IOException unwritable) {
            throw new java.io.UncheckedIOException("could not preserve the captured output", unwritable);
        }
    }

    @Override
    public void close() {
        if (context != null) {
            context.close();
        }
        upstream.stop(0);
    }

    private String mintToken() throws Exception {
        JWTClaimsSet claims = new JWTClaimsSet.Builder()
                .subject("embedded-principal")
                .claim("azp", "embedded-client")
                .claim("roles", List.of("investigator"))
                .claim("purpose", "investigation")
                .claim("case_id", "CASE-EMBEDDED")
                .issuer("data-prism-example")
                .audience("data-prism-mcp")
                .expirationTime(Date.from(Instant.now().plus(10, ChronoUnit.MINUTES)))
                .build();
        SignedJWT jwt = new SignedJWT(
                new JWSHeader.Builder(JWSAlgorithm.RS256).keyID(signingKey.getKeyID()).build(), claims);
        jwt.sign(new RSASSASigner(signingKey));
        return jwt.serialize();
    }

    private static Map<String, byte[]> certificates;

    /** The stores of the fixture, made by {@code keytool} once per JVM: no test needs a certificate of its own. */
    private static synchronized Map<String, byte[]> certificates() throws Exception {
        if (certificates != null) {
            return certificates;
        }
        Path work = Files.createTempDirectory("embedded-harness-tls");
        Path serverKeyStore = work.resolve(SERVER_KEY_STORE);
        Path serverCert = work.resolve("upstream-server.cer");
        Path clientCert = work.resolve("upstream-client.cer");
        Path clientKeys = work.resolve(CLIENT_KEY_STORE);
        Path clientTrust = work.resolve(CLIENT_TRUST_STORE);

        keytool("-genkeypair", "-alias", "upstream-server", "-keyalg", "RSA", "-keysize", "2048",
                "-validity", "2", "-keystore", serverKeyStore.toString(), "-storetype", "PKCS12",
                "-storepass", STORE_PASSWORD, "-keypass", STORE_PASSWORD,
                "-dname", "CN=127.0.0.1", "-ext", "san=ip:127.0.0.1");
        keytool("-exportcert", "-alias", "upstream-server", "-keystore", serverKeyStore.toString(),
                "-storetype", "PKCS12", "-storepass", STORE_PASSWORD, "-file", serverCert.toString());
        keytool("-genkeypair", "-alias", "upstream-client", "-keyalg", "RSA", "-keysize", "2048",
                "-validity", "2", "-keystore", clientKeys.toString(), "-storetype", "PKCS12",
                "-storepass", STORE_PASSWORD, "-keypass", STORE_PASSWORD,
                "-dname", "CN=embedded-harness-client");
        keytool("-exportcert", "-alias", "upstream-client", "-keystore", clientKeys.toString(),
                "-storetype", "PKCS12", "-storepass", STORE_PASSWORD, "-file", clientCert.toString());
        keytool("-importcert", "-alias", "upstream-server", "-file", serverCert.toString(),
                "-keystore", clientTrust.toString(), "-storetype", "PKCS12",
                "-storepass", STORE_PASSWORD, "-noprompt");

        Map<String, byte[]> made = Map.of(SERVER_KEY_STORE, Files.readAllBytes(serverKeyStore),
                CLIENT_KEY_STORE, Files.readAllBytes(clientKeys),
                CLIENT_TRUST_STORE, Files.readAllBytes(clientTrust));
        for (Path file : List.of(serverKeyStore, serverCert, clientCert, clientKeys, clientTrust, work)) {
            Files.delete(file);
        }
        certificates = made;
        return certificates;
    }

    private void startUpstream() throws Exception {
        for (Map.Entry<String, byte[]> store : certificates().entrySet()) {
            Files.write(dir.resolve(store.getKey()), store.getValue());
        }
        Path serverKeyStore = dir.resolve(SERVER_KEY_STORE);
        clientKeyStore = dir.resolve(CLIENT_KEY_STORE);
        clientTrustStore = dir.resolve(CLIENT_TRUST_STORE);

        SSLContext serverContext = SSLContext.getInstance("TLS");
        KeyManagerFactory keyManagers = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm());
        KeyStore serverKeys = KeyStore.getInstance("PKCS12");
        try (var input = Files.newInputStream(serverKeyStore)) {
            serverKeys.load(input, STORE_PASSWORD.toCharArray());
        }
        keyManagers.init(serverKeys, STORE_PASSWORD.toCharArray());
        serverContext.init(keyManagers.getKeyManagers(), null, null);

        upstream = HttpsServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        upstream.setHttpsConfigurator(new HttpsConfigurator(serverContext));
        upstream.createContext("/customer", exchange -> {
            String path = exchange.getRequestURI().getPath();
            String body = upstreamBodies.get(path.substring(path.lastIndexOf('/') + 1));
            byte[] bytes = (body == null ? "{}" : body).getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, bytes.length);
            try (var out = exchange.getResponseBody()) {
                out.write(bytes);
            }
        });
        upstream.start();
    }

    private static void keytool(String... arguments) throws Exception {
        List<String> command = new ArrayList<>();
        command.add(Path.of(System.getProperty("java.home"), "bin", "keytool").toString());
        command.addAll(List.of(arguments));
        Process process = new ProcessBuilder(command).redirectErrorStream(true).start();
        String output = new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
        if (!process.waitFor(30, TimeUnit.SECONDS) || process.exitValue() != 0) {
            throw new IllegalStateException("keytool failed: " + output);
        }
    }
}
