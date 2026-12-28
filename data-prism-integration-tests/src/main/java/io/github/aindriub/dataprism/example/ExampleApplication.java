package io.github.aindriub.dataprism.example;

import io.github.aindriub.dataprism.audit.AuditRecorder;
import io.github.aindriub.dataprism.audit.AuditedEntityTypes;
import io.github.aindriub.dataprism.audit.sink.Slf4jAuditSink;
import io.github.aindriub.dataprism.core.model.Capability;
import io.github.aindriub.dataprism.core.metrics.PrivacyMetrics;
import io.github.aindriub.dataprism.core.model.PrivacyScopeType;
import io.github.aindriub.dataprism.mcp.CorrelationRequirement;
import io.github.aindriub.dataprism.mcp.DataPrismMcpServer;
import io.github.aindriub.dataprism.mcp.ToolOptions;
import io.github.aindriub.dataprism.security.AuthenticatedCaller;
import io.github.aindriub.dataprism.security.AuthorizationService;
import io.github.aindriub.dataprism.security.CaseAuthorizer;
import io.github.aindriub.dataprism.security.ClientAllowlist;
import io.github.aindriub.dataprism.security.PurposeValidator;
import io.github.aindriub.dataprism.security.ScopeResolver;
import io.github.aindriub.dataprism.security.SecurityPolicy;
import io.github.aindriub.dataprism.security.ToolAdmission;
import io.modelcontextprotocol.server.McpSyncServer;

import java.io.FilterInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Runs the MCP server on stdio.
 *
 * <p>Under stdio transport, standard output <em>is</em> the protocol: one stray
 * {@code System.out.println}, banner or console appender corrupts the JSON-RPC
 * stream, and the failure looks like a client parse error rather than a logging
 * mistake. Everything diagnostic goes to stderr, which is what
 * {@code simplelogger.properties} pins.
 *
 * <p>stdio cannot carry a per-request identity, so every call on this transport
 * is attributed to one development caller — explicitly acknowledged as such via
 * {@link DataPrismMcpServer#stdio}'s {@code singlePrincipalDevelopmentMode}
 * argument, never a default a caller could reach by omission. That caller holds
 * {@code GET_ENTITY_CONTEXT} and {@code COMPARE_ENTITY_SOURCES}, and nothing
 * more: no {@code EXPOSE_SOURCE_NAMES}, so this example shows the same
 * scope-local source aliases a real deployment would show a caller not granted
 * that capability.
 */
public final class ExampleApplication {

    private static final String DEVELOPMENT_PURPOSE = "demonstration";
    private static final String DEVELOPMENT_CASE = "CASE-DEMO-1";
    private static final String DEVELOPMENT_ROLE = "developer";
    /** The longest page link the served {@code page} argument allows: the default {@code dataprism.links.max-length}. */
    private static final int PAGE_MAX_LENGTH = 1024;

    /**
     * The one profile name that refuses stdio. Matched case-insensitively
     * against a comma-separated list, the same shape Spring itself accepts for
     * {@code spring.profiles.active} — this launcher reads that convention
     * directly rather than starting a Spring context to ask it, which would put
     * a banner on the stream stdio's own protocol occupies.
     */
    private static final String PRODUCTION_PROFILE = "production";

    private ExampleApplication() {
    }

    public static void main(String[] args) throws InterruptedException {
        // The MCP stdio shutdown sequence: the client closes stdin and waits for the server to exit,
        // signalling only if it does not. The inbound guard reads System.in when the server is built,
        // so the EOF watcher must be installed first.
        CountDownLatch inputEnded = new CountDownLatch(1);
        System.setIn(new EndOfInputSignal(System.in, inputEnded));
        McpSyncServer server = buildServer(activeProfiles());

        AtomicBoolean closed = new AtomicBoolean();
        Runnable closeOnce = () -> {
            if (closed.compareAndSet(false, true)) {
                server.closeGracefully();
            }
        };
        Runtime.getRuntime().addShutdownHook(new Thread(closeOnce));
        System.err.println("data-prism listening on stdio; tools: get_entity_context, compare_entity_sources, "
                + "list_sources, describe_source");

        inputEnded.await();
        closeOnce.run();
        System.exit(0);
    }

    /** Counts down once the wrapped stream reaches end of input or faults, which the guard treats as end of input. */
    private static final class EndOfInputSignal extends FilterInputStream {
        private final CountDownLatch ended;

        EndOfInputSignal(InputStream in, CountDownLatch ended) {
            super(in);
            this.ended = ended;
        }

        @Override
        public int read() throws IOException {
            try {
                int b = super.read();
                if (b < 0) {
                    ended.countDown();
                }
                return b;
            } catch (IOException e) {
                ended.countDown();
                throw e;
            }
        }

        @Override
        public int read(byte[] b, int off, int len) throws IOException {
            try {
                int n = super.read(b, off, len);
                if (n < 0) {
                    ended.countDown();
                }
                return n;
            } catch (IOException e) {
                ended.countDown();
                throw e;
            }
        }
    }

    /**
     * Everything {@link #main} does except watch stdin, register the shutdown hook and
     * wait for end of input — visible for {@code StdioProductionProfileTest}, which
     * wants the server (or the refusal) without a launcher that never returns.
     *
     * @throws io.github.aindriub.dataprism.security.SecurityRefusedException with code
     *                                  {@code STDIO_DEVELOPMENT_ONLY} when {@code activeProfiles}
     *                                  names the production profile
     */
    static McpSyncServer buildServer(String activeProfiles) {
        DataPrismAssembly assembly = DataPrismAssembly.standard();

        SecurityPolicy policy = shippedSecurityPolicy();
        AuthorizationService authorizationService =
                new AuthorizationService(policy, "DEFAULT", PrivacyScopeType.INVESTIGATION, ClientAllowlist.unrestricted());
        ScopeResolver scopeResolver = new ScopeResolver(assembly.pseudonymisationVersion(), Duration.ofHours(8),
                new PurposeValidator(Set.of(DEVELOPMENT_PURPOSE)), CaseAuthorizer.tokenTrusted());
        AuthenticatedCaller developmentCaller = new AuthenticatedCaller("stdio-development", "stdio-development",
                Set.of(DEVELOPMENT_ROLE), DEVELOPMENT_PURPOSE, DEVELOPMENT_CASE, null);
        AuditRecorder toolAudit = new AuditRecorder(new Slf4jAuditSink(), assembly.clock(), "example-1-mcp");

        return DataPrismMcpServer.stdio(assembly.orchestrator(), authorizationService,
                scopeResolver, developmentCaller, true, isProductionProfile(activeProfiles),
                PrivacyMetrics.none(), toolAudit, assembly.clock(), ToolOptions.defaults()
                        .admission(ToolAdmission.none(), assembly.parameterFingerprinter())
                        .correlationRequirement(CorrelationRequirement.OPTIONAL)
                        .entityTypes(AuditedEntityTypes.of(List.of("CUSTOMER")))
                        .build(),
                assembly.catalogQueries(), PAGE_MAX_LENGTH, false);
    }

    /**
     * The shipped stdio development policy: one role, {@code developer}, holding
     * exactly {@link Capability#GET_ENTITY_CONTEXT},
     * {@link Capability#COMPARE_ENTITY_SOURCES}, {@link Capability#LIST_SOURCES} and
     * {@link Capability#DESCRIBE_SOURCE} — never
     * {@link Capability#EXPOSE_SOURCE_NAMES}. A named factory rather than a
     * value built inline in {@link #buildServer}, so {@code ShippedDefaultsTest}
     * can assert on the same policy {@code main} actually runs, instead of a
     * lookalike the test builds itself.
     */
    static SecurityPolicy shippedSecurityPolicy() {
        return new SecurityPolicy(Set.of(DEVELOPMENT_PURPOSE),
                Map.of(DEVELOPMENT_ROLE, Set.of(Capability.GET_ENTITY_CONTEXT, Capability.COMPARE_ENTITY_SOURCES,
                        Capability.LIST_SOURCES, Capability.DESCRIBE_SOURCE)),
                Map.of(DEVELOPMENT_ROLE, Set.of("*")));
    }

    /**
     * {@code spring.profiles.active} read the way the JVM itself would set it —
     * a system property, falling back to the environment variable Spring
     * documents for the same purpose — without touching a Spring API, since
     * nothing here is a Spring application.
     */
    private static String activeProfiles() {
        String systemProperty = System.getProperty("spring.profiles.active");
        if (systemProperty != null && !systemProperty.isBlank()) {
            return systemProperty;
        }
        return System.getenv("SPRING_PROFILES_ACTIVE");
    }

    /** Visible for {@code StdioProductionProfileTest}. */
    static boolean isProductionProfile(String activeProfiles) {
        if (activeProfiles == null || activeProfiles.isBlank()) {
            return false;
        }
        for (String profile : activeProfiles.split(",")) {
            if (profile.trim().equalsIgnoreCase(PRODUCTION_PROFILE)) {
                return true;
            }
        }
        return false;
    }
}
