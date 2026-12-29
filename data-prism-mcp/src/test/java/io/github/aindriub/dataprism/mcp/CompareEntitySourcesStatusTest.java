package io.github.aindriub.dataprism.mcp;

import io.github.aindriub.dataprism.annotations.DataClassification;
import io.github.aindriub.dataprism.annotations.InternalIdentifier;
import io.github.aindriub.dataprism.annotations.LlmExposedModel;
import io.github.aindriub.dataprism.annotations.PrivacyAction;
import io.github.aindriub.dataprism.annotations.PrivacyNamespace;
import io.github.aindriub.dataprism.annotations.SensitiveData;
import io.github.aindriub.dataprism.audit.AuditRecorder;
import io.github.aindriub.dataprism.core.engine.DefaultFieldMetadataResolver;
import io.github.aindriub.dataprism.core.engine.JsonTreeScrubbingEngine;
import io.github.aindriub.dataprism.core.limits.InMemoryScopeBudget;
import io.github.aindriub.dataprism.core.limits.RequestLimits;
import io.github.aindriub.dataprism.core.metrics.PrivacyMetrics;
import io.github.aindriub.dataprism.core.model.Capability;
import io.github.aindriub.dataprism.core.model.PrivacyContext;
import io.github.aindriub.dataprism.core.model.PrivacyScopeType;
import io.github.aindriub.dataprism.core.model.PseudonymisationVersion;
import io.github.aindriub.dataprism.core.model.ScrubResult;
import io.github.aindriub.dataprism.core.policy.PrivacyProfiles;
import io.github.aindriub.dataprism.core.policy.ProfilePrivacyPolicyResolver;
import io.github.aindriub.dataprism.core.refusal.PrivacyRefusedException;
import io.github.aindriub.dataprism.core.spi.DataRequest;
import io.github.aindriub.dataprism.core.spi.DataSourceAdapter;
import io.github.aindriub.dataprism.core.spi.FieldMetadataResolver;
import io.github.aindriub.dataprism.core.spi.PassThroughIdentityResolver;
import io.github.aindriub.dataprism.core.spi.ScrubbingEngine;
import io.github.aindriub.dataprism.orchestration.DefaultContextOrchestrator;
import io.github.aindriub.dataprism.orchestration.NamespaceCorrelationService;
import io.github.aindriub.dataprism.orchestration.OrchestrationOptions;
import io.github.aindriub.dataprism.orchestration.ParameterFingerprinter;
import io.github.aindriub.dataprism.orchestration.SourceAliasing;
import io.github.aindriub.dataprism.orchestration.SourceCircuitBreaker;
import io.github.aindriub.dataprism.orchestration.SourceFanOut;
import io.github.aindriub.dataprism.orchestration.SourceFanOutOptions;
import io.github.aindriub.dataprism.orchestration.catalog.RealNamesPolicy;
import io.github.aindriub.dataprism.pseudonymisation.HmacSyntheticGenerator;
import io.github.aindriub.dataprism.pseudonymisation.HmacValueTokenSource;
import io.github.aindriub.dataprism.pseudonymisation.StaticSecretKeyProvider;
import io.github.aindriub.dataprism.pseudonymisation.vocabulary.Vocabulary;
import io.github.aindriub.dataprism.pseudonymisation.vocabulary.VocabularyRegistry;
import io.github.aindriub.dataprism.security.AuthenticatedCaller;
import io.github.aindriub.dataprism.security.AuthorizationService;
import io.github.aindriub.dataprism.security.CaseAuthorizer;
import io.github.aindriub.dataprism.security.ClientAllowlist;
import io.github.aindriub.dataprism.security.PurposeValidator;
import io.github.aindriub.dataprism.security.ScopeResolver;
import io.github.aindriub.dataprism.security.SecurityPolicy;
import io.github.aindriub.dataprism.validation.SensitivePatternValidator;
import io.modelcontextprotocol.spec.McpSchema;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.function.Supplier;

import static org.assertj.core.api.Assertions.assertThat;

/** {@code sources} says how every source that was asked answered, and nothing else about it. */
class CompareEntitySourcesStatusTest {

    private static final Clock CLOCK = Clock.fixed(Instant.parse("2026-01-01T00:00:00Z"), ZoneOffset.UTC);
    private static final StaticSecretKeyProvider KEYS =
            StaticSecretKeyProvider.of("development-only-key-not-for-any-real-data");
    private static final FieldMetadataResolver RESOLVER = new DefaultFieldMetadataResolver();
    private static final Vocabulary VOCABULARY = VocabularyRegistry.withBuiltIns().resolve("und");
    /** The name of the record the scrubber refuses. */
    private static final String REFUSE = "Refused Person";

    @LlmExposedModel
    private record Customer(
            @InternalIdentifier String id,
            @SensitiveData(classifications = DataClassification.PII, namespace = PrivacyNamespace.PERSON_NAME,
                    suggestedAction = PrivacyAction.SYNTHESIZE) String name) {
    }

    private static final Supplier<Customer> ANSWER = () -> new Customer("C-1", "Ann Quill");
    private static final Supplier<Customer> NOTHING = () -> null;
    private static final Supplier<Customer> FAIL = () -> {
        throw new IllegalStateException("synthetic outage");
    };
    private static final Supplier<Customer> REFUSED = () -> new Customer("C-1", REFUSE);
    private static final Supplier<Customer> SLOW = () -> {
        try {
            new CountDownLatch(1).await();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        return null;
    };

    @Test
    void everyStatusIsListedAndNothingElse() {
        Map<String, Supplier<Customer>> sources = new LinkedHashMap<>();
        sources.put("answered", ANSWER);
        sources.put("empty", NOTHING);
        sources.put("slow", SLOW);
        sources.put("broken", FAIL);
        sources.put("refused", REFUSED);

        World world = new World(sources);
        JsonNode body = world.compare();

        assertThat(statuses(body)).containsExactlyInAnyOrderEntriesOf(Map.of(
                world.alias("answered"), "ANSWERED",
                world.alias("empty"), "NO_DATA",
                world.alias("slow"), "TIMED_OUT",
                world.alias("broken"), "FAILED",
                world.alias("refused"), "REFUSED"));
        assertThat(body.get("sources").propertyNames())
                .containsExactlyElementsOf(new TreeSet<>(body.get("sources").propertyNames()));
        body.get("sources").forEach(entry -> assertThat(entry.propertyNames()).containsExactly("status"));
        assertThat(body.propertyNames())
                .containsExactly("entityType", "subject", "sources", "identity", "findings");
    }

    @Test
    void anAgreementStillShowsTheSourceThatTimedOut() {
        Map<String, Supplier<Customer>> sources = new LinkedHashMap<>();
        sources.put("source-a", ANSWER);
        sources.put("source-b", ANSWER);
        sources.put("source-c", SLOW);

        World world = new World(sources);
        JsonNode body = world.compare();

        assertThat(body.get("findings")).singleElement()
                .satisfies(finding -> assertThat(finding.get("kind").asString()).isEqualTo("CONSISTENT"));
        assertThat(statuses(body)).containsEntry(world.alias("source-c"), "TIMED_OUT").hasSize(3);
    }

    @Test
    void oneAnswerOfThreeShowsTheOtherTwo() {
        Map<String, Supplier<Customer>> sources = new LinkedHashMap<>();
        sources.put("source-a", ANSWER);
        sources.put("source-b", NOTHING);
        sources.put("source-c", FAIL);

        World world = new World(sources);

        assertThat(statuses(world.compare())).containsExactlyInAnyOrderEntriesOf(Map.of(
                world.alias("source-a"), "ANSWERED",
                world.alias("source-b"), "NO_DATA",
                world.alias("source-c"), "FAILED"));
    }

    @Test
    void labelsAreThoseOfGetEntityContextAndOfTheAgreementGroups() {
        for (boolean realNames : new boolean[] {false, true}) {
            Map<String, Supplier<Customer>> sources = new LinkedHashMap<>();
            sources.put("source-a", ANSWER);
            sources.put("source-b", () -> new Customer("C-1", "Bea Holt"));

            World world = new World(sources, realNames);
            JsonNode body = world.compare();

            List<String> expected = realNames ? List.of("source-a", "source-b")
                    : List.of(world.alias("source-a"), world.alias("source-b"));
            assertThat(body.get("sources").propertyNames()).containsExactlyInAnyOrderElementsOf(expected)
                    .containsExactlyElementsOf(world.context().get("sources").propertyNames());
            List<String> grouped = new ArrayList<>();
            body.get("findings").get(0).get("agreementGroups")
                    .forEach(group -> group.forEach(label -> grouped.add(label.asString())));
            assertThat(grouped).containsExactlyInAnyOrderElementsOf(expected);
        }
    }

    @Test
    void aSourceNoRoleGrantsIsNotListed() {
        Map<String, Supplier<Customer>> sources = new LinkedHashMap<>();
        sources.put("public-news", ANSWER);
        sources.put("hr-pay", ANSWER);

        World world = new World(sources, false, "public-*");
        JsonNode body = world.compare();

        assertThat(statuses(body)).containsExactly(Map.entry(world.alias("public-news"), "ANSWERED"));
        assertThat(world.fetched).containsExactly("public-news");
    }

    private static Map<String, String> statuses(JsonNode body) {
        Map<String, String> statuses = new LinkedHashMap<>();
        body.get("sources").properties()
                .forEach(e -> statuses.put(e.getKey(), e.getValue().get("status").asString()));
        return statuses;
    }

    /** A real orchestrator behind both entity tools, over one record a source. */
    private static final class World {
        final List<String> fetched = new CopyOnWriteArrayList<>();
        private final SourceAliasing aliasing = new SourceAliasing(new HmacValueTokenSource(KEYS));
        private final List<PrivacyContext> contexts = new ArrayList<>();
        private final DefaultContextOrchestrator orchestrator;
        private final AuthorizationService authorization;
        private final ScopeResolver scopes = new ScopeResolver(
                PseudonymisationVersion.HMAC_SHA256_V1.withKey("v1").withVocabulary(VOCABULARY.id()),
                Duration.ofHours(1), new PurposeValidator(Set.of("test")), CaseAuthorizer.tokenTrusted());
        private final AuditRecorder audit = new AuditRecorder(event -> { }, CLOCK, "test-382");
        private final AuthenticatedCaller caller =
                new AuthenticatedCaller("principal-1", "client-1", Set.of("operator"), "test", "case-1", null);

        World(Map<String, Supplier<Customer>> sources) {
            this(sources, false);
        }

        World(Map<String, Supplier<Customer>> sources, boolean realNames) {
            this(sources, realNames, "*");
        }

        World(Map<String, Supplier<Customer>> sources, boolean realNames, String granted) {
            List<DataSourceAdapter<?>> adapters = new ArrayList<>();
            sources.forEach((name, record) -> adapters.add(adapter(name, record)));
            ScrubbingEngine real = engine();
            ScrubbingEngine scrubber = (source, context) -> {
                contexts.add(context);
                if (((Customer) source).name().equals(REFUSE)) {
                    throw new PrivacyRefusedException("SYNTHETIC_REFUSAL", "$", "refused by the test");
                }
                return real.scrub(source, context);
            };
            RequestLimits d = RequestLimits.DEFAULT;
            var limits = new RequestLimits(d.maxSources(), d.maxRecords(), d.maxResponseBytes(),
                    Duration.ofSeconds(2), d.maxConcurrency(), d.scopeReadBudget(), d.requestTimeout(),
                    d.scopeTotalReadBudget());
            OrchestrationOptions options = OrchestrationOptions.defaults();
            if (realNames) {
                options = options.withRealNames(new RealNamesPolicy(List.of("*")));
            }
            orchestrator = new DefaultContextOrchestrator(adapters, scrubber, RESOLVER,
                    List.of(new SensitivePatternValidator()), (subjectId, namespace, context) -> "SUBJ-1",
                    new ParameterFingerprinter(KEYS), audit, new PassThroughIdentityResolver(),
                    new SourceFanOut(SourceCircuitBreaker.disabled(), Clock.systemUTC(),
                            SourceFanOutOptions.defaults()),
                    new InMemoryScopeBudget(), limits, new NamespaceCorrelationService(RESOLVER), aliasing,
                    PrivacyMetrics.none(), options);
            Set<String> capabilities = new TreeSet<>(Set.of(Capability.GET_ENTITY_CONTEXT,
                    Capability.COMPARE_ENTITY_SOURCES));
            if (realNames) {
                capabilities.add(Capability.EXPOSE_SOURCE_NAMES);
            }
            authorization = new AuthorizationService(new SecurityPolicy(Set.of("test"),
                    Map.of("operator", capabilities), Map.of("operator", Set.of(granted))),
                    "DEFAULT", PrivacyScopeType.CASE, ClientAllowlist.unrestricted());
        }

        /** Valid once a call has scrubbed a record. */
        String alias(String source) {
            return aliasing.aliasFor(source, contexts.getFirst());
        }

        JsonNode compare() {
            var tool = new CompareEntitySourcesTool(orchestrator, authorization, scopes, PrivacyMetrics.none(),
                    audit, CLOCK, caller, ToolOptions.defaults().noAdmission().build());
            return body(tool.specification(), CompareEntitySourcesTool.NAME);
        }

        JsonNode context() {
            var tool = new GetEntityContextTool(orchestrator, authorization, scopes, PrivacyMetrics.none(),
                    audit, CLOCK, caller, ToolOptions.defaults().noAdmission().build());
            return body(tool.specification(), GetEntityContextTool.NAME);
        }

        private static JsonNode body(io.modelcontextprotocol.server.McpServerFeatures.SyncToolSpecification tool,
                                     String name) {
            McpSchema.CallToolResult result = tool.callHandler().apply(null, new McpSchema.CallToolRequest(
                    name, Map.of("entityType", "CUSTOMER", "subjectId", "C-1")));
            String text = ((McpSchema.TextContent) result.content().getFirst()).text();
            assertThat(result.isError()).as(text).isNotEqualTo(Boolean.TRUE);
            return DataPrismObjectMapper.create().readTree(text);
        }

        private DataSourceAdapter<Customer> adapter(String name, Supplier<Customer> record) {
            return new DataSourceAdapter<>() {
                @Override
                public String sourceName() {
                    return name;
                }

                @Override
                public Class<Customer> responseType() {
                    return Customer.class;
                }

                @Override
                public Customer fetch(DataRequest request) {
                    fetched.add(name);
                    return record.get();
                }
            };
        }

        private static ScrubbingEngine engine() {
            try (InputStream profiles = JsonTreeScrubbingEngine.class
                    .getResourceAsStream("/privacy-profiles-default.yaml")) {
                return new JsonTreeScrubbingEngine(RESOLVER,
                        new ProfilePrivacyPolicyResolver(PrivacyProfiles.fromYaml(profiles)),
                        new HmacSyntheticGenerator(KEYS, VOCABULARY),
                        new HmacValueTokenSource(KEYS));
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
        }
    }
}
