package io.github.aindriub.dataprism.connectors.rest;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.classic.spi.ThrowableProxyUtil;
import ch.qos.logback.core.read.ListAppender;
import com.sun.net.httpserver.HttpServer;
import io.github.aindriub.dataprism.annotations.DataClassification;
import io.github.aindriub.dataprism.annotations.InternalIdentifier;
import io.github.aindriub.dataprism.annotations.LlmExposedModel;
import io.github.aindriub.dataprism.annotations.NonSensitive;
import io.github.aindriub.dataprism.annotations.PrivacyAction;
import io.github.aindriub.dataprism.annotations.PrivacyNamespace;
import io.github.aindriub.dataprism.annotations.SensitiveData;
import io.github.aindriub.dataprism.audit.AuditRecorder;
import io.github.aindriub.dataprism.core.engine.DefaultFieldMetadataResolver;
import io.github.aindriub.dataprism.core.engine.JsonTreeScrubbingEngine;
import io.github.aindriub.dataprism.core.limits.InMemoryScopeBudget;
import io.github.aindriub.dataprism.core.limits.RequestLimits;
import io.github.aindriub.dataprism.core.link.InMemoryLinkAttemptLimiter;
import io.github.aindriub.dataprism.core.link.LinkAttemptGate;
import io.github.aindriub.dataprism.core.link.LinkCodec;
import io.github.aindriub.dataprism.core.link.LinkKeys;
import io.github.aindriub.dataprism.core.link.LinkSettings;
import io.github.aindriub.dataprism.core.metrics.PrivacyMetrics;
import io.github.aindriub.dataprism.core.model.ConsistencyFinding;
import io.github.aindriub.dataprism.core.model.ConsistencyFinding.Kind;
import io.github.aindriub.dataprism.core.model.InvestigationContext;
import io.github.aindriub.dataprism.core.model.PrivacyContext;
import io.github.aindriub.dataprism.core.model.PrivacyScopeType;
import io.github.aindriub.dataprism.core.model.PseudonymisationVersion;
import io.github.aindriub.dataprism.core.model.ScrubResult;
import io.github.aindriub.dataprism.core.model.SourceGrant;
import io.github.aindriub.dataprism.core.policy.PrivacyPolicyResolver;
import io.github.aindriub.dataprism.core.policy.PrivacyProfiles;
import io.github.aindriub.dataprism.core.policy.ProfilePrivacyPolicyResolver;
import io.github.aindriub.dataprism.core.refusal.PrivacyRefusedException;
import io.github.aindriub.dataprism.core.spi.DataRequest;
import io.github.aindriub.dataprism.core.spi.DataSourceAdapter;
import io.github.aindriub.dataprism.core.spi.FieldMetadataResolver;
import io.github.aindriub.dataprism.core.spi.KeyNamespace;
import io.github.aindriub.dataprism.core.spi.KeyResolver;
import io.github.aindriub.dataprism.core.spi.PassThroughIdentityResolver;
import io.github.aindriub.dataprism.core.spi.ResolutionContext;
import io.github.aindriub.dataprism.core.spi.SourceDescription;
import io.github.aindriub.dataprism.core.spi.SyntheticValueSource;
import io.github.aindriub.dataprism.core.spi.ValueTokenSource;
import io.github.aindriub.dataprism.orchestration.ContextRequest;
import io.github.aindriub.dataprism.orchestration.ContextResponse;
import io.github.aindriub.dataprism.orchestration.DefaultContextOrchestrator;
import io.github.aindriub.dataprism.orchestration.FollowRequest;
import io.github.aindriub.dataprism.orchestration.NamespaceCorrelationService;
import io.github.aindriub.dataprism.orchestration.OrchestrationOptions;
import io.github.aindriub.dataprism.orchestration.ParameterFingerprinter;
import io.github.aindriub.dataprism.orchestration.SourceAliasing;
import io.github.aindriub.dataprism.orchestration.SourceCircuitBreaker;
import io.github.aindriub.dataprism.orchestration.SourceFanOut;
import io.github.aindriub.dataprism.orchestration.SourceFanOutOptions;
import io.github.aindriub.dataprism.orchestration.links.IssuedLink;
import io.github.aindriub.dataprism.orchestration.links.KeyResolvers;
import io.github.aindriub.dataprism.orchestration.links.ResolverInvoker;
import io.github.aindriub.dataprism.pseudonymisation.HmacSyntheticGenerator;
import io.github.aindriub.dataprism.pseudonymisation.HmacValueTokenSource;
import io.github.aindriub.dataprism.pseudonymisation.StaticSecretKeyProvider;
import io.github.aindriub.dataprism.pseudonymisation.vocabulary.Vocabulary;
import io.github.aindriub.dataprism.pseudonymisation.vocabulary.VocabularyRegistry;
import io.github.aindriub.dataprism.validation.LlmResponseValidator;
import io.github.aindriub.dataprism.validation.RawValueLeakValidator;
import io.github.aindriub.dataprism.validation.SensitivePatternValidator;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.slf4j.LoggerFactory;
import org.springframework.core.ResolvableType;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpInputMessage;
import org.springframework.http.HttpOutputMessage;
import org.springframework.http.MediaType;
import org.springframework.http.converter.AbstractHttpMessageConverter;
import org.springframework.http.converter.HttpMessageNotWritableException;
import org.springframework.http.converter.HttpMessageConverter;
import org.springframework.http.converter.SmartHttpMessageConverter;
import org.springframework.http.converter.json.JacksonJsonHttpMessageConverter;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import tools.jackson.core.json.JsonReadFeature;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.math.BigDecimal;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;
import java.util.function.UnaryOperator;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** A JSON number is read, compared, tokenised and checked by the value the source sent. */
class ExactJsonNumbersTest {

    private static final Clock CLOCK = Clock.fixed(Instant.parse("2026-01-01T00:00:00Z"), ZoneOffset.UTC);
    private static final StaticSecretKeyProvider KEYS =
            StaticSecretKeyProvider.of("task-379-numbers-test-key-not-for-any-real-data");
    private static final Vocabulary VOCABULARY = VocabularyRegistry.withBuiltIns().resolve("und");

    private static final String PROFILE = """
            profiles:
              DEFAULT:
                unclassified: FAIL_REQUEST
                classifications:
                  PII: { action: SYNTHESIZE }
                  CONFIDENTIAL: { action: REDACT }
                  CONTACT: { action: TOKENIZE }
                  BANKING: { action: HASH }
                  FINANCIAL: { action: GENERALIZE }
                  CREDENTIAL: { action: REMOVE }
                generalization:
                  FINANCIAL_VALUE:
                    type: NUMERIC_BAND
                    bounds: [0, 1000]
            """;

    private static final String AMOUNT = "amount: {classifications: [CONFIDENTIAL], "
            + "namespace: FINANCIAL_VALUE, action: REDACT}";
    private static final String TOKEN = "classifications: [CONTACT], namespace: FINANCIAL_VALUE, action: TOKENIZE";
    private static final String HASH = "classifications: [BANKING], namespace: FINANCIAL_VALUE, action: HASH";
    private static final String BAND = "classifications: [FINANCIAL], namespace: FINANCIAL_VALUE, action: GENERALIZE";
    private static final String NAME = "classifications: [PII], namespace: PERSON_NAME, action: SYNTHESIZE";
    private static final String SHOWN = "nonSensitive: \"reviewed\"";

    @LlmExposedModel
    private record DecimalDto(
            @InternalIdentifier String id,
            @SensitiveData(classifications = DataClassification.CONFIDENTIAL,
                    namespace = PrivacyNamespace.FINANCIAL_VALUE, suggestedAction = PrivacyAction.REDACT)
            BigDecimal amount) {
    }

    @LlmExposedModel
    private record ShownDecimal(@InternalIdentifier String id, @NonSensitive(reason = "reviewed") BigDecimal shown) {
    }

    @LlmExposedModel
    private record TextDto(
            @InternalIdentifier String id,
            @SensitiveData(classifications = DataClassification.CONFIDENTIAL,
                    namespace = PrivacyNamespace.FINANCIAL_VALUE, suggestedAction = PrivacyAction.REDACT)
            String amount) {
    }

    private record Reading(String id, double amount) {
    }

    @LlmExposedModel
    private record Hub(@InternalIdentifier String hub, @NonSensitive(reason = "reviewed") double shown) {
    }

    @LlmExposedModel
    private record DoubleDto(
            @InternalIdentifier String id,
            @SensitiveData(classifications = DataClassification.CONFIDENTIAL,
                    namespace = PrivacyNamespace.FINANCIAL_VALUE, suggestedAction = PrivacyAction.REDACT)
            double amount) {
    }

    private final Map<String, String> bodies = new HashMap<>();
    private final List<String> requested = new CopyOnWriteArrayList<>();
    private final List<Object> auditEvents = new ArrayList<>();
    private HttpServer server;

    @BeforeEach
    void startServer() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            requested.add(exchange.getRequestURI().getPath());
            byte[] body = bodies.get(exchange.getRequestURI().getPath().split("/")[1])
                    .getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, body.length);
            try (OutputStream out = exchange.getResponseBody()) {
                out.write(body);
            }
        });
        server.start();
    }

    @AfterEach
    void stopServer() {
        server.stop(0);
    }

    @ParameterizedTest
    @CsvSource({"1234567890123456.78, 1234567890123456.80", "1E1000000000, 1E999999999", "1E-1000000000, 0"})
    void numbersThatShareADoubleAreInconsistent(String first, String second) {
        assertThat(amounts(first, second)).isEqualTo(Kind.INCONSISTENT);
    }

    @Test
    void aJavaFirstBigDecimalEqualsTheSameNumberInAJsonSource() {
        bodies.put("source-b", "{\"id\":\"CUST-1\",\"amount\":12345678901234567.89}");

        ContextResponse response = build(List.of(source("source-b", AMOUNT)), RestClient.create(),
                javaFirst("source-a", new DecimalDto("CUST-1", new BigDecimal("12345678901234567.89"))));

        assertThat(onlyFinding(response).kind()).isEqualTo(Kind.CONSISTENT);
    }

    @ParameterizedTest
    @CsvSource({"1200, 1200.0", "1200.0, 1200.00", "1200.00, 1.2E3", "1.2E3, 1200",
            // Too large to strip of its zeros inside a BigDecimal.
            "100E2147483647, 1000E2147483646"})
    void formsOfOneNumberAreConsistent(String first, String second) {
        assertThat(amounts(first, second)).isEqualTo(Kind.CONSISTENT);
    }

    @Test
    void anExponentOfABillionGoesThroughEveryStepWithoutItsDigits() {
        String huge = "1E1000000000";
        List<ConfiguredJsonSource> sources = sources("""
                parcel-service:
                  base-url: %1$s
                  path: /parcel-service/{subject}
                  timeout: PT2S
                  model-version: v1
                  subject-json-path: parcel
                  fields:
                    parcel: {identifier: true, chainable: true, keyNamespace: parcel-ref}
                    redacted: {classifications: [CONFIDENTIAL], namespace: FINANCIAL_VALUE, action: REDACT}
                    hashed: {%2$s}
                    tokened: {%3$s}
                    banded: {%4$s}
                    named: {%5$s}
                    dropped: {classifications: [CREDENTIAL], action: REMOVE}
                    shown: {%6$s}
                hub-service:
                  base-url: %1$s
                  path: /hub-service/{subject}
                  timeout: PT2S
                  model-version: v1
                  subject-json-path: hub
                  description:
                    entity-types: [CUSTOMER]
                    input-keys: [depot-ref, parcel-ref]
                    namespace-types:
                      parcel-ref: CUSTOMER
                      depot-ref: CUSTOMER
                  fields:
                    hub: {identifier: true}
                """.formatted(baseUrl(), HASH, TOKEN, BAND, NAME, SHOWN));
        bodies.put("parcel-service", ("{\"parcel\":%1$s,\"redacted\":%1$s,\"hashed\":%1$s,\"tokened\":%1$s,"
                + "\"banded\":%1$s,\"named\":%1$s,\"dropped\":%1$s,\"shown\":1E-1000000000}").formatted(huge));
        bodies.put("hub-service", "{\"hub\":\"H-1\"}");

        ContextResponse response = build(sources, RestClient.create());
        // A comparison carries no links, so the link code is sealed by a plain read.
        ContextResponse linked = build(sources, RestClient.create(), linking(), List.of(),
                ContextRequest.of("CUSTOMER", "CUST-1"));

        assertThat(response.sources().values()).allSatisfy(s -> assertThat(s.entity()).isNotNull());
        assertThat(linked.sources().values().stream().flatMap(s -> s.links().stream())).hasSize(1);
        String written = JsonMapper.shared().writeValueAsString(response);
        assertThat(written).contains(">= 1000", "1E-1000000000").hasSizeLessThan(5_000);
    }

    @Test
    void everyRowOfTheDecidedTextIsTokenisedHashedAndShown() {
        List<ConfiguredJsonSource> hidden = List.of(source("source-a",
                "tokened: {" + TOKEN + "}", "hashed: {" + HASH + "}"));
        List<ConfiguredJsonSource> open = List.of(source("source-b", "shown: {" + SHOWN + "}"));
        for (String[] row : new String[][] {{"1200.0", "1200"}, {"10000000.5", "10000000.5"},
                {"1234567890123456.80", "1234567890123456.8"}, {"5.0", "5"}}) {
            JsonNode sent = scrub(hidden, secrets(row[0]));
            JsonNode written = scrub(hidden, secrets("\"" + row[1] + "\""));
            JsonNode shown = scrub(open, "{\"id\":\"CUST-1\",\"shown\":" + row[0] + "}").get("shown");

            assertThat(sent.get("tokened")).as(row[0]).isEqualTo(written.get("tokened"));
            assertThat(sent.get("hashed")).as(row[0]).isEqualTo(written.get("hashed"));
            assertThat(shown.isNumber()).as(row[0]).isTrue();
            assertThat(JsonMapper.shared().writeValueAsString(shown)).as(row[0]).isEqualTo(row[1]);
        }
    }

    @Test
    void twoNumbersThatShareADoubleHaveDifferentTokens() {
        List<ConfiguredJsonSource> hidden = List.of(source("source-a",
                "tokened: {" + TOKEN + "}", "hashed: {" + HASH + "}"));

        assertThat(scrub(hidden, secrets("1234567890123456.78")).get("tokened"))
                .isNotEqualTo(scrub(hidden, secrets("1234567890123456.80")).get("tokened"));
    }

    @Test
    void aNumberSubjectIsOneSubjectInEveryForm() {
        List<ConfiguredJsonSource> sources = List.of(custom("source-a", "ref",
                "ref: {identifier: true}", "name: {" + NAME + "}"));

        JsonNode first = scrub(sources, "{\"ref\":1200.0,\"name\":\"Aoife Quillfeather\"}");
        JsonNode second = scrub(sources, "{\"ref\":1200.00,\"name\":\"Aoife Quillfeather\"}");
        JsonNode third = scrub(sources, "{\"ref\":\"1200\",\"name\":\"Aoife Quillfeather\"}");

        assertThat(first.get("name")).isEqualTo(second.get("name")).isEqualTo(third.get("name"));
        assertThat(engine(sources, policy()).recordView("source-a",
                        payload("source-a", "{\"ref\":1200.00,\"name\":\"x\"}")).orElseThrow().subject())
                .isEqualTo(Optional.of("1200"));
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
            "4200.0 | \"4200.0\"",
            "4200.0 | \"4200\"",
            "4200.00 | \"4200.0\"",
            "\"4200.0\" | 4200.00",
            "\"4200\" | 4200.0",
            "4200 | 4200.0",
            "1.2E3 | \"1.2E+3\"",
            "10000000.5 | \"1.00000005E7\"",
            "\"1.2345678901234568E15\" | 1234567890123456.78",
            "1234567890123456.78 | 1234567890123456.80",
            "-0.0 | \"-0.0\"",
    })
    void aSensitiveNumberElsewhereInTheResponseIsRefused(String secret, String shown) {
        List<ConfiguredJsonSource> sources = List.of(source("source-a", AMOUNT, "shown: {" + SHOWN + "}"));

        assertThatThrownBy(() -> scrub(sources, "{\"id\":\"CUST-1\",\"amount\":" + secret + ",\"shown\":"
                + shown + "}"))
                .isInstanceOfSatisfying(PrivacyRefusedException.class,
                        e -> assertThat(e.code()).isEqualTo("RAW_SOURCE_VALUE"));
    }

    @Test
    void aNumberThatAnotherSourceHoldsAsADoubleIsRefused() {
        // No run of 13 digits, so the pattern check does not refuse it first.
        bodies.put("source-a", "{\"id\":\"CUST-1\",\"shown\":123456.123456789012}");

        ContextResponse response = build(List.of(source("source-a", "shown: {" + SHOWN + "}")), RestClient.create(),
                javaFirst("source-b", new DoubleDto("CUST-1", 123456.12345678901)));

        assertThat(response.sources().values()).extracting(s -> s.entity() == null)
                .containsExactlyInAnyOrder(true, false);
        assertThat(JsonMapper.shared().writeValueAsString(response)).doesNotContain("123456.123456789012");
    }

    @Test
    void theExactReaderWritesNothing() throws IOException {
        List<HttpMessageConverter<?>> converters = new ArrayList<>();
        ExactJsonBodies.exact(RestClient.create()).mutate()
                .configureMessageConverters(builder -> builder.configureMessageConvertersList(converters::addAll))
                .build();
        List<HttpMessageConverter<?>> readers = converters.stream()
                .filter(c -> c.getClass().getEnclosingClass() == ExactJsonBodies.class)
                .toList();

        assertThat(readers).isNotEmpty().allSatisfy(reader -> {
            for (Class<?> written : List.of(ObjectNode.class, JsonNode.class, Map.class, String.class, Object.class)) {
                for (MediaType type : new MediaType[] {null, MediaType.ALL, MediaType.APPLICATION_JSON}) {
                    assertThat(reader.canWrite(written, type)).isFalse();
                    assertThat(((SmartHttpMessageConverter<?>) reader)
                            .canWrite(ResolvableType.forClass(written), written, type)).isFalse();
                }
            }
            // Both inherited write methods are final and never ask canWrite.
            @SuppressWarnings("unchecked")
            SmartHttpMessageConverter<Object> converter = (SmartHttpMessageConverter<Object>) reader;
            ByteArrayOutputStream body = new ByteArrayOutputStream();
            HttpOutputMessage out = output(body);
            Map<String, String> value = Map.of("secret", "S-1");
            assertThatThrownBy(() -> converter.write(value, MediaType.APPLICATION_JSON, out))
                    .isInstanceOf(HttpMessageNotWritableException.class)
                    .hasMessageNotContaining("S-1");
            assertThatThrownBy(() -> converter.write(value, ResolvableType.forClass(Map.class),
                    MediaType.APPLICATION_JSON, out, null))
                    .isInstanceOf(HttpMessageNotWritableException.class)
                    .hasMessageNotContaining("S-1");
            assertThat(body.size()).isZero();
        });
    }

    @Test
    void followingAChainedNumberRefusesATargetThatShowsItInAnotherForm() {
        for (String key : new String[] {"10000000.0", "1200.00"}) {
            requested.clear();

            assertThatThrownBy(() -> follow(key, key)).as(key)
                    .isInstanceOfSatisfying(PrivacyRefusedException.class,
                            e -> assertThat(e.getMessage()).contains("RAW_SOURCE_VALUE", "$.shown"));
            // Sealed as sent, its trailing zeros included.
            assertThat(requested).as(key).contains("/hub-service/" + key);
        }
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
            "1200.50 | \"1200.5\"",
            "1200.00 | \"1200.0\"",
            "0.50 | \"0.5\"",
            "10000000.0 | \"1.0E7\"",
            "123456.123456789012 | 123456.12345678901",
    })
    void followingAChainedNumberRefusesATargetThatShowsItAsAnotherText(String key, String shown) {
        assertRefusedAtShown(() -> follow(key, shown));
    }

    @ParameterizedTest
    @CsvSource({"123456.123456789012, 123456.123456789012", "1200.00, 1200.0"})
    void followingAChainedNumberRefusesAJavaFirstTargetThatShowsItAsADouble(String key, double shown) {
        assertRefusedAtShown(() -> follow(key, "0", javaFirstHub(new Hub("H-1", shown))));
    }

    @Test
    void followingAResolvedKeyRefusesATargetThatShowsItAsAnotherText() {
        KeyResolver toDepot = new KeyResolver() {
            @Override public String name() { return "to-depot"; }
            @Override public KeyNamespace from() { return new KeyNamespace("parcel-ref"); }
            @Override public KeyNamespace to() { return new KeyNamespace("depot-ref"); }
            @Override public Resolution resolve(String key, ResolutionContext context, int maxResults) {
                return new Resolution(List.of("77.50"), false);
            }
        };

        // The resolver's invoker reads the system clock, so the follow's deadline has to come from it too.
        assertRefusedAtShown(() -> follow("7", "\"77.5\"", new KeyResolvers(List.of(toDepot)), "[depot-ref]",
                Clock.systemUTC()));
        assertThat(requested).contains("/hub-service/77.50");
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void everySpellingOfAChainedDecimalIsChargedAsOneSubject(boolean translated) {
        AtomicInteger resolved = new AtomicInteger();
        KeyResolvers resolvers = new KeyResolvers(!translated ? List.of() : List.of(new KeyResolver() {
            @Override public String name() { return "to-depot"; }
            @Override public KeyNamespace from() { return new KeyNamespace("parcel-ref"); }
            @Override public KeyNamespace to() { return new KeyNamespace("depot-ref"); }
            @Override public Resolution resolve(String key, ResolutionContext context, int maxResults) {
                // A new key each time, so only the chained key's own counter can run out.
                return new Resolution(List.of("D-" + resolved.incrementAndGet()), false);
            }
        }));
        List<ConfiguredJsonSource> linked = linked(translated ? "[depot-ref]" : "[depot-ref, parcel-ref]");
        List<ConfiguredJsonSource> sources = new ArrayList<>(linked.stream()
                .filter(s -> s.transport().name().equals("hub-service")).toList());
        String[] spellings = {"1200.5", "1200.50", "12005E-1"};
        for (int i = 0; i < spellings.length; i++) {
            sources.add(parcel("parcel-" + i));
            bodies.put("parcel-" + i, "{\"parcel\":" + spellings[i] + "}");
        }
        bodies.put("hub-service", "{\"hub\":\"H-1\",\"shown\":\"x\"}");
        // Four reads a subject: the first call takes four for CUST-1, then each follow takes one for the key.
        DefaultContextOrchestrator orchestrator = orchestrator(sources, RestClient.create(),
                linking(resolvers, translated ? Clock.systemUTC() : CLOCK), List.of(),
                new RequestLimits(8, 500, 512 * 1024, Duration.ofSeconds(3), 4, 4, Duration.ofSeconds(10), 50_000));
        List<String> links = orchestrator.buildContext(ContextRequest.of("CUSTOMER", "CUST-1"), context(), caller())
                .sources().values().stream().flatMap(s -> s.links().stream()).map(IssuedLink::link).toList();
        assertThat(links).hasSize(3);

        for (int i = 0; i < 4; i++) {
            orchestrator.follow(FollowRequest.of(links.get(i % 3)), context(), caller());
        }
        for (String link : links) {
            assertThatThrownBy(() -> orchestrator.follow(FollowRequest.of(link), context(), caller()))
                    .isInstanceOfSatisfying(PrivacyRefusedException.class,
                            e -> assertThat(e.code()).isEqualTo("SCOPE_READ_BUDGET"));
        }
        if (!translated) {
            // The key is sent as the source spelled it.
            assertThat(requested).contains("/hub-service/1200.50", "/hub-service/1200.5");
        }
    }

    @ParameterizedTest
    @CsvSource({"1200.0, 1200.0, true", "1200.50, 12005E-1, true", "1.10, 1.10, true", "12E3, 12E3, true",
            "007, 007, true", "CUST-7, CUST-7, true", "7, 007, false"})
    void anIdReadDirectlyAndAKeyThenFollowedAreOneSubjectWhenTheyAreOneNumber(String id, String key,
                                                                             boolean oneSubject) {
        for (boolean translated : new boolean[] {false, true}) {
            DefaultContextOrchestrator orchestrator = twoReadsASubject(translated);
            String link = chainedLink(orchestrator, key);
            // The direct call reads both sources, which is all this subject has.
            orchestrator.buildContext(ContextRequest.of("CUSTOMER", id), context(), caller());

            if (oneSubject) {
                assertOverBudget(() -> orchestrator.follow(FollowRequest.of(link), context(), caller()));
            } else {
                orchestrator.follow(FollowRequest.of(link), context(), caller());
            }
        }
    }

    @Test
    void anIdFollowedAndThenReadDirectlyIsOneSubject() {
        DefaultContextOrchestrator orchestrator = twoReadsASubject(false);
        orchestrator.follow(FollowRequest.of(chainedLink(orchestrator, "1200.50")), context(), caller());

        assertOverBudget(() -> orchestrator.buildContext(ContextRequest.of("CUSTOMER", "1200.50"), context(),
                caller()));
    }

    private DefaultContextOrchestrator twoReadsASubject(boolean translated) {
        KeyResolvers resolvers = new KeyResolvers(!translated ? List.of() : List.of(new KeyResolver() {
            @Override public String name() { return "to-depot"; }
            @Override public KeyNamespace from() { return new KeyNamespace("parcel-ref"); }
            @Override public KeyNamespace to() { return new KeyNamespace("depot-ref"); }
            @Override public Resolution resolve(String key, ResolutionContext context, int maxResults) {
                return new Resolution(List.of("D-1"), false);
            }
        }));
        return orchestrator(linked(translated ? "[depot-ref]" : "[depot-ref, parcel-ref]"), RestClient.create(),
                linking(resolvers, translated ? Clock.systemUTC() : CLOCK), List.of(),
                new RequestLimits(8, 500, 512 * 1024, Duration.ofSeconds(3), 4, 2, Duration.ofSeconds(10), 50_000));
    }

    /** A link chained from {@code key}, taken from a first call on another subject. */
    private String chainedLink(DefaultContextOrchestrator orchestrator, String key) {
        bodies.put("parcel-service", "{\"parcel\":\"" + key + "\"}");
        bodies.put("hub-service", "{\"hub\":\"H-1\",\"shown\":\"x\"}");
        return orchestrator.buildContext(ContextRequest.of("CUSTOMER", "CUST-1"), context(), caller())
                .sources().values().stream().flatMap(s -> s.links().stream()).findFirst().orElseThrow().link();
    }

    private static void assertOverBudget(org.assertj.core.api.ThrowableAssert.ThrowingCallable call) {
        assertThatThrownBy(call).isInstanceOfSatisfying(PrivacyRefusedException.class,
                e -> assertThat(e.code()).isEqualTo("SCOPE_READ_BUDGET"));
    }

    private ConfiguredJsonSource parcel(String name) {
        return custom(name, "parcel", "parcel: {identifier: true, chainable: true, keyNamespace: parcel-ref}");
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
            "1200.50 | \"1200.50\"",
            "1200.50 | \"1200.500\"",
            "1200.50 | \"12005E-1\"",
            "1200.00 | \"1200.00\"",
            "1E7 | \"1E7\"",
            "0.00 | \"0.00\"",
            "\"1200.50\" | 1200.50",
            "\"1200\" | 1200.0",
            "\"0.0000001\" | 0.0000001",
    })
    void aSensitiveNumberIsRefusedInEveryWrittenForm(String secret, String shown) {
        List<ConfiguredJsonSource> sources = List.of(source("source-a", AMOUNT, "shown: {" + SHOWN + "}"));

        assertThatThrownBy(() -> scrub(sources, "{\"id\":\"CUST-1\",\"amount\":" + secret + ",\"shown\":"
                + shown + "}"))
                .isInstanceOfSatisfying(PrivacyRefusedException.class,
                        e -> assertThat(e.code()).isEqualTo("RAW_SOURCE_VALUE"));
    }

    @ParameterizedTest
    @CsvSource({"false, 1200, 1200", "true, 1200, 1200", "false, 1200.50, 1200.50", "true, 1200.50, 1200.50",
            "true, 0.0000001, 0.0000001"})
    void aJavaFirstBigDecimalIsRefusedByItsValue(boolean text, String secret, String shown) {
        assertJavaFirstRefused(text, secret, new ShownDecimal("CUST-1", new BigDecimal(shown)));
    }

    @ParameterizedTest
    @CsvSource({"false, 1200, 1200.0", "true, 1200, 1200.0", "true, 0.0000001, 0.0000001"})
    void aJavaFirstDoubleIsRefusedByItsValue(boolean text, String secret, double shown) {
        assertJavaFirstRefused(text, secret, new Hub("H-1", shown));
    }

    private void assertJavaFirstRefused(boolean text, String secret, Object shown) {
        Object sensitive = text ? new TextDto("CUST-1", secret) : new DecimalDto("CUST-1", new BigDecimal(secret));

        ContextResponse response = build(List.of(), RestClient.create(), javaFirst("source-a", sensitive),
                javaFirst("source-b", shown));

        // Source B, which shows the number, is withheld; source A has it redacted.
        assertThat(response.sources().values()).extracting(s -> s.entity() == null)
                .containsExactlyInAnyOrder(true, false);
        assertThat(response.sources().values()).filteredOn(s -> s.entity() != null).singleElement()
                .satisfies(s -> assertThat(s.entity().has("amount")).isTrue());
    }

    // OD-403-1: the text a chained number is sealed as, and so what the target is asked for.
    @ParameterizedTest
    @CsvSource({"1.0E7, 10000000", "1E7, 10000000", "10000000.0, 10000000.0", "1200.50, 1200.50",
            "1200.0, 1200.0"})
    void aFollowAsksTheTargetForTheDecidedText(String key, String asked) {
        follow(key, "\"x\"");

        assertThat(requested).contains("/hub-service/" + asked);
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
            "1.0E7 | \"1.0E7\"",
            "1.0E7 | \"1.0E+7\"",
            "1.0E7 | 10000000.0",
            "1.0E7 | \"10000000\"",
            "123456789012345678900E0 | \"123456789012345678900\"",
            "1.234567890123456789E20 | \"1.2345678901234568E20\"",
    })
    void followingAChainedExponentRefusesATargetThatShowsItInAnyForm(String key, String shown) {
        assertRefusedAtShown(() -> follow(key, shown));
    }

    @Test
    void aSensitiveTextRefusesNoIntegerOfTheSameValue() {
        List<ConfiguredJsonSource> sources = List.of(source("source-a", AMOUNT, "shown: {" + SHOWN + "}"));

        for (String[] row : new String[][] {{"\"1.0\"", "1"}, {"\"0.0\"", "0"}}) {
            JsonNode tree = scrub(sources, "{\"id\":\"CUST-1\",\"amount\":" + row[0] + ",\"shown\":" + row[1] + "}");

            assertThat(tree.get("shown").asString()).isEqualTo(row[1]);
        }
    }

    @Test
    void aPassedThroughArrayOfNumbersIsShownPlain() {
        List<ConfiguredJsonSource> sources = List.of(source("source-a", "shown: {" + SHOWN + "}"));

        JsonNode shown = scrub(sources, "{\"id\":\"CUST-1\",\"shown\":[1200.00,[5.0]]}").get("shown");

        assertThat(JsonMapper.shared().writeValueAsString(shown)).isEqualTo("[1200,[5]]");
    }

    @Test
    void aMapperTheClientRegisteredForObjectNodeKeepsItsSettings() {
        // Registered on the converter itself, before the client is built.
        JacksonJsonHttpMessageConverter own = new JacksonJsonHttpMessageConverter(JsonMapper.builder().build());
        own.registerMappersForType(ObjectNode.class, mappers -> mappers.put(MediaType.APPLICATION_JSON,
                JsonMapper.builder().enable(JsonReadFeature.ALLOW_JAVA_COMMENTS).build()));
        RestClient adopter = RestClient.builder()
                .configureMessageConverters(builder -> builder.withJsonConverter(own))
                .build();

        ObjectNode read = read(adopter, "/* kept */ {\"id\":\"CUST-1\",\"amount\":1234567890123456.78}");

        assertThat(read.get("amount").asString()).isEqualTo("1234567890123456.78");
    }

    @Test
    void aMapperSwappedInByTheClientsConverterConfigurationStillReadsExactly() {
        RestClient adopter = converters(converter -> converter.registerMappersForType(ObjectNode.class,
                mappers -> mappers.put(MediaType.APPLICATION_JSON, JsonMapper.builder().build())));

        assertThat(read(adopter, "{\"id\":\"CUST-1\"}").get("id").asString()).isEqualTo("CUST-1");
        assertThat(read(adopter, "{\"id\":\"CUST-1\",\"amount\":1234567890123456.78}").get("amount").asString())
                .isEqualTo("1234567890123456.78");
    }

    @Test
    void aSubclassOfSpringsConverterReadsItselfAndFailsItsSourceOnADouble() {
        Unprefixing own = new Unprefixing(JsonMapper.builder().build());
        RestClient adopter = RestClient.builder()
                .configureMessageConverters(builder -> builder.withJsonConverter(own))
                .build();

        assertThat(read(adopter, ")]}'{\"id\":\"CUST-1\"}").get("id").asString()).isEqualTo("CUST-1");
        assertThat(own.reads).isEqualTo(1);
        assertRefusedAsInexact(adopter, ")]}'{\"id\":\"CUST-1\",\"deep\":[{\"amount\":1234567890123456.78}]}");
        assertThat(own.reads).isEqualTo(2);
    }

    @Test
    void aSubclassWhoseMapperReadsExactlyIsAccepted() {
        RestClient adopter = RestClient.builder()
                .configureMessageConverters(builder -> builder.withJsonConverter(new Unprefixing(JsonMapper.builder()
                        .enable(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS).build())))
                .build();

        assertThat(read(adopter, "{\"id\":\"CUST-1\",\"amount\":1234567890123456.78}").get("amount").asString())
                .isEqualTo("1234567890123456.78");
    }

    @Test
    void aConverterOfAnotherKindFailsItsSourceOnADouble() {
        RestClient adopter = RestClient.builder()
                .configureMessageConverters(builder -> builder.registerDefaults().addCustomConverter(new Other(body -> body)))
                .build();

        assertThat(read(adopter, "{\"id\":\"CUST-1\"}").get("id").asString()).isEqualTo("CUST-1");
        assertRefusedAsInexact(adopter, "{\"id\":\"CUST-1\",\"amount\":1234567890123456.78}");
    }

    @Test
    void aFloatInTheBodyFailsItsSource() {
        RestClient adopter = RestClient.builder()
                .configureMessageConverters(builder -> builder.registerDefaults()
                        .addCustomConverter(new Other(body -> body.put("amount", 1.5f))))
                .build();

        assertRefusedAsInexact(adopter, "{\"id\":\"CUST-1\"}");
    }

    private static RestClient converters(Consumer<JacksonJsonHttpMessageConverter> configure) {
        return RestClient.builder()
                .configureMessageConverters(builder -> builder.registerDefaults()
                        .configureMessageConverters(converter -> {
                            if (converter instanceof JacksonJsonHttpMessageConverter json) {
                                configure.accept(json);
                            }
                        }))
                .build();
    }

    private ObjectNode read(RestClient client, String body) {
        bodies.put("source-a", body);
        return new ConfiguredJsonDataSourceAdapter(source("source-a", AMOUNT), client)
                .fetch(DataRequest.of("CUSTOMER", "CUST-1"))
                .body();
    }

    private void assertRefusedAsInexact(RestClient client, String body) {
        Logger logger = (Logger) LoggerFactory.getLogger(ConfiguredJsonDataSourceAdapter.class);
        ListAppender<ILoggingEvent> appender = new ListAppender<>();
        appender.start();
        logger.addAppender(appender);
        try {
            assertThatThrownBy(() -> read(client, body))
                    .isInstanceOf(RestClientException.class)
                    .hasNoCause()
                    .hasMessageNotContaining("1234567890123456");
        } finally {
            logger.detachAppender(appender);
        }
        assertThat(appender.list).singleElement().satisfies(event -> {
            assertThat(event.getFormattedMessage()).contains("source-a", "USE_BIG_DECIMAL_FOR_FLOATS")
                    .doesNotContain("1234567890123456", "1.2345678901234", "CUST-1");
            assertThat(event.getThrowableProxy()).isNull();
        });
    }

    /** An adopter's own converter: it drops a prefix before the body is parsed. */
    private static final class Unprefixing extends JacksonJsonHttpMessageConverter {

        private int reads;

        private Unprefixing(JsonMapper mapper) {
            super(mapper);
        }

        @Override
        public Object read(ResolvableType type, HttpInputMessage message, Map<String, Object> hints)
                throws IOException {
            reads++;
            String body = new String(message.getBody().readAllBytes(), StandardCharsets.UTF_8);
            return getMapper().readValue(body.replace(")]}'", ""), type.resolve());
        }
    }

    private static final class Other extends AbstractHttpMessageConverter<ObjectNode> {

        private final UnaryOperator<ObjectNode> then;

        private Other(UnaryOperator<ObjectNode> then) {
            super(MediaType.APPLICATION_JSON);
            this.then = then;
        }

        @Override
        protected boolean supports(Class<?> type) {
            return type == ObjectNode.class;
        }

        @Override
        protected ObjectNode readInternal(Class<? extends ObjectNode> type, HttpInputMessage message)
                throws IOException {
            return then.apply((ObjectNode) JsonMapper.shared().readTree(message.getBody().readAllBytes()));
        }

        @Override
        protected void writeInternal(ObjectNode body, HttpOutputMessage message) {
            throw new UnsupportedOperationException();
        }
    }

    private static HttpOutputMessage output(ByteArrayOutputStream body) {
        return new HttpOutputMessage() {
            private final HttpHeaders headers = new HttpHeaders();

            @Override
            public OutputStream getBody() {
                return body;
            }

            @Override
            public HttpHeaders getHeaders() {
                return headers;
            }
        };
    }

    private static void assertRefusedAtShown(org.assertj.core.api.ThrowableAssert.ThrowingCallable follow) {
        assertThatThrownBy(follow).isInstanceOfSatisfying(PrivacyRefusedException.class,
                e -> assertThat(e.getMessage()).contains("RAW_SOURCE_VALUE", "$.shown"));
    }

    private static DataSourceAdapter<Hub> javaFirstHub(Hub record) {
        DataSourceAdapter<Hub> read = javaFirst("hub-service", record);
        return new DataSourceAdapter<>() {
            @Override public String sourceName() { return read.sourceName(); }
            @Override public Class<Hub> responseType() { return Hub.class; }
            @Override public Hub fetch(DataRequest request) { return read.fetch(request); }
            @Override public SourceDescription description() {
                return new SourceDescription(Set.of("CUSTOMER"), null, null,
                        List.of(new KeyNamespace("parcel-ref")), null, null);
            }
        };
    }

    /** With a Java-first target, the configured hub source is left out and {@code shown} is not used. */
    private void follow(String key, String shown, DataSourceAdapter<?>... javaFirstTarget) {
        follow(key, shown, new KeyResolvers(List.of()), "[depot-ref, parcel-ref]", CLOCK, javaFirstTarget);
    }

    private void follow(String key, String shown, KeyResolvers resolvers, String inputKeys, Clock clock,
                        DataSourceAdapter<?>... javaFirstTarget) {
        List<ConfiguredJsonSource> sources = linked(inputKeys).stream()
                .filter(s -> javaFirstTarget.length == 0 || !s.transport().name().equals("hub-service"))
                .toList();
        bodies.put("parcel-service", "{\"parcel\":" + key + "}");
        bodies.put("hub-service", "{\"hub\":\"H-1\",\"shown\":" + shown + "}");
        DefaultContextOrchestrator orchestrator = orchestrator(sources, RestClient.create(), linking(resolvers, clock),
                List.of(javaFirstTarget));
        ContextResponse response = orchestrator.buildContext(ContextRequest.of("CUSTOMER", "CUST-1"), context(),
                caller());
        String link = response.sources().values().stream().flatMap(s -> s.links().stream()).findFirst()
                .orElseThrow().link();
        orchestrator.follow(FollowRequest.of(link), context(), caller());
    }

    private List<ConfiguredJsonSource> linked(String inputKeys) {
        return sources("""
                parcel-service:
                  base-url: %1$s
                  path: /parcel-service/{subject}
                  timeout: PT2S
                  model-version: v1
                  subject-json-path: parcel
                  fields:
                    parcel: {identifier: true, chainable: true, keyNamespace: parcel-ref}
                hub-service:
                  base-url: %1$s
                  path: /hub-service/{subject}
                  timeout: PT2S
                  model-version: v1
                  subject-json-path: hub
                  description:
                    entity-types: [CUSTOMER]
                    input-keys: %3$s
                  fields:
                    hub: {identifier: true}
                    shown: {%2$s}
                """.formatted(baseUrl(), SHOWN, inputKeys));
    }

    @Test
    void aBandIsChosenByTheExactValue() {
        List<ConfiguredJsonSource> sources = List.of(source("source-a", "banded: {" + BAND + "}"));

        assertThat(scrub(sources, "{\"id\":\"CUST-1\",\"banded\":999.99999999999999999}").get("banded").asString())
                .isEqualTo("0–1000");
        assertThat(scrub(sources, "{\"id\":\"CUST-1\",\"banded\":1E1000000000}").get("banded").asString())
                .isEqualTo(">= 1000");
    }

    @Test
    void anAdoptersClientIsReadExactlyWithItsOwnMapperSettingsAndIsNotChanged() {
        RestClient adopter = RestClient.builder()
                .configureMessageConverters(converters -> converters.withJsonConverter(
                        new JacksonJsonHttpMessageConverter(JsonMapper.builder()
                                .enable(JsonReadFeature.ALLOW_JAVA_COMMENTS).build())))
                .build();
        bodies.put("source-a", "/* kept */ {\"id\":\"CUST-1\",\"amount\":1234567890123456.78}");
        bodies.put("source-b", "/* kept */ {\"id\":\"CUST-1\",\"amount\":1234567890123456.80}");

        ContextResponse response = build(List.of(source("source-a", AMOUNT), source("source-b", AMOUNT)), adopter);

        assertThat(onlyFinding(response).kind()).isEqualTo(Kind.INCONSISTENT);
        assertThat(adopter.get().uri(baseUrl() + "/source-a/CUST-1").retrieve().body(ObjectNode.class)
                .get("amount").isDouble()).isTrue();
    }

    @Test
    void aDoubleComponentOfAJavaFirstRecordIsReadAsBefore() {
        bodies.put("source-a", "{\"id\":\"CUST-1\",\"amount\":1234567890123456.78}");
        RestSource transport = new RestSource("source-a", URI.create(baseUrl()), "/source-a/{subject}",
                Duration.ofSeconds(2));

        Reading read = new RestDataSourceAdapter<>(transport, RestClient.create(), Reading.class)
                .fetch(DataRequest.of("CUSTOMER", "CUST-1"));

        assertThat(read.amount()).isEqualTo(1234567890123456.8);
    }

    @Test
    void anUnreadableExponentFailsItsSourceAndIsNotRepeatedAnywhere() {
        bodies.put("source-a", "{\"id\":\"CUST-1\",\"amount\":1E2147483648}");
        bodies.put("source-b", "{\"id\":\"CUST-1\",\"amount\":7}");
        Logger root = (Logger) LoggerFactory.getLogger(org.slf4j.Logger.ROOT_LOGGER_NAME);
        Map<Logger, Level> previous = new LinkedHashMap<>();
        root.getLoggerContext().getLoggerList().stream()
                .filter(l -> l == root || l.getLevel() != null)
                .forEach(l -> {
                    previous.put(l, l.getLevel());
                    l.setLevel(Level.TRACE);
                });
        ListAppender<ILoggingEvent> appender = new ListAppender<>();
        appender.start();
        root.addAppender(appender);
        ContextResponse response;
        Throwable thrown;
        try {
            response = build(List.of(source("source-a", AMOUNT), source("source-b", AMOUNT)), RestClient.create());
            thrown = org.assertj.core.api.Assertions.catchThrowable(() ->
                    new ConfiguredJsonDataSourceAdapter(source("source-a", AMOUNT), RestClient.create())
                            .fetch(DataRequest.of("CUSTOMER", "CUST-1")));
        } finally {
            root.detachAppender(appender);
            previous.forEach(Logger::setLevel);
        }

        assertThat(response.sources().values()).extracting(s -> s.entity() == null)
                .containsExactlyInAnyOrder(true, false);
        StringBuilder logged = new StringBuilder();
        appender.list.forEach(event -> logged.append(event.getFormattedMessage())
                .append(event.getThrowableProxy() == null ? "" : ThrowableProxyUtil.asString(event.getThrowableProxy()))
                .append('\n'));
        assertThat(thrown).isNotNull();
        java.io.StringWriter trace = new java.io.StringWriter();
        thrown.printStackTrace(new java.io.PrintWriter(trace));
        assertThat(trace.toString() + logged + auditEvents + JsonMapper.shared().writeValueAsString(response))
                .doesNotContain("2147483648");
    }

    @Test
    void aPassedThroughCardNumberWithAPointIsRefused() {
        bodies.put("source-a", "{\"id\":\"CUST-1\",\"shown\":4111111111111111.0}");

        assertThatThrownBy(() -> build(List.of(source("source-a", "shown: {" + SHOWN + "}")), RestClient.create()))
                .hasMessageContaining("SENSITIVE_PATTERN")
                .hasMessageNotContaining("4111111111111111");
        assertThat(auditEvents.toString()).doesNotContain("4111111111111111");
    }

    private static String secrets(String number) {
        return "{\"id\":\"CUST-1\",\"tokened\":%1$s,\"hashed\":%1$s}".formatted(number);
    }

    private String baseUrl() {
        return "http://127.0.0.1:" + server.getAddress().getPort();
    }

    private static List<ConfiguredJsonSource> sources(String yaml) {
        return List.copyOf(ConfiguredJsonSources.fromYaml(new ByteArrayInputStream(
                ("json-sources:\n" + yaml.indent(2)).getBytes(StandardCharsets.UTF_8)), true).sources().values());
    }

    private ConfiguredJsonSource custom(String name, String subject, String... fields) {
        return sources("""
                %1$s:
                  base-url: %2$s
                  path: /%1$s/{subject}
                  timeout: PT2S
                  model-version: v1
                  subject-json-path: %3$s
                  fields:
                %4$s""".formatted(name, baseUrl(), subject, String.join("\n", fields).indent(4))).get(0);
    }

    private ConfiguredJsonSource source(String name, String... fields) {
        List<String> all = new ArrayList<>(List.of("id: {identifier: true}"));
        all.addAll(List.of(fields));
        return custom(name, "id", all.toArray(String[]::new));
    }

    private Kind amounts(String first, String second) {
        bodies.put("source-a", "{\"id\":\"CUST-1\",\"amount\":" + first + "}");
        bodies.put("source-b", "{\"id\":\"CUST-1\",\"amount\":" + second + "}");
        return onlyFinding(build(List.of(source("source-a", AMOUNT), source("source-b", AMOUNT)),
                RestClient.create())).kind();
    }

    private static ConsistencyFinding onlyFinding(ContextResponse response) {
        assertThat(response.findings()).hasSize(1);
        return response.findings().get(0);
    }

    /** Reads the body as the adapter reads it, then scrubs it. */
    private JsonNode scrub(List<ConfiguredJsonSource> sources, String body) {
        ConfiguredJsonSource source = sources.get(0);
        bodies.put(source.transport().name(), body);
        ConfiguredJsonPayload read = new ConfiguredJsonDataSourceAdapter(source, RestClient.create())
                .fetch(DataRequest.of("CUSTOMER", "CUST-1"));
        ScrubResult result = engine(sources, policy()).scrub(read, context());
        return result.tree();
    }

    private static ConfiguredJsonPayload payload(String sourceName, String body) {
        return new ConfiguredJsonPayload(sourceName, (ObjectNode) JsonMapper.shared().readTree(body));
    }

    private static <T> DataSourceAdapter<T> javaFirst(String name, T record) {
        @SuppressWarnings("unchecked")
        Class<T> type = (Class<T>) record.getClass();
        return new DataSourceAdapter<>() {
            @Override public String sourceName() { return name; }
            @Override public Class<T> responseType() { return type; }
            @Override public T fetch(DataRequest request) { return record; }
        };
    }

    private static PrivacyPolicyResolver policy() {
        return new ProfilePrivacyPolicyResolver(PrivacyProfiles.fromYaml(
                new ByteArrayInputStream(PROFILE.getBytes(StandardCharsets.UTF_8))));
    }

    private static ConfiguredJsonScrubbingEngine engine(List<ConfiguredJsonSource> sources,
                                                        PrivacyPolicyResolver policy) {
        SyntheticValueSource synthetics = new HmacSyntheticGenerator(KEYS, VOCABULARY);
        ValueTokenSource tokens = new HmacValueTokenSource(KEYS);
        Map<String, ConfiguredJsonSource> byName = new LinkedHashMap<>();
        sources.forEach(s -> byName.put(s.transport().name(), s));
        return new ConfiguredJsonScrubbingEngine(
                new JsonTreeScrubbingEngine(new DefaultFieldMetadataResolver(), policy, synthetics, tokens),
                byName, policy, synthetics, tokens);
    }

    private static OrchestrationOptions linking() {
        return linking(new KeyResolvers(List.of()), CLOCK);
    }

    private static OrchestrationOptions linking(KeyResolvers resolvers, Clock clock) {
        LinkKeys keys = new LinkKeys(id -> (id.equals("link-key")
                ? "link-key-material-0123456789abcdef0123456789"
                : "pseudo-key-material-0123456789abcdef012345").getBytes(StandardCharsets.UTF_8),
                "link-key", "pseudo-key");
        LinkCodec codec = new LinkCodec(new LinkSettings("link-key", Optional.of(Duration.ofMinutes(30)), 1024,
                true, Duration.ofSeconds(5)), keys, clock);
        return OrchestrationOptions.defaults()
                .withLinks(new OrchestrationOptions.LinkIssuing(codec, 50, resolvers, Map.of(), clock))
                .withFollow(OrchestrationOptions.FollowSettings.of(
                        new LinkAttemptGate(codec, new InMemoryLinkAttemptLimiter(3, Duration.ofMinutes(10), clock)),
                        keys, resolvers, new ResolverInvoker(PrivacyMetrics.none())));
    }

    private ContextResponse build(List<ConfiguredJsonSource> sources, RestClient client,
                                  DataSourceAdapter<?>... others) {
        return build(sources, client, OrchestrationOptions.defaults(), List.of(others),
                ContextRequest.comparison("CUSTOMER", "CUST-1", Set.of(), "compare_entity_sources"));
    }

    private ContextResponse build(List<ConfiguredJsonSource> sources, RestClient client, OrchestrationOptions options,
                                  List<DataSourceAdapter<?>> others, ContextRequest request) {
        return orchestrator(sources, client, options, others).buildContext(request, context(), caller());
    }

    private static InvestigationContext caller() {
        return new InvestigationContext("investigator-1", "client-1", "CASE-1", Set.of(), SourceGrant.of(Set.of("*")));
    }

    private DefaultContextOrchestrator orchestrator(List<ConfiguredJsonSource> sources, RestClient client,
                                                    OrchestrationOptions options, List<DataSourceAdapter<?>> others) {
        return orchestrator(sources, client, options, others, RequestLimits.DEFAULT);
    }

    private DefaultContextOrchestrator orchestrator(List<ConfiguredJsonSource> sources, RestClient client,
                                                    OrchestrationOptions options, List<DataSourceAdapter<?>> others,
                                                    RequestLimits limits) {
        FieldMetadataResolver resolver = new DefaultFieldMetadataResolver();
        List<DataSourceAdapter<?>> adapters = new ArrayList<>(others);
        sources.forEach(s -> adapters.add(new ConfiguredJsonDataSourceAdapter(s, client)));
        List<LlmResponseValidator> validators = List.of(new RawValueLeakValidator(), new SensitivePatternValidator());
        PrivacyPolicyResolver policy = policy();
        return new DefaultContextOrchestrator(adapters, engine(sources, policy), resolver, validators,
                new HmacSyntheticGenerator(KEYS, VOCABULARY), new ParameterFingerprinter(KEYS),
                new AuditRecorder(auditEvents::add, CLOCK, "test-379"), new PassThroughIdentityResolver(),
                new SourceFanOut(SourceCircuitBreaker.disabled(), CLOCK, SourceFanOutOptions.defaults()),
                new InMemoryScopeBudget(), limits, new NamespaceCorrelationService(resolver),
                new SourceAliasing(new HmacValueTokenSource(KEYS)), PrivacyMetrics.none(), options);
    }

    private static PrivacyContext context() {
        return new PrivacyContext("SCOPE-1", PrivacyScopeType.INVESTIGATION, "DEFAULT", "investigation",
                Instant.parse("2030-01-01T00:00:00Z"),
                PseudonymisationVersion.HMAC_SHA256_V1.withKey("v1").withVocabulary(VOCABULARY.id()));
    }
}
