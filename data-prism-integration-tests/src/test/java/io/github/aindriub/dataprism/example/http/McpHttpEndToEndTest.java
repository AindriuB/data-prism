package io.github.aindriub.dataprism.example.http;

import tools.jackson.databind.JsonNode;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.RSASSASigner;
import com.nimbusds.jose.jwk.RSAKey;
import com.nimbusds.jose.jwk.gen.RSAKeyGenerator;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import io.github.aindriub.dataprism.audit.AuditEvent;
import io.github.aindriub.dataprism.audit.AuditSink;
import tools.jackson.databind.json.JsonMapper;
import io.github.aindriub.dataprism.spring.boot.HmacKeyReferenceResolver;
import io.modelcontextprotocol.client.McpClient;
import io.modelcontextprotocol.client.McpSyncClient;
import io.modelcontextprotocol.client.transport.HttpClientStreamableHttpTransport;
import io.modelcontextprotocol.spec.McpSchema;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.web.server.servlet.context.ServletWebServerApplicationContext;
import org.springframework.context.ConfigurableApplicationContext;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;
import javax.net.ssl.SSLContext;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Drives the real HTTP endpoint: a JVM-bound Tomcat, a bearer JWT minted
 * locally against an in-test JWKS, and the MCP SDK's own client transport —
 * not a synthetic {@code McpSyncServerExchange}. Task 06 built the streamable
 * HTTP transport and its {@code contextExtractor} hook; this is the first test
 * that starts a server and opens a socket against it, which is what proves the
 * hook actually delivers an authenticated caller into
 * {@code exchange.transportContext()} on a real request.
 *
 * <p>Every assertion about who the pipeline thinks is calling reads it from the
 * orchestrator's own audit trail — the {@code instanceId} starting with
 * {@code "data-prism-example/"}, the configured writer-id with a per-boot
 * suffix appended by {@code AuditRecorder} — rather than from the response,
 * because {@link io.github.aindriub.dataprism.audit.AuditEvent} carries the
 * resolved {@code PrivacyContext}'s scope, purpose and case, and
 * {@code InvestigationContext}'s principal, verbatim. An {@code AuditSink}
 * substituted for the whole test class is the test double the refusal cases
 * read: no matching event for a request means the orchestrator was
 * never reached, which is a stronger claim than "the response was an error".
 */
class McpHttpEndToEndTest {

    private static final String ISSUER = "data-prism-example";
    private static final String AUDIENCE = "data-prism-mcp";
    private static final String CONFIGURED_PURPOSE = "investigation";
    private static final String PRINCIPAL = "jwt-principal-8b2f";
    private static final String CLIENT_ID = "jwt-client-4d1a";
    private static final String CASE_ID = "CASE-JWT-771";
    private static final String OTHER_CASE_ID = "CASE-JWT-772";

    @TempDir
    static Path tempDir;

    private static JwksTestServer jwksServer;
    private static RSAKey signingKey;
    private static List<AuditEvent> auditEvents;
    private static ConfigurableApplicationContext context;
    private static int port;

    @BeforeAll
    static void startJwksAndApplication() throws Exception {
        // Build the JVM default first: the decoder must not depend on it being built later.
        SSLContext.getDefault();
        signingKey = new RSAKeyGenerator(2048).keyID("test-signing-key-1").algorithm(JWSAlgorithm.RS256).generate();
        jwksServer = JwksTestServer.start(tempDir, signingKey);

        // Reactor's shared Schedulers.boundedElastic() is a JVM-wide singleton,
        // created lazily on first use. Forcing that creation here, before
        // Tomcat's webapp classloader exists, means its worker and evictor
        // threads inherit this class's (neutral) context classloader instead of
        // the webapp's — otherwise Tomcat's own leak detector reports them as
        // an unstopped thread when the context closes, because the MCP SDK's
        // server-side reactive pipeline is what first touches this scheduler,
        // from a request thread running under the webapp's classloader.
        reactor.core.scheduler.Schedulers.boundedElastic().schedule(() -> { });

        auditEvents = new CopyOnWriteArrayList<>();
        AuditSink recordingSink = auditEvents::add;
        HmacKeyReferenceResolver testKeys = (keyId, reference) ->
                "task-16-test-only-key-material-longer-than-thirty-two-bytes".getBytes(StandardCharsets.UTF_8);

        context = new SpringApplicationBuilder(ResourceServerApplication.class)
                .web(WebApplicationType.SERVLET)
                .initializers(applicationContext -> {
                    applicationContext.getBeanFactory().registerSingleton("recordingAuditSink", recordingSink);
                    applicationContext.getBeanFactory().registerSingleton("testHmacKeyReferenceResolver", testKeys);
                    // Backs off SecurityConfig's decoder: same https JWKS fetch, trust from the test's own store.
                    applicationContext.getBeanFactory().registerSingleton("testJwtDecoder",
                            jwksServer.decoder(ISSUER, AUDIENCE));
                })
                // Command-line args, not .properties(...): SpringApplicationBuilder's
                // properties() lands as *default* properties, lower priority than
                // application.yaml, so it can never override the placeholder
                // jwk-set-uri already set there.
                .run(
                        "--server.port=0",
                        "--dataprism.catalog.real-names-scopes[0]=case:" + CASE_ID,
                        "--spring.security.oauth2.resourceserver.jwt.jwk-set-uri=" + jwksServer.jwkSetUri());
        port = ((ServletWebServerApplicationContext) context).getWebServer().getPort();
    }

    @AfterAll
    static void stopJwksAndApplication() {
        context.close();
        jwksServer.stop();

        // The acceptance bar task 06 was already held to, checked again here:
        // closing the context must actually have released the ephemeral port
        // rather than merely stopping accepting new MCP sessions.
        assertThatThrownBy(() -> new java.net.Socket("localhost", port))
                .isInstanceOf(java.io.IOException.class);
    }

    @AfterEach
    void clearAudit() {
        auditEvents.clear();
    }

    private static String mintToken(Set<String> roles, String purpose, String caseId) throws Exception {
        JWTClaimsSet claims = new JWTClaimsSet.Builder()
                .subject(PRINCIPAL)
                .claim("azp", CLIENT_ID)
                .claim("roles", List.copyOf(roles))
                .claim("purpose", purpose)
                .claim("case_id", caseId)
                .issuer(ISSUER)
                .audience(AUDIENCE)
                .expirationTime(Date.from(Instant.now().plus(10, ChronoUnit.MINUTES)))
                .build();
        SignedJWT jwt = new SignedJWT(
                new JWSHeader.Builder(JWSAlgorithm.RS256).keyID(signingKey.getKeyID()).build(), claims);
        jwt.sign(new RSASSASigner(signingKey));
        return jwt.serialize();
    }

    private static McpSyncClient clientWithToken(String token) {
        HttpClientStreamableHttpTransport transport = HttpClientStreamableHttpTransport
                .builder("http://localhost:" + port)
                .endpoint("/mcp")
                .requestBuilder(HttpRequest.newBuilder().header("Authorization", "Bearer " + token))
                .build();
        McpSyncClient client = McpClient.sync(transport)
                .clientInfo(new McpSchema.Implementation("mcp-http-end-to-end-test", "1.0.0"))
                .build();
        client.initialize();
        return client;
    }

    private static McpSchema.CallToolResult callGetEntityContext(McpSyncClient client, String subjectId) {
        return client.callTool(new McpSchema.CallToolRequest(
                "get_entity_context", Map.of("entityType", "CUSTOMER", "subjectId", subjectId)));
    }

    private static String text(McpSchema.CallToolResult result) {
        return ((McpSchema.TextContent) result.content().get(0)).text();
    }

    private static AuditEvent orchestratorEvent() {
        return auditEvents.stream()
                .filter(e -> e.instanceId().startsWith("data-prism-example/"))
                .findFirst()
                .orElseThrow(() -> new AssertionError("orchestrator produced no audit event"));
    }

    /** Who an answer says the person is. Each value is checked present before anything compares it. */
    private record Identity(String subject, List<String> customerNames) {
    }

    private static Identity identity(String body) {
        JsonNode response = JsonMapper.builder().build().readTree(body);
        assertThat(response.path("subject").isString()).as("subject present").isTrue();
        String subject = response.path("subject").asString();
        assertThat(subject).startsWith("SUBJ-");

        // Every source holding the name: source labels and their order are scope-local.
        List<String> customerNames = new ArrayList<>();
        for (JsonNode source : response.path("sources")) {
            JsonNode name = source.path("entity").path("customerName");
            if (name.isString()) {
                customerNames.add(name.asString());
            }
        }
        assertThat(customerNames).as("customerName present").isNotEmpty()
                .allSatisfy(name -> assertThat(name).isNotBlank());
        return new Identity(subject, customerNames);
    }

    private static void assertSamePerson(Identity actual, Identity expected) {
        assertThat(actual.subject()).isEqualTo(expected.subject());
        assertThat(actual.customerNames()).containsExactlyInAnyOrderElementsOf(expected.customerNames());
    }

    private static void assertDifferentPerson(Identity actual, Identity other) {
        assertThat(actual.subject()).isNotEqualTo(other.subject());
        assertThat(actual.customerNames()).doesNotContainAnyElementsOf(other.customerNames());
    }

    @Test
    @DisplayName("the health probe answers without a token")
    void healthProbeIsUnauthenticated() throws Exception {
        HttpResponse<String> response = HttpClient.newHttpClient().send(
                HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/health")).GET().build(),
                HttpResponse.BodyHandlers.ofString());

        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(response.body()).contains("UP");
    }

    @Test
    @DisplayName("a request with no token is refused with 401 and never reaches the orchestrator")
    void mcpEndpointRejectsAnUnauthenticatedRequest() throws Exception {
        HttpResponse<String> response = HttpClient.newHttpClient().send(
                HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/mcp"))
                        .header("Content-Type", "application/json")
                        .header("Accept", "application/json, text/event-stream")
                        .POST(HttpRequest.BodyPublishers.ofString("{}"))
                        .build(),
                HttpResponse.BodyHandlers.ofString());

        assertThat(response.statusCode()).isEqualTo(401);
        assertThat(auditEvents).noneMatch(e -> e.instanceId().startsWith("data-prism-example/"));
    }

    @Test
    @DisplayName("a valid token with a permitted purpose reaches the orchestrator with the token's own values")
    void validTokenCarriesItsOwnValuesThroughToThePrivacyContext() throws Exception {
        String token = mintToken(Set.of("investigator"), CONFIGURED_PURPOSE, CASE_ID);
        McpSyncClient client = clientWithToken(token);
        try {
            McpSchema.CallToolResult result = callGetEntityContext(client, "123");

            assertThat(result.isError()).isNotEqualTo(Boolean.TRUE);

            AuditEvent event = orchestratorEvent();
            // Every one of these is a value that exists nowhere but this
            // token: none of them is stdio's development constant, and none
            // is a fixed literal in the application wiring.
            assertThat(event.principalId()).isEqualTo(PRINCIPAL);
            assertThat(event.clientId()).isEqualTo(CLIENT_ID);
            assertThat(event.purpose()).isEqualTo(CONFIGURED_PURPOSE);
            assertThat(event.caseId()).isEqualTo(CASE_ID);
            assertThat(event.scopeId()).isEqualTo("case:" + CASE_ID);
        } finally {
            client.closeGracefully();
        }
    }

    @Test
    @DisplayName("a protected source response contains pseudonyms and redaction but no raw identity")
    void validTokenReceivesOnlyProtectedSourceValues() throws Exception {
        String token = mintToken(Set.of("investigator"), CONFIGURED_PURPOSE, CASE_ID);
        McpSyncClient client = clientWithToken(token);
        try {
            String body = text(callGetEntityContext(client, "123"));
            var response = JsonMapper.builder().build().readTree(body);

            assertThat(body).doesNotContain("Patrick Murphy").doesNotContain("Pat Murphy")
                    .doesNotContain("P. Murphy").doesNotContain("patrick.murphy@example.invalid")
                    .doesNotContain("4200.55").doesNotContain("\"123\"");
            assertThat(response.path("subject").asString()).startsWith("SUBJ-").isNotEqualTo("123");
            assertThat(entityHolding(response, "customerName").path("customerName").asString())
                    .matches("^[A-Za-z]+ [A-Za-z]+ \\([0-9A-Z]{8}\\)$");
            assertThat(entityHolding(response, "email").path("email").asString()).isEqualTo("[REDACTED]");
            assertThat(entityHolding(response, "status").path("status").asString()).isEqualTo("ACTIVE");
        } finally {
            client.closeGracefully();
        }
    }

    @Test
    @DisplayName("a purpose absent from the configured list is refused and never reaches the orchestrator")
    void unknownPurposeIsRefusedBeforeTheOrchestrator() throws Exception {
        String token = mintToken(Set.of("investigator"), "not-a-configured-purpose", CASE_ID);
        McpSyncClient client = clientWithToken(token);
        try {
            McpSchema.CallToolResult result = callGetEntityContext(client, "123");

            assertThat(result.isError()).isEqualTo(Boolean.TRUE);
            assertThat(text(result)).contains("UNKNOWN_PURPOSE");
            assertThat(auditEvents).singleElement().satisfies(event -> {
                assertThat(event.policyDecision()).isEqualTo("DENY:UNKNOWN_PURPOSE");
                assertThat(event.sourceSystems()).isEmpty();
            });
        } finally {
            client.closeGracefully();
        }
    }

    @Test
    @DisplayName("two tokens with different case_id claims give the same subject different pseudonyms")
    void differentCaseIdsIsolateThePseudonym() throws Exception {
        String firstToken = mintToken(Set.of("investigator"), CONFIGURED_PURPOSE, CASE_ID);
        String secondToken = mintToken(Set.of("investigator"), CONFIGURED_PURPOSE, OTHER_CASE_ID);

        McpSyncClient first = clientWithToken(firstToken);
        McpSyncClient second = clientWithToken(secondToken);
        try {
            Identity inFirstScope = identity(text(callGetEntityContext(first, "123")));
            Identity inSecondScope = identity(text(callGetEntityContext(second, "123")));
            Identity inFirstScopeAgain = identity(text(callGetEntityContext(first, "123")));

            assertSamePerson(inFirstScopeAgain, inFirstScope);
            assertDifferentPerson(inSecondScope, inFirstScope);
        } finally {
            first.closeGracefully();
            second.closeGracefully();
        }
    }

    @Test
    @DisplayName("a caller without EXPOSE_SOURCE_NAMES sees aliased source names")
    void callerWithoutExposeCapabilitySeesAliasedSourceNames() throws Exception {
        String token = mintToken(Set.of("investigator"), CONFIGURED_PURPOSE, CASE_ID);
        McpSyncClient client = clientWithToken(token);
        try {
            McpSchema.CallToolResult result = callGetEntityContext(client, "123");
            assertThat(result.isError()).isNotEqualTo(Boolean.TRUE);
            String body = text(result);

            assertThat(body).doesNotContain("customer-api").doesNotContain("account-api")
                    .doesNotContain("order-api");
            assertAliasedAnswer(result);
        } finally {
            client.closeGracefully();
        }
    }

    @Test
    @DisplayName("a caller with EXPOSE_SOURCE_NAMES sees real source names in a scope listed in "
            + "dataprism.catalog.real-names-scopes")
    void callerWithExposeCapabilitySeesRealSourceNames() throws Exception {
        String token = mintToken(Set.of("privileged-investigator"), CONFIGURED_PURPOSE, CASE_ID);
        McpSyncClient client = clientWithToken(token);
        try {
            McpSchema.CallToolResult result = callGetEntityContext(client, "123");
            assertThat(result.isError()).isNotEqualTo(Boolean.TRUE);

            // Task 247: real names need the scope setting as well as the capability. The application is started
            // with dataprism.catalog.real-names-scopes naming this scope (task 254).
            assertThat(text(result)).contains("customer-api");
        } finally {
            client.closeGracefully();
        }
    }

    /**
     * The answer is a real one, labelled by aliases: three source labels, none a real name, each an
     * answered source in the audit trail, and the audit event records {@code names} = {@code ALIAS}.
     */
    private static void assertAliasedAnswer(McpSchema.CallToolResult result) {
        @SuppressWarnings("unchecked")
        Map<String, Object> sources = (Map<String, Object>) ((Map<String, Object>) result.structuredContent())
                .get("sources");
        assertThat(sources).hasSize(3);
        assertThat(sources.keySet()).allSatisfy(label -> assertThat(label).isNotBlank()
                .isNotIn("customer-api", "account-api", "order-api"));
        AuditEvent event = orchestratorEvent();
        assertThat(event.fieldDispositions()).containsEntry("names", "ALIAS");
        assertThat(event.sourceSystems()).contains("customer-api:ANSWERED");
    }

    /** The entity of the source that holds {@code field}: each source keeps its own record. */
    private static JsonNode entityHolding(JsonNode response, String field) {
        for (JsonNode source : response.path("sources")) {
            if (source.path("entity").has(field)) {
                return source.path("entity");
            }
        }
        return response.path("sources").path("none").path("entity");
    }

    @Test
    @DisplayName("the application's own security chain and metrics are in use, not the starter's")
    void applicationOwnSecurityChainAndMetricsAreInUse() {
        assertThat(context.getBeansOfType(org.springframework.security.web.SecurityFilterChain.class).keySet())
                .containsExactlyInAnyOrder("filterChain", "dataPrismMcpSecurityChain");
        assertThat(context.getBean(io.github.aindriub.dataprism.core.metrics.PrivacyMetrics.class))
                .isInstanceOf(MicrometerPrivacyMetrics.class);
        assertThat(context.containsBean("dataPrismCatchAllSecurityChain")).isFalse();
    }
}
