package io.github.aindriub.dataprism.connectors.rest.declared;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import io.github.aindriub.dataprism.annotations.DataPrismSource;
import io.github.aindriub.dataprism.audit.AuditRecorder;
import io.github.aindriub.dataprism.core.engine.DefaultFieldMetadataResolver;
import io.github.aindriub.dataprism.core.engine.JsonTreeScrubbingEngine;
import io.github.aindriub.dataprism.core.limits.InMemoryScopeBudget;
import io.github.aindriub.dataprism.core.limits.RequestLimits;
import io.github.aindriub.dataprism.core.metrics.PrivacyMetrics;
import io.github.aindriub.dataprism.core.model.InvestigationContext;
import io.github.aindriub.dataprism.core.model.PrivacyContext;
import io.github.aindriub.dataprism.core.model.PrivacyScopeType;
import io.github.aindriub.dataprism.core.model.PseudonymisationVersion;
import io.github.aindriub.dataprism.core.model.SourceGrant;
import io.github.aindriub.dataprism.core.policy.PrivacyProfiles;
import io.github.aindriub.dataprism.core.policy.ProfilePrivacyPolicyResolver;
import io.github.aindriub.dataprism.core.spi.DataSourceAdapter;
import io.github.aindriub.dataprism.core.spi.PassThroughIdentityResolver;
import io.github.aindriub.dataprism.orchestration.DefaultContextOrchestrator;
import io.github.aindriub.dataprism.orchestration.NamespaceCorrelationService;
import io.github.aindriub.dataprism.orchestration.OrchestrationOptions;
import io.github.aindriub.dataprism.orchestration.ParameterFingerprinter;
import io.github.aindriub.dataprism.orchestration.SourceAliasing;
import io.github.aindriub.dataprism.orchestration.SourceCircuitBreaker;
import io.github.aindriub.dataprism.orchestration.SourceFanOut;
import io.github.aindriub.dataprism.orchestration.SourceFanOutOptions;
import io.github.aindriub.dataprism.pseudonymisation.HmacSyntheticGenerator;
import io.github.aindriub.dataprism.pseudonymisation.HmacValueTokenSource;
import io.github.aindriub.dataprism.pseudonymisation.StaticSecretKeyProvider;
import io.github.aindriub.dataprism.pseudonymisation.vocabulary.VocabularyRegistry;
import io.github.aindriub.dataprism.validation.RawValueLeakValidator;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

/** An in-test source and the plumbing around it; every value here is invented. */
final class Harness implements AutoCloseable {

    static final String LOAN_JSON = "{\"loanId\":\"L-1\",\"borrower\":\"Alice Raw\",\"status\":\"ACTIVE\"}";
    private static final Clock CLOCK = Clock.fixed(Instant.parse("2026-01-01T00:00:00Z"), ZoneOffset.UTC);
    private static final StaticSecretKeyProvider KEYS =
            StaticSecretKeyProvider.of("task-278-declared-source-test-key-not-for-any-real-data");

    record Seen(String method, String rawPath, String rawQuery, com.sun.net.httpserver.Headers headers, String body) {
    }

    final HttpServer server;
    final List<Seen> seen = java.util.Collections.synchronizedList(new ArrayList<>());
    volatile int status = 200;
    volatile String responseBody = LOAN_JSON;
    /** While set, no answer is sent until it is counted down; {@link #close()} does that. */
    volatile CountDownLatch hold;
    private final ExecutorService threads = Executors.newVirtualThreadPerTaskExecutor();

    Harness() {
        try {
            server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
        server.createContext("/", this::handle);
        // A held exchange must not keep the next one from arriving.
        server.setExecutor(threads);
        server.start();
    }

    private void handle(HttpExchange exchange) throws IOException {
        String body = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
        seen.add(new Seen(exchange.getRequestMethod(), exchange.getRequestURI().getRawPath(),
                exchange.getRequestURI().getRawQuery(), exchange.getRequestHeaders(), body));
        try {
            CountDownLatch held = hold;
            if (held != null) {
                held.await(30, TimeUnit.SECONDS);
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        byte[] out = responseBody.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().add("Content-Type", "application/json");
        exchange.sendResponseHeaders(status, status == 404 ? -1 : out.length);
        if (status != 404) {
            try (OutputStream stream = exchange.getResponseBody()) {
                stream.write(out);
            }
        }
        exchange.close();
    }

    String baseUrl() {
        return "http://127.0.0.1:" + server.getAddress().getPort();
    }

    @Override
    public void close() {
        CountDownLatch held = hold;
        if (held != null) {
            held.countDown();
        }
        server.stop(0);
        threads.shutdownNow();
    }

    /** A runner that registers exactly these declarations and sets each source's settings to this server. */
    ApplicationContextRunner runner(Class<?>... declared) {
        return runnerFor(List.of(declared), "2s");
    }

    ApplicationContextRunner runnerFor(Collection<Class<?>> declared, String timeout) {
        return runnerFor(declared, timeout, null);
    }

    /** As above; {@code perCall} sees each interface-route call's client builder, ahead of the guard. */
    ApplicationContextRunner runnerFor(Collection<Class<?>> declared, String timeout,
            java.util.function.Consumer<org.springframework.web.client.RestClient.Builder> perCall) {
        ApplicationContextRunner runner = new ApplicationContextRunner()
                .withInitializer(context -> context.addBeanFactoryPostProcessor(new DeclaredSourcesRegistrar(
                        context.getEnvironment(), context, List.copyOf(declared), perCall)))
                .withPropertyValues("dataprism.transport.fixture-development=true");
        for (Class<?> type : declared) {
            String name = type.getAnnotation(DataPrismSource.class).name();
            runner = runner.withPropertyValues("dataprism.sources." + name + ".base-url=" + baseUrl(),
                    "dataprism.sources." + name + ".timeout=" + timeout);
        }
        return runner;
    }

    @SuppressWarnings({"unchecked", "rawtypes"})
    static List<DataSourceAdapter<?>> adapters(org.springframework.context.ApplicationContext context) {
        return new ArrayList<DataSourceAdapter<?>>((Collection) context.getBeansOfType(DataSourceAdapter.class).values());
    }

    static DefaultContextOrchestrator orchestrator(Collection<? extends DataSourceAdapter<?>> adapters,
            RequestLimits limits) {
        var resolver = new DefaultFieldMetadataResolver();
        var synthetics = new HmacSyntheticGenerator(KEYS, VocabularyRegistry.withBuiltIns().resolve("und"));
        var tokens = new HmacValueTokenSource(KEYS);
        var policy = policy();
        return new DefaultContextOrchestrator(List.copyOf(adapters),
                new JsonTreeScrubbingEngine(resolver, policy, synthetics, tokens), resolver,
                List.of(new RawValueLeakValidator()), synthetics, new ParameterFingerprinter(KEYS),
                new AuditRecorder(event -> { }, CLOCK, "test-278"), new PassThroughIdentityResolver(),
                new SourceFanOut(SourceCircuitBreaker.disabled(), CLOCK, SourceFanOutOptions.defaults()),
                new InMemoryScopeBudget(), limits, new NamespaceCorrelationService(resolver),
                new SourceAliasing(tokens), PrivacyMetrics.none(), OrchestrationOptions.defaults());
    }

    private static ProfilePrivacyPolicyResolver policy() {
        try (var input = Harness.class.getResourceAsStream("/privacy-profiles-default.yaml")) {
            return new ProfilePrivacyPolicyResolver(PrivacyProfiles.fromYaml(input));
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    static PrivacyContext privacy() {
        return new PrivacyContext("SCOPE-1", PrivacyScopeType.INVESTIGATION, "DEFAULT", "investigation",
                Instant.parse("2030-01-01T00:00:00Z"), PseudonymisationVersion.HMAC_SHA256_V1.withKey("v1")
                        .withVocabulary(VocabularyRegistry.withBuiltIns().resolve("und").id()));
    }

    static InvestigationContext caller() {
        return new InvestigationContext("investigator-1", "client-1", "CASE-1", Set.of(), SourceGrant.of(Set.of("*")));
    }
}
