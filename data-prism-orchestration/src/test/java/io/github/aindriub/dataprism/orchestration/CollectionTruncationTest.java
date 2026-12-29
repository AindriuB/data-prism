package io.github.aindriub.dataprism.orchestration;

import io.github.aindriub.dataprism.annotations.Chainable;
import io.github.aindriub.dataprism.annotations.DataClassification;
import io.github.aindriub.dataprism.annotations.InternalIdentifier;
import io.github.aindriub.dataprism.annotations.LlmExposedModel;
import io.github.aindriub.dataprism.annotations.NonSensitive;
import io.github.aindriub.dataprism.annotations.PrivacyAction;
import io.github.aindriub.dataprism.annotations.PrivacyNamespace;
import io.github.aindriub.dataprism.annotations.SensitiveData;
import io.github.aindriub.dataprism.audit.AuditEvent;
import io.github.aindriub.dataprism.audit.AuditRecorder;
import io.github.aindriub.dataprism.core.engine.DefaultFieldMetadataResolver;
import io.github.aindriub.dataprism.core.engine.JsonTreeScrubbingEngine;
import io.github.aindriub.dataprism.core.limits.InMemoryScopeBudget;
import io.github.aindriub.dataprism.core.limits.RequestLimits;
import io.github.aindriub.dataprism.core.limits.ScopeBudget;
import io.github.aindriub.dataprism.core.link.InMemoryLinkAttemptLimiter;
import io.github.aindriub.dataprism.core.link.LinkAttemptGate;
import io.github.aindriub.dataprism.core.link.LinkCodec;
import io.github.aindriub.dataprism.core.link.LinkKeys;
import io.github.aindriub.dataprism.core.link.LinkSettings;
import io.github.aindriub.dataprism.core.metrics.PrivacyMetrics;
import io.github.aindriub.dataprism.core.model.InvestigationContext;
import io.github.aindriub.dataprism.core.model.PrivacyContext;
import io.github.aindriub.dataprism.core.model.PrivacyScopeType;
import io.github.aindriub.dataprism.core.model.PseudonymisationVersion;
import io.github.aindriub.dataprism.core.model.SourceGrant;
import io.github.aindriub.dataprism.core.policy.PrivacyProfile;
import io.github.aindriub.dataprism.core.policy.PrivacyProfiles;
import io.github.aindriub.dataprism.core.policy.ProfilePrivacyPolicyResolver;
import io.github.aindriub.dataprism.core.refusal.PrivacyRefusedException;
import io.github.aindriub.dataprism.core.model.Capability;
import io.github.aindriub.dataprism.core.spi.DataRequest;
import io.github.aindriub.dataprism.core.spi.DataSourceAdapter;
import io.github.aindriub.dataprism.core.spi.IdentityResolver;
import io.github.aindriub.dataprism.core.spi.KeyNamespace;
import io.github.aindriub.dataprism.core.spi.KeyResolver;
import io.github.aindriub.dataprism.core.spi.PassThroughIdentityResolver;
import io.github.aindriub.dataprism.core.spi.ResolutionContext;
import io.github.aindriub.dataprism.core.spi.SourceDescription;
import io.github.aindriub.dataprism.orchestration.catalog.RealNamesPolicy;
import io.github.aindriub.dataprism.orchestration.catalog.SourceVisibility;
import io.github.aindriub.dataprism.orchestration.links.IssuedLink;
import io.github.aindriub.dataprism.orchestration.links.KeyResolvers;
import io.github.aindriub.dataprism.orchestration.links.ResolverInvoker;
import io.github.aindriub.dataprism.orchestration.truncation.TruncationMarker;
import io.github.aindriub.dataprism.orchestration.truncation.TruncationReason;
import io.github.aindriub.dataprism.pseudonymisation.HmacValueTokenSource;
import io.github.aindriub.dataprism.pseudonymisation.StaticSecretKeyProvider;
import io.github.aindriub.dataprism.validation.LlmResponseValidator;
import io.github.aindriub.dataprism.validation.RawValueLeakValidator;
import io.github.aindriub.dataprism.validation.SensitivePatternValidator;
import io.github.aindriub.dataprism.validation.ValidationResult;
import io.github.aindriub.dataprism.validation.Violation;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.stream.IntStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;

/** An over-large source is cut after validation, with a page link, or refused alone (task 340). */
@Timeout(value = 60, threadMode = Timeout.ThreadMode.SEPARATE_THREAD)
public class CollectionTruncationTest {

    public static final JsonMapper MAPPER = JsonMapper.builder().build();
    public static final Instant NOW = Instant.parse("2026-10-09T12:00:00Z");

    @LlmExposedModel
    public record Mark(@NonSensitive(reason = "test") String mark) {
    }

    @LlmExposedModel
    public record Scan(
            @InternalIdentifier @Chainable(keyNamespace = "depot-ref") String depot,
            @NonSensitive(reason = "test") String code,
            @SensitiveData(classifications = DataClassification.PII, namespace = PrivacyNamespace.PERSON_NAME,
                    suggestedAction = PrivacyAction.SYNTHESIZE) String courier,
            @NonSensitive(reason = "test") List<Mark> marks) {
    }

    @LlmExposedModel
    public record Delivery(@InternalIdentifier @Chainable(keyNamespace = "parcel-ref") String id,
                           @NonSensitive(reason = "test") String title,
                           @NonSensitive(reason = "test") List<Scan> scans) {
    }

    @LlmExposedModel
    public record Depot(@NonSensitive(reason = "test") String region) {
    }

    public static Scan scan(int i, int marks) {
        return new Scan("DEPOT-KEY-" + (1000 + i), "code-" + i, "Courier Secretname" + i,
                IntStream.range(0, marks).mapToObj(m -> new Mark("mark-" + i + "-" + m)).toList());
    }

    public static Delivery delivery(int scans) {
        return new Delivery("PARCEL-KEY-1", "a delivery",
                IntStream.range(0, scans).mapToObj(i -> scan(i, 0)).toList());
    }

    /** A real engine over record sources, with links and follow on unless turned off. */
    public static final class Rig {
        public static final String SCOPE = "SCOPE-1";
        public static final String LINK_KEY_ID = "link-key";

        public final Map<String, Object> data = new ConcurrentHashMap<>();
        public final Map<String, Object> byKey = new ConcurrentHashMap<>();
        public final List<DataRequest> requests = new CopyOnWriteArrayList<>();
        public final List<AuditEvent> audit = new CopyOnWriteArrayList<>();
        public final List<String> expanded = new CopyOnWriteArrayList<>();
        public final List<LlmResponseValidator> validators = new ArrayList<>(
                List.of(new RawValueLeakValidator(), new SensitivePatternValidator()));
        private final List<DataSourceAdapter<?>> adapters = new ArrayList<>();
        public final List<KeyResolver> resolvers = new ArrayList<>();
        public final StaticSecretKeyProvider secrets =
                StaticSecretKeyProvider.of("development-only-key-not-for-any-real-data");
        public final LinkKeys keys = new LinkKeys(id -> id.equals(LINK_KEY_ID)
                ? "link-key-material-0123456789abcdef0123456789".getBytes() : secrets.secret(id),
                LINK_KEY_ID, "pseudo-key");
        public final InMemoryLinkAttemptLimiter limiter = new InMemoryLinkAttemptLimiter(3, Duration.ofMinutes(10),
                Clock.fixed(NOW, ZoneId.of("UTC")));
        public ScopeBudget budget = new InMemoryScopeBudget();
        public SourceVisibility visibility = SourceVisibility.allowAll();
        public volatile Instant now = NOW;
        public boolean links = true;
        public boolean scopeEndKnown = true;
        public String scope = SCOPE;
        public String principal = "investigator-1";
        public int maxLength = 1024;
        public int perRecords = 5;
        public int perBytes = 64 * 1024;
        public int maxRecords = 500;
        public int maxBytes = 512 * 1024;
        public int subjectBudget = 1000;
        public int totalBudget = 50_000;

        private final Clock clock = new Clock() {
            @Override
            public ZoneId getZone() {
                return ZoneId.of("UTC");
            }

            @Override
            public Clock withZone(ZoneId zone) {
                return this;
            }

            @Override
            public Instant instant() {
                return now;
            }
        };

        public Rig source(String name, Object record, String... inputKeys) {
            data.put(name, record);
            List<KeyNamespace> inputs = java.util.Arrays.stream(inputKeys).map(KeyNamespace::new).toList();
            SourceDescription description = new SourceDescription(Set.of(), null, null, inputs, null, null, Map.of());
            Class<?> type = record.getClass();
            adapters.add(new DataSourceAdapter<Object>() {
                @Override
                public String sourceName() {
                    return name;
                }

                @Override
                @SuppressWarnings("unchecked")
                public Class<Object> responseType() {
                    return (Class<Object>) type;
                }

                @Override
                public Object fetch(DataRequest request) {
                    requests.add(request);
                    Object keyed = byKey.get(name + "|" + request.subjectId());
                    return keyed != null ? keyed : data.get(name);
                }

                @Override
                public SourceDescription description() {
                    return description;
                }
            });
            return this;
        }

        /** Stops the named source declaring any input namespace. */
        public Rig redeclare(String name, String... inputKeys) {
            Object record = data.get(name);
            adapters.removeIf(a -> a.sourceName().equals(name));
            return source(name, record, inputKeys);
        }

        public Rig resolver(String from, String to, List<String> keys) {
            resolvers.add(new KeyResolver() {
                @Override
                public String name() {
                    return "resolve-" + to;
                }

                @Override
                public KeyNamespace from() {
                    return new KeyNamespace(from);
                }

                @Override
                public KeyNamespace to() {
                    return new KeyNamespace(to);
                }

                @Override
                public Resolution resolve(String key, ResolutionContext context, int maxResults) {
                    return new Resolution(keys, false);
                }
            });
            return this;
        }

        public LinkCodec codec() {
            return new LinkCodec(new LinkSettings(LINK_KEY_ID, Optional.of(Duration.ofMinutes(30)), maxLength, true,
                    Duration.ofSeconds(5)), keys, clock);
        }

        public PrivacyContext context() {
            return new PrivacyContext(scope, PrivacyScopeType.CASE, "DEFAULT", "test",
                    scopeEndKnown ? Instant.parse("2030-01-01T00:00:00Z") : null,
                    PseudonymisationVersion.HMAC_SHA256_V1);
        }

        public InvestigationContext caller() {
            return new InvestigationContext(principal, "client-1", "CASE-1", Set.of(Capability.EXPOSE_SOURCE_NAMES),
                    SourceGrant.of(Set.of("*")));
        }

        public DefaultContextOrchestrator orchestrator() {
            var resolver = new DefaultFieldMetadataResolver();
            var scrubber = new JsonTreeScrubbingEngine(resolver,
                    new ProfilePrivacyPolicyResolver(profiles()),
                    (subject, namespace, context) -> "Synthetic Person");
            OrchestrationOptions options = OrchestrationOptions.defaults().withVisibility(visibility)
                    .withRealNames(new RealNamesPolicy(List.of(SCOPE, "SCOPE-2")));
            KeyResolvers declared = new KeyResolvers(resolvers);
            if (links) {
                options = options
                        .withLinks(new OrchestrationOptions.LinkIssuing(codec(), 50, declared, Map.of(), clock))
                        .withFollow(OrchestrationOptions.FollowSettings.of(new LinkAttemptGate(codec(), limiter),
                                keys, declared, new ResolverInvoker(PrivacyMetrics.none())));
            }
            PassThroughIdentityResolver same = new PassThroughIdentityResolver();
            IdentityResolver identities = new IdentityResolver() {
                @Override
                public CanonicalId resolve(SourceRef ref) {
                    return same.resolve(ref);
                }

                @Override
                public List<SourceRef> expand(CanonicalId id, List<String> sourceNames) {
                    expanded.add(id.value());
                    return same.expand(id, sourceNames);
                }
            };
            return new DefaultContextOrchestrator(adapters, scrubber, resolver, validators,
                    (subjectId, namespace, context) -> "SUBJ-1", new ParameterFingerprinter(secrets),
                    new AuditRecorder(audit::add, Clock.fixed(NOW, ZoneId.of("UTC")), "test-1"), identities,
                    new SourceFanOut(SourceCircuitBreaker.disabled(), Clock.systemUTC(),
                            SourceFanOutOptions.defaults()),
                    budget, new RequestLimits(8, maxRecords, maxBytes, Duration.ofSeconds(3), 4, subjectBudget,
                            Duration.ofSeconds(10), totalBudget, Math.min(perRecords, maxRecords),
                            Math.min(perBytes, maxBytes)),
                    new NamespaceCorrelationService(resolver),
                    new SourceAliasing(new HmacValueTokenSource(secrets)), PrivacyMetrics.none(), options);
        }

        public ContextResponse context(String subject) {
            return orchestrator().buildContext(ContextRequest.of("PARCEL", subject), context(), caller());
        }

        public ContextResponse root() {
            return context("subject-secret-1");
        }

        public ContextResponse follow(String link) {
            return orchestrator().follow(FollowRequest.of(link), context(), caller());
        }

        public AuditEvent lastAudit() {
            return audit.get(audit.size() - 1);
        }
    }

    private static Map<String, PrivacyProfile> profiles() {
        try (InputStream in = PrivacyProfiles.class.getResourceAsStream("/privacy-profiles-default.yaml")) {
            return PrivacyProfiles.fromYaml(in);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    public static PrivacyRefusedException refusal(Runnable call) {
        Throwable thrown = catchThrowable(call::run);
        assertThat(thrown).isInstanceOf(PrivacyRefusedException.class);
        return (PrivacyRefusedException) thrown;
    }

    public static List<String> codes(JsonNode entity) {
        List<String> codes = new ArrayList<>();
        entity.get("scans").forEach(scan -> codes.add(scan.get("code").asString()));
        return codes;
    }

    private static List<String> expected(int from, int to) {
        return IntStream.range(from, to).mapToObj(i -> "code-" + i).toList();
    }

    private static Rig rig(int scans) {
        return new Rig().source("scan-api", delivery(scans)).source("depot-api", new Depot("north"), "depot-ref");
    }

    private static void assertRefusedAlone(Rig rig, ContextResponse response, String code) {
        SourceResult scans = response.sources().get("scan-api");
        assertThat(scans.status()).isEqualTo("REFUSED");
        assertThat(scans.entity()).isNull();
        assertThat(scans.truncated()).isEmpty();
        assertThat(response.sources().get("depot-api").status()).isEqualTo("ANSWERED");
        assertThat(rig.lastAudit().policyDecision()).isEqualTo("ALLOW");
        assertThat(rig.lastAudit().fieldDispositions()).containsEntry("scan-api:<refused>", "REFUSED:" + code);
        assertThat(rig.lastAudit().fieldDispositions().keySet())
                .noneMatch(key -> key.startsWith("scan-api:/"));
    }

    @Test
    void anOverLargeSourceIsCutToAPrefixMarkedAndAnswered() {
        Rig rig = rig(12);

        SourceResult result = rig.root().sources().get("scan-api");

        assertThat(result.status()).isEqualTo("ANSWERED");
        assertThat(codes(result.entity())).isEqualTo(expected(0, 4));
        assertThat(result.truncated()).singleElement().satisfies(marker -> {
            assertThat(marker.path()).isEqualTo("scans");
            assertThat(marker.kept()).isEqualTo(4);
            assertThat(marker.omitted()).isEqualTo(8);
            assertThat(marker.reason()).isEqualTo(TruncationReason.RECORD_CAP);
            assertThat(marker.next().rel()).isEqualTo("page");
            assertThat(marker.next().target()).isEqualTo("scan-api");
        });
        assertThat(rig.lastAudit().policyDecision()).isEqualTo("ALLOW");
    }

    @Test
    void theSizeCapCutsWithASizeCapReason() {
        Rig rig = rig(100);
        rig.perRecords = 200;
        rig.perBytes = 3000;

        SourceResult result = rig.root().sources().get("scan-api");

        assertThat(result.truncated()).singleElement()
                .extracting(TruncationMarker::reason).isEqualTo(TruncationReason.SIZE_CAP);
        assertThat(codes(result.entity())).isNotEmpty().isEqualTo(expected(0, result.truncated().get(0).kept()));
    }

    @Test
    void aRecordTheValidatorRefusesPastTheCutRefusesTheSource() {
        Rig rig = rig(12);
        rig.validators.add((tree, prohibited, emitted, context) -> tree.toString().contains("code-11")
                ? ValidationResult.failed(List.of(new Violation("$.scans", "STUB", "TEST"))) : ValidationResult.ok());

        ContextResponse response = rig.root();

        assertRefusedAlone(rig, response, "VALIDATION_FAILED");
    }

    @Test
    void theFinalCheckReadsTheMarkersAndTheirLinks() {
        Rig rig = rig(12);
        rig.validators.add((tree, prohibited, emitted, context) -> tree.toString().contains("\"_truncated\"")
                && tree.toString().contains("\"rel\":\"page\"")
                ? ValidationResult.failed(List.of(new Violation("$", "STUB", "TEST"))) : ValidationResult.ok());

        assertThat(refusal(rig::root).code()).isEqualTo("VALIDATION_FAILED");
    }

    @Test
    void linksAreIssuedOnlyForKeptRecordsAndIndexIntoTheEntity() {
        Rig rig = rig(12);

        SourceResult result = rig.root().sources().get("scan-api");

        assertThat(result.links()).extracting(IssuedLink::field)
                .containsExactlyInAnyOrder("scans[0].depot", "scans[1].depot", "scans[2].depot", "scans[3].depot");
        assertThat(result.linksOmitted()).isNull();
    }

    @Test
    void aKeyTooLongForAPageLinkRefusesTheSourceAlone() {
        Rig rig = rig(12);

        ContextResponse response = rig.context("s".repeat(300));

        assertRefusedAlone(rig, response, "TOO_MANY_RECORDS");
    }

    @Test
    void aPageLinkLongerThanTheConfiguredMaximumRefusesTheSource() {
        // A long source name and entity type with a long subject id seal to more than the 616 floor.
        String source = "scan-api-" + "x".repeat(50);
        Rig rig = new Rig().source(source, delivery(100)).source("depot-api", new Depot("north"), "depot-ref");
        rig.maxLength = 616;
        rig.perRecords = 200;
        rig.perBytes = 3000;

        ContextResponse response = rig.orchestrator().buildContext(
                ContextRequest.of("E".repeat(64), "s".repeat(250)), rig.context(), rig.caller());

        assertThat(response.sources().get(source).status()).isEqualTo("REFUSED");
        assertThat(response.sources().get("depot-api").status()).isEqualTo("ANSWERED");
        assertThat(rig.lastAudit().fieldDispositions())
                .containsEntry(source + ":<refused>", "REFUSED:RESPONSE_TOO_LARGE");
    }

    @Test
    void aScopeWithoutAnEndRefusesTheOverLargeSource() {
        Rig rig = rig(12);
        rig.scopeEndKnown = false;

        assertRefusedAlone(rig, rig.root(), "TOO_MANY_RECORDS");
    }

    @Test
    void aSourceTheCutterCannotCutIsRefusedAlone() {
        Rig rig = new Rig().source("scan-api", new Delivery("PARCEL-KEY-1", "long ".repeat(500), List.of()))
                .source("depot-api", new Depot("north"), "depot-ref");
        rig.perBytes = 1000;

        assertRefusedAlone(rig, rig.root(), "RESPONSE_TOO_LARGE");
    }

    @Test
    void aTranslatedItemOverAPerSourceCapIsRefusedAndTheOtherItemsAnswer() {
        Rig rig = new Rig().source("scan-api", delivery(2), "scan-ref")
                .source("origin-api", delivery(1))
                .resolver("parcel-ref", "scan-ref", List.of("BIG-KEY", "SMALL-KEY"));
        rig.now = Instant.now(); // the resolver invoker reads the system clock against the follow's deadline
        rig.byKey.put("scan-api|BIG-KEY", delivery(12));
        String link = rig.root().sources().get("origin-api").links().stream()
                .filter(l -> l.rel().equals("translated")).findFirst().orElseThrow().link();

        SourceResult result = rig.follow(link).sources().get("scan-api");

        assertThat(result.items()).hasSize(1);
        assertThat(result.truncated()).isEmpty();
        assertThat(result.items().get(0).entity().get("scans")).hasSize(2);
        assertThat(rig.lastAudit().fieldDispositions().entrySet())
                .anyMatch(e -> e.getKey().matches("scan-api\\[\\d]:<refused>")
                        && e.getValue().equals("REFUSED:TOO_MANY_RECORDS"));
    }

    @Test
    void aDirectFollowIsCutWithItsOwnPageLink() {
        Rig rig = new Rig().source("scan-api", delivery(12), "parcel-ref").source("origin-api", delivery(1));
        String link = rig.root().sources().get("origin-api").links().stream()
                .filter(l -> l.target().equals("scan-api")).findFirst().orElseThrow().link();

        SourceResult result = rig.follow(link).sources().get("scan-api");

        assertThat(codes(result.entity())).isEqualTo(expected(0, 4));
        assertThat(result.truncated()).singleElement()
                .satisfies(marker -> assertThat(marker.next().rel()).isEqualTo("page"));
    }

    @Test
    void aComparisonIsNeitherCutNorRefused() {
        Rig rig = rig(12);
        ContextRequest request = new ContextRequest("PARCEL", "subject-secret-1", Set.of(), "compare_entity_sources",
                true, null, null, Optional.empty(), "PARCEL");

        SourceResult result = rig.orchestrator().buildContext(request, rig.context(), rig.caller())
                .sources().get("scan-api");

        assertThat(result.status()).isEqualTo("ANSWERED");
        assertThat(result.entity().get("scans")).hasSize(12);
        assertThat(result.truncated()).isEmpty();
    }

    @Test
    void whenEverySourceThatAnsweredIsRefusedTheCallIsRefusedWithTheFirstCode() {
        Rig rig = new Rig().source("scan-api", delivery(12));
        rig.scopeEndKnown = false;

        PrivacyRefusedException refused = refusal(rig::root);

        assertThat(refused.code()).isEqualTo("TOO_MANY_RECORDS");
        assertThat(rig.lastAudit().policyDecision()).isEqualTo("DENY:TOO_MANY_RECORDS");
        assertThat(rig.lastAudit().fieldDispositions()).doesNotContainKey("merged:<refused>");
    }

    @Test
    void theWholeCallCapStillAppliesAfterTheCut() {
        Rig rig = rig(12);
        rig.maxRecords = 5;

        assertThat(refusal(rig::root).code()).isEqualTo("TOO_MANY_RECORDS");
    }

    @Test
    void anArrayWhoseNameMayNotBeShownRefusesItsSource() {
        Rig rig = rig(12);
        rig.validators.add((tree, prohibited, emitted, context) -> tree.toString().equals("{\"field\":\"scans\"}")
                ? ValidationResult.failed(List.of(new Violation("$", "STUB", "TEST"))) : ValidationResult.ok());

        assertRefusedAlone(rig, rig.root(), "RESPONSE_TOO_LARGE");
    }

    @Test
    void withLinksOffASourceOverThePerSourceCapsAnswersInFull() {
        Rig rig = rig(100);
        rig.links = false;
        rig.perRecords = 60;

        SourceResult result = rig.root().sources().get("scan-api");

        assertThat(result.entity().get("scans")).hasSize(100);
        assertThat(result.truncated()).isEmpty();
    }

    @Test
    void withLinksOffOneSourceThatAlonePassesAWholeCallCapIsRefusedAlone() {
        Rig rig = rig(12);
        rig.links = false;
        rig.maxRecords = 10;

        assertRefusedAlone(rig, rig.root(), "TOO_MANY_RECORDS");

        Rig large = rig(100);
        large.links = false;
        large.maxBytes = 2000;
        assertRefusedAlone(large, large.root(), "RESPONSE_TOO_LARGE");
    }
}
