package io.github.aindriub.dataprism.orchestration;

import io.github.aindriub.dataprism.audit.AuditRecorder;
import io.github.aindriub.dataprism.core.engine.DefaultFieldMetadataResolver;
import io.github.aindriub.dataprism.core.limits.InMemoryScopeBudget;
import io.github.aindriub.dataprism.core.limits.RequestLimits;
import io.github.aindriub.dataprism.core.metrics.PrivacyMetrics;
import io.github.aindriub.dataprism.core.model.ScrubResult;
import io.github.aindriub.dataprism.core.model.PrivacyContext;
import io.github.aindriub.dataprism.core.spi.DataRequest;
import io.github.aindriub.dataprism.core.spi.DataSourceAdapter;
import io.github.aindriub.dataprism.core.spi.FieldMetadataResolver;
import io.github.aindriub.dataprism.core.spi.PassThroughIdentityResolver;
import io.github.aindriub.dataprism.core.spi.ScrubbingEngine;
import io.github.aindriub.dataprism.pseudonymisation.HmacValueTokenSource;
import io.github.aindriub.dataprism.pseudonymisation.StaticSecretKeyProvider;
import io.github.aindriub.dataprism.validation.LlmResponseValidator;
import io.github.aindriub.dataprism.validation.SensitivePatternValidator;
import io.github.aindriub.dataprism.validation.ValidationResult;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Modifier;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The count the identity-resolver startup guard reads. It must not be able to report fewer sources than the
 * orchestrator serves, so the class, the method and the backing field are final and the count is fixed at
 * construction.
 */
class DefaultContextOrchestratorSourceCountTest {
    private static final Clock CLOCK = Clock.fixed(Instant.parse("2026-01-01T00:00:00Z"), ZoneOffset.UTC);
    private static final StaticSecretKeyProvider KEYS =
            StaticSecretKeyProvider.of("task-273-test-key-not-for-any-real-data-32b");

    private record Thing(String id) {
    }

    private static DataSourceAdapter<Thing> adapter(String name) {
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
                throw new AssertionError("counting sources must call no adapter method");
            }
        };
    }

    private static DefaultContextOrchestrator orchestrator(List<DataSourceAdapter<?>> adapters) {
        FieldMetadataResolver resolver = new DefaultFieldMetadataResolver();
        LlmResponseValidator ok = (response, prohibited, emitted, ctx) -> ValidationResult.ok();
        return new DefaultContextOrchestrator(
                adapters, new ScrubbingEngine() {
                    @Override
                    public ScrubResult scrub(Object source, PrivacyContext context) {
                        throw new AssertionError();
                    }
                }, resolver, List.of(ok, new SensitivePatternValidator()),
                (subjectId, namespace, ctx) -> "SUBJ-1", new ParameterFingerprinter(KEYS),
                new AuditRecorder(e -> { }, CLOCK, "test-273"), new PassThroughIdentityResolver(),
                new SourceFanOut(SourceCircuitBreaker.disabled(), Clock.systemUTC(), SourceFanOutOptions.defaults()),
                new InMemoryScopeBudget(), RequestLimits.DEFAULT, new NamespaceCorrelationService(resolver),
                new SourceAliasing(new HmacValueTokenSource(KEYS)), PrivacyMetrics.none(),
                OrchestrationOptions.defaults());
    }

    @Test
    void the_count_is_the_number_of_adapters() {
        assertThat(orchestrator(List.of()).sourceCount()).isZero();
        assertThat(orchestrator(List.of(adapter("a"))).sourceCount()).isEqualTo(1);
        assertThat(orchestrator(List.of(adapter("a"), adapter("b"), adapter("c"))).sourceCount()).isEqualTo(3);
    }

    @Test
    void the_count_does_not_change_when_the_caller_mutates_the_list_it_passed_in() {
        List<DataSourceAdapter<?>> passed = new ArrayList<>(List.of(adapter("a"), adapter("b")));
        DefaultContextOrchestrator orchestrator = orchestrator(passed);
        passed.clear();
        assertThat(orchestrator.sourceCount()).isEqualTo(2);
    }

    @Test
    void class_method_and_backing_field_are_final() throws Exception {
        assertThat(Modifier.isFinal(DefaultContextOrchestrator.class.getModifiers())).isTrue();
        var method = DefaultContextOrchestrator.class.getMethod("sourceCount");
        assertThat(Modifier.isFinal(method.getModifiers())).isTrue();
        assertThat(Modifier.isPublic(method.getModifiers())).isTrue();
        var field = DefaultContextOrchestrator.class.getDeclaredField("sourceCount");
        assertThat(Modifier.isFinal(field.getModifiers())).isTrue();
        assertThat(Modifier.isPrivate(field.getModifiers())).isTrue();
        assertThat(field.getType()).isEqualTo(int.class);
    }
}
