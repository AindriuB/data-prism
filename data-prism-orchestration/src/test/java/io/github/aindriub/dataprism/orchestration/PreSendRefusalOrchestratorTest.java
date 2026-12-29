package io.github.aindriub.dataprism.orchestration;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import io.github.aindriub.dataprism.annotations.PrivacyAction;
import io.github.aindriub.dataprism.audit.AuditEvent;
import io.github.aindriub.dataprism.audit.AuditRecorder;
import io.github.aindriub.dataprism.core.engine.DefaultFieldMetadataResolver;
import io.github.aindriub.dataprism.core.limits.InMemoryScopeBudget;
import io.github.aindriub.dataprism.core.limits.RequestLimits;
import io.github.aindriub.dataprism.core.metrics.Metric;
import io.github.aindriub.dataprism.core.metrics.PrivacyMetrics;
import io.github.aindriub.dataprism.core.model.InvestigationContext;
import io.github.aindriub.dataprism.core.model.PrivacyContext;
import io.github.aindriub.dataprism.core.model.PrivacyScopeType;
import io.github.aindriub.dataprism.core.model.PseudonymisationVersion;
import io.github.aindriub.dataprism.core.model.ScrubResult;
import io.github.aindriub.dataprism.core.model.SourceGrant;
import io.github.aindriub.dataprism.core.refusal.PrivacyRefusedException;
import io.github.aindriub.dataprism.core.spi.DataRequest;
import io.github.aindriub.dataprism.core.spi.DataSourceAdapter;
import io.github.aindriub.dataprism.core.spi.PassThroughIdentityResolver;
import io.github.aindriub.dataprism.core.spi.ScrubbingEngine;
import io.github.aindriub.dataprism.core.spi.SourceCallRefusedException;
import io.github.aindriub.dataprism.pseudonymisation.HmacValueTokenSource;
import io.github.aindriub.dataprism.pseudonymisation.StaticSecretKeyProvider;
import io.github.aindriub.dataprism.validation.LlmResponseValidator;
import io.github.aindriub.dataprism.validation.ValidationResult;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import tools.jackson.databind.json.JsonMapper;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Function;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** What the caller, the audit and the log learn when a source refuses a call before sending. */
class PreSendRefusalOrchestratorTest {

    private static final Clock CLOCK = Clock.fixed(Instant.parse("2026-01-01T00:00:00Z"), ZoneOffset.UTC);
    private static final StaticSecretKeyProvider KEYS = StaticSecretKeyProvider.of("development-only-key-not-for-any-real-data");
    private static final JsonMapper MAPPER = JsonMapper.builder().build();
    private static final String SENTINEL = "SENTINEL-upstream-value-7731";

    private record Thing(String id, String value) {
    }

    private static DataSourceAdapter<Thing> source(String name, Function<DataRequest, Thing> fetch) {
        return new DataSourceAdapter<>() {
            @Override
            public String sourceName() {
                return name;
            }

            @Override
            public Class<Thing> responseType() {
                return Thing.class;
            }

            @Override
            public Thing fetch(DataRequest request) {
                return fetch.apply(request);
            }
        };
    }

    private static DataSourceAdapter<Thing> answering(String name, String value) {
        return source(name, r -> new Thing("1", value));
    }

    private static DataSourceAdapter<Thing> noData(String name) {
        return source(name, r -> null);
    }

    /** Refuses the call before sending, with a message that carries an upstream-looking value. */
    private static DataSourceAdapter<Thing> refusing(String name, String code) {
        return source(name, r -> {
            throw new SourceCallRefusedException(code, "source refused " + SENTINEL);
        });
    }

    private static final class Harness {
        final List<AuditEvent> events = new ArrayList<>();
        final AtomicInteger withheld = new AtomicInteger();
        final AtomicInteger errors = new AtomicInteger();
        final DefaultContextOrchestrator orchestrator;

        Harness(DataSourceAdapter<?>... adapters) {
            this((tree, prohibited, emitted, ctx) -> ValidationResult.ok(), adapters);
        }

        Harness(LlmResponseValidator ok, DataSourceAdapter<?>... adapters) {
            PrivacyMetrics metrics = new PrivacyMetrics() {
                @Override
                public void increment(Metric metric) {
                    if (metric == Metric.PRIVACY_SOURCE_WITHHELD) {
                        withheld.incrementAndGet();
                    }
                }

                @Override
                public void increment(Metric metric, String sourceName) {
                    if (metric == Metric.SOURCE_ERRORS) {
                        errors.incrementAndGet();
                    }
                }

                @Override
                public void record(Metric metric, String sourceName, java.time.Duration duration) {
                }
            };
            // A value "bad" is refused by the scrubber with its own code.
            ScrubbingEngine scrubber = (record, ctx) -> {
                String value = ((Thing) record).value();
                if (value.equals("bad")) {
                    throw new PrivacyRefusedException("SCRUB_CODE", "$.value", "scrub refused");
                }
                return new ScrubResult(MAPPER.createObjectNode().put("value", value), Set.of(),
                        Map.of("/value", PrivacyAction.PASS_THROUGH));
            };
            var resolver = new DefaultFieldMetadataResolver();
            orchestrator = new DefaultContextOrchestrator(List.of(adapters), scrubber, resolver, List.of(ok),
                    (subjectId, namespace, ctx) -> "SUBJ-1", new ParameterFingerprinter(KEYS),
                    new AuditRecorder(events::add, CLOCK, "test-1"), new PassThroughIdentityResolver(),
                    new SourceFanOut(SourceCircuitBreaker.disabled(), Clock.systemUTC(),
                            SourceFanOutOptions.defaults().withMetrics(metrics)),
                    new InMemoryScopeBudget(), RequestLimits.DEFAULT, new NamespaceCorrelationService(resolver),
                    new SourceAliasing(new HmacValueTokenSource(KEYS)), metrics, OrchestrationOptions.defaults());
        }

        ContextResponse run() {
            return orchestrator.buildContext(ContextRequest.of("THING", "1"), context(), caller());
        }
    }

    private static PrivacyContext context() {
        return new PrivacyContext("SCOPE-1", PrivacyScopeType.CASE, "DEFAULT", "test",
                Instant.parse("2030-01-01T00:00:00Z"), PseudonymisationVersion.HMAC_SHA256_V1);
    }

    private static InvestigationContext caller() {
        return new InvestigationContext("investigator-1", "client-1", "CASE-1", Set.of(), SourceGrant.of(Set.of("*")));
    }

    @Test
    void aSourceRefusedBeforeSendingIsWithheldWhileTheOtherSourcesAnswer() {
        var h = new Harness(refusing("alpha-api", "SOURCE_PATH_NOT_ALLOWED"), answering("beta-api", "b"),
                answering("gamma-api", "c"));

        ContextResponse response = h.run();

        assertThat(response.sources().values()).extracting(SourceResult::status)
                .containsExactlyInAnyOrder("ANSWERED", "ANSWERED", "REFUSED");
        assertThat(h.events).singleElement().satisfies(e -> {
            assertThat(e.policyDecision()).isEqualTo("ALLOW");
            assertThat(e.sourceSystems()).contains("alpha-api:REFUSED", "beta-api:ANSWERED",
                    "gamma-api:ANSWERED");
            assertThat(e.fieldDispositions()).containsEntry("alpha-api:<refused>", "REFUSED:SOURCE_PATH_NOT_ALLOWED");
            assertThat(e.fieldDispositions().keySet()).filteredOn(k -> k.startsWith("alpha-api:"))
                    .containsExactly("alpha-api:<refused>");
        });
        assertThat(h.withheld).hasValue(1);
        assertThat(h.errors).hasValue(0);
    }

    private static void assertRefusedWith(Harness h, String code) {
        assertThatThrownBy(h::run).isInstanceOfSatisfying(PrivacyRefusedException.class, e -> {
            assertThat(e.code()).isEqualTo(code);
            assertThat(e.path()).isEqualTo("$");
        });
        assertThat(h.events).singleElement().satisfies(e -> {
            assertThat(e.policyDecision()).isEqualTo("DENY:" + code);
            assertThat(e.fieldDispositions()).containsEntry("alpha-api:<refused>", "REFUSED:" + code);
        });
    }

    @Test
    void theOnlySourceRefusedForItsPathRefusesTheCallWithTheCode() {
        assertRefusedWith(new Harness(refusing("alpha-api", "SOURCE_PATH_NOT_ALLOWED")), "SOURCE_PATH_NOT_ALLOWED");
    }

    @Test
    void theOnlySourceRefusedForAHeaderRefusesTheCallWithTheCode() {
        assertRefusedWith(new Harness(refusing("alpha-api", "SOURCE_HEADER_NOT_ALLOWED")),
                "SOURCE_HEADER_NOT_ALLOWED");
    }

    @Test
    void aSourceWithNoDataBesideTheRefusedOneStillRefusesTheCallWithTheCode() {
        assertRefusedWith(new Harness(refusing("alpha-api", "SOURCE_PATH_NOT_ALLOWED"), noData("beta-api")),
                "SOURCE_PATH_NOT_ALLOWED");
    }

    @Test
    void aScrubRefusalBesideThePreSendRefusalWinsTheCallsCode() {
        var h = new Harness(refusing("alpha-api", "SOURCE_PATH_NOT_ALLOWED"), answering("beta-api", "bad"));

        assertThatThrownBy(h::run).isInstanceOfSatisfying(PrivacyRefusedException.class,
                e -> assertThat(e.code()).isEqualTo("SCRUB_CODE"));
        assertThat(h.events).singleElement().satisfies(e -> {
            assertThat(e.policyDecision()).isEqualTo("DENY:SCRUB_CODE");
            assertThat(e.fieldDispositions()).containsEntry("alpha-api:<refused>", "REFUSED:SOURCE_PATH_NOT_ALLOWED")
                    .containsEntry("beta-api:<refused>", "REFUSED:SCRUB_CODE");
        });
    }

    @Test
    void aValidationRefusalBesideThePreSendRefusalWinsTheCallsCode() {
        LlmResponseValidator rejecting = (tree, prohibited, emitted, ctx) -> ValidationResult.failed(
                List.of(new io.github.aindriub.dataprism.validation.Violation("/value", "X", "TEST")));
        var h = new Harness(rejecting, refusing("alpha-api", "SOURCE_PATH_NOT_ALLOWED"),
                answering("beta-api", "b"));

        assertThatThrownBy(h::run).isInstanceOfSatisfying(PrivacyRefusedException.class,
                e -> assertThat(e.code()).isEqualTo("VALIDATION_FAILED"));
        assertThat(h.events).singleElement().satisfies(e -> {
            assertThat(e.policyDecision()).isEqualTo("DENY:VALIDATION_FAILED");
            assertThat(e.fieldDispositions()).containsEntry("alpha-api:<refused>", "REFUSED:SOURCE_PATH_NOT_ALLOWED")
                    .containsEntry("beta-api:<refused>", "REFUSED:VALIDATION_FAILED");
        });
    }

    @Test
    void theExceptionMessageReachesNeitherTheRefusalNorTheAuditNorTheLog() {
        Logger root = (Logger) LoggerFactory.getLogger(Logger.ROOT_LOGGER_NAME);
        ListAppender<ILoggingEvent> appender = new ListAppender<>();
        appender.start();
        Level before = root.getLevel();
        root.setLevel(Level.ALL);
        root.addAppender(appender);
        var h = new Harness(refusing("alpha-api", "SOURCE_PATH_NOT_ALLOWED"));
        PrivacyRefusedException refused;
        try {
            // A control line: the capture is attached and catches a line from any logger.
            LoggerFactory.getLogger("io.github.aindriub.dataprism.orchestration.control").info("control-line");
            refused = org.junit.jupiter.api.Assertions.assertThrows(PrivacyRefusedException.class, h::run);
        } finally {
            root.detachAppender(appender);
            root.setLevel(before);
        }

        // Non-vacuous: the refusal, the audit event and the capture each hold what they should.
        assertThat(refused.code()).isEqualTo("SOURCE_PATH_NOT_ALLOWED");
        assertThat(h.events).hasSize(1);
        assertThat(h.events.get(0).toString()).contains("SOURCE_PATH_NOT_ALLOWED");
        assertThat(appender.list).as("the capture is live").extracting(ILoggingEvent::getFormattedMessage)
                .contains("control-line");
        assertThat(refused.getMessage()).doesNotContain(SENTINEL);
        assertThat(h.events.get(0).toString()).doesNotContain(SENTINEL);
        assertThat(appender.list).noneMatch(e -> e.getFormattedMessage().contains(SENTINEL)
                || e.getThrowableProxy() != null && e.getThrowableProxy().getMessage() != null
                        && e.getThrowableProxy().getMessage().contains(SENTINEL));
    }
}
