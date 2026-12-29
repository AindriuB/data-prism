package io.github.aindriub.dataprism.orchestration;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.classic.spi.IThrowableProxy;
import ch.qos.logback.core.read.ListAppender;
import io.github.aindriub.dataprism.annotations.InternalIdentifier;
import io.github.aindriub.dataprism.annotations.LlmExposedModel;
import io.github.aindriub.dataprism.annotations.NonSensitive;
import io.github.aindriub.dataprism.audit.AuditEvent;
import io.github.aindriub.dataprism.audit.AuditRecorder;
import io.github.aindriub.dataprism.core.engine.DefaultFieldMetadataResolver;
import io.github.aindriub.dataprism.core.engine.JsonTreeScrubbingEngine;
import io.github.aindriub.dataprism.core.limits.InMemoryScopeBudget;
import io.github.aindriub.dataprism.core.limits.RequestLimits;
import io.github.aindriub.dataprism.core.metrics.PrivacyMetrics;
import io.github.aindriub.dataprism.core.model.Capability;
import io.github.aindriub.dataprism.core.model.InvestigationContext;
import io.github.aindriub.dataprism.core.model.PrivacyContext;
import io.github.aindriub.dataprism.core.model.PrivacyScopeType;
import io.github.aindriub.dataprism.core.model.PseudonymisationVersion;
import io.github.aindriub.dataprism.core.model.SourceGrant;
import io.github.aindriub.dataprism.core.policy.PrivacyProfile;
import io.github.aindriub.dataprism.core.policy.PrivacyProfiles;
import io.github.aindriub.dataprism.core.policy.ProfilePrivacyPolicyResolver;
import io.github.aindriub.dataprism.core.spi.DataRequest;
import io.github.aindriub.dataprism.core.spi.DataSourceAdapter;
import io.github.aindriub.dataprism.core.spi.PassThroughIdentityResolver;
import io.github.aindriub.dataprism.orchestration.catalog.RealNamesPolicy;
import io.github.aindriub.dataprism.pseudonymisation.HmacValueTokenSource;
import io.github.aindriub.dataprism.pseudonymisation.StaticSecretKeyProvider;
import io.github.aindriub.dataprism.validation.RawValueLeakValidator;
import io.github.aindriub.dataprism.validation.SensitivePatternValidator;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * A refused source's values stay prohibited, so that a second source cannot release one. Here the value is a
 * number. All values are invented.
 */
class RefusedSourceValueTest {

    private static final long ACCOUNT = 900412345678L;

    private static final Clock CLOCK = Clock.fixed(Instant.parse("2026-01-01T00:00:00Z"), ZoneOffset.UTC);
    private static final StaticSecretKeyProvider KEYS =
            StaticSecretKeyProvider.of("development-only-key-not-for-any-real-data");

    record Account(long number) {
    }

    /** A record at an Object position: the source that returns it is refused. */
    @LlmExposedModel
    record Refused(@InternalIdentifier String id, @NonSensitive(reason = "x") Object account) {
    }

    @LlmExposedModel
    record Carrier(@InternalIdentifier String id, @NonSensitive(reason = "x") long reference) {
    }

    @SuppressWarnings({"unchecked", "rawtypes"})
    private static DataSourceAdapter<?> adapter(String name, Object record) {
        return new DataSourceAdapter() {
            @Override
            public String sourceName() {
                return name;
            }

            @Override
            public Class responseType() {
                return record.getClass();
            }

            @Override
            public Object fetch(DataRequest request) {
                return record;
            }
        };
    }

    private static Map<String, PrivacyProfile> defaultProfiles() {
        try (InputStream in = PrivacyProfiles.class.getResourceAsStream("/privacy-profiles-default.yaml")) {
            return PrivacyProfiles.fromYaml(in);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static ContextResponse respond(List<AuditEvent> events, Object a, Object b) {
        var resolver = new DefaultFieldMetadataResolver();
        var scrubber = new JsonTreeScrubbingEngine(resolver, new ProfilePrivacyPolicyResolver(defaultProfiles()),
                (subject, namespace, ctx) -> "synthetic");
        var orchestrator = new DefaultContextOrchestrator(
                // A third source answers, so that the request returns a response to look at.
                List.of(adapter("a", a), adapter("b", b), adapter("c", new Carrier("c-1", 17L))),
                scrubber, resolver,
                List.of(new RawValueLeakValidator(), new SensitivePatternValidator()),
                (subjectId, namespace, ctx) -> "SUBJ-1",
                new ParameterFingerprinter(KEYS),
                new AuditRecorder(events::add, CLOCK, "test-1"),
                new PassThroughIdentityResolver(),
                new SourceFanOut(SourceCircuitBreaker.disabled(), Clock.systemUTC(), SourceFanOutOptions.defaults()),
                new InMemoryScopeBudget(), RequestLimits.DEFAULT,
                new NamespaceCorrelationService(resolver),
                new SourceAliasing(new HmacValueTokenSource(KEYS)),
                PrivacyMetrics.none(),
                OrchestrationOptions.defaults().withRealNames(new RealNamesPolicy(List.of("SCOPE-1"))));
        return orchestrator.buildContext(ContextRequest.of("THING", "1"),
                new PrivacyContext("SCOPE-1", PrivacyScopeType.CASE, "DEFAULT", "test",
                        Instant.parse("2030-01-01T00:00:00Z"), PseudonymisationVersion.HMAC_SHA256_V1),
                new InvestigationContext("investigator-1", "client-1", "CASE-1",
                        Set.of(Capability.EXPOSE_SOURCE_NAMES), SourceGrant.of(Set.of("*"))));
    }

    /** The messages of a logged exception, its causes and its suppressed ones. */
    private static Stream<String> thrownMessages(IThrowableProxy thrown) {
        if (thrown == null) {
            return Stream.empty();
        }
        return Stream.of(Stream.of(thrown.getMessage()), thrownMessages(thrown.getCause()),
                        Stream.of(thrown.getSuppressed()).flatMap(RefusedSourceValueTest::thrownMessages))
                .flatMap(messages -> messages);
    }

    @Test
    @DisplayName("a second source that carries a refused source's account number is withheld")
    void aRefusedSourcesNumberCannotLeaveThroughAnotherSource() {
        var logger = (Logger) LoggerFactory.getLogger(Logger.ROOT_LOGGER_NAME);
        var log = new ListAppender<ILoggingEvent>();
        log.start();
        logger.addAppender(log);
        var events = new ArrayList<AuditEvent>();
        ContextResponse response;
        try {
            response = respond(events, new Refused("a-1", new Account(ACCOUNT)), new Carrier("b-1", ACCOUNT));
        } finally {
            logger.detachAppender(log);
        }

        assertThat(response.sources().get("a").status()).isEqualTo("REFUSED");
        assertThat(response.sources().get("b").status()).isEqualTo("REFUSED");
        assertThat(response.sources().get("b").entity()).isNull();
        assertThat(response.sources().get("c").status()).isEqualTo("ANSWERED");
        String number = Long.toString(ACCOUNT);
        assertThat(JsonMapper.builder().build().writeValueAsString(response)).doesNotContain(number);
        assertThat(log.list)
                .flatExtracting(event -> Stream.concat(Stream.of(event.getFormattedMessage()),
                        thrownMessages(event.getThrowableProxy())).toList())
                .noneMatch(message -> String.valueOf(message).contains(number));
        assertThat(events.toString()).doesNotContain(number);
    }
}
