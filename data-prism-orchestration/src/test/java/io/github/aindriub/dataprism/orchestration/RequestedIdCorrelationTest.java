package io.github.aindriub.dataprism.orchestration;

import io.github.aindriub.dataprism.annotations.DataClassification;
import io.github.aindriub.dataprism.annotations.InternalIdentifier;
import io.github.aindriub.dataprism.annotations.LlmExposedModel;
import io.github.aindriub.dataprism.annotations.PrivacyAction;
import io.github.aindriub.dataprism.annotations.PrivacyNamespace;
import io.github.aindriub.dataprism.annotations.SensitiveData;
import io.github.aindriub.dataprism.annotations.SensitiveObject;
import io.github.aindriub.dataprism.annotations.SubjectIdentifier;
import io.github.aindriub.dataprism.audit.AuditRecorder;
import io.github.aindriub.dataprism.core.engine.DefaultFieldMetadataResolver;
import io.github.aindriub.dataprism.core.limits.InMemoryScopeBudget;
import io.github.aindriub.dataprism.core.limits.RequestLimits;
import io.github.aindriub.dataprism.core.metrics.PrivacyMetrics;
import io.github.aindriub.dataprism.core.model.ConsistencyFinding;
import io.github.aindriub.dataprism.core.model.InvestigationContext;
import io.github.aindriub.dataprism.core.model.PrivacyContext;
import io.github.aindriub.dataprism.core.model.PrivacyScopeType;
import io.github.aindriub.dataprism.core.model.PseudonymisationVersion;
import io.github.aindriub.dataprism.core.model.ScrubResult;
import io.github.aindriub.dataprism.core.model.SourceGrant;
import io.github.aindriub.dataprism.core.spi.DataRequest;
import io.github.aindriub.dataprism.core.spi.DataSourceAdapter;
import io.github.aindriub.dataprism.core.spi.EntityCorrelationService.SourceRecord;
import io.github.aindriub.dataprism.core.spi.FieldMetadataResolver;
import io.github.aindriub.dataprism.core.spi.IdentityResolver;
import io.github.aindriub.dataprism.core.spi.ScrubbingEngine;
import io.github.aindriub.dataprism.pseudonymisation.HmacValueTokenSource;
import io.github.aindriub.dataprism.pseudonymisation.StaticSecretKeyProvider;
import io.github.aindriub.dataprism.validation.LlmResponseValidator;
import io.github.aindriub.dataprism.validation.ValidationResult;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

/** A value about the id a source was asked for is the record's own (OD-378-4). */
class RequestedIdCorrelationTest {

    @LlmExposedModel
    record Customer(
            @InternalIdentifier String customerId,
            @SensitiveData(classifications = DataClassification.PII, namespace = PrivacyNamespace.PERSON_NAME,
                    suggestedAction = PrivacyAction.SYNTHESIZE) String name) {
    }

    /** The applicant and the guarantor named by {@code subject=}. */
    @LlmExposedModel
    record Loan(
            @InternalIdentifier String applicationId,
            @SubjectIdentifier(role = "applicant") String applicantId,
            @SensitiveData(classifications = DataClassification.PII, namespace = PrivacyNamespace.PERSON_NAME,
                    suggestedAction = PrivacyAction.SYNTHESIZE, subject = "applicantId") String applicantName,
            @SubjectIdentifier(role = "guarantor") String guarantorId,
            @SensitiveData(classifications = DataClassification.PII, namespace = PrivacyNamespace.PERSON_NAME,
                    suggestedAction = PrivacyAction.SYNTHESIZE, subject = "guarantorId") String guarantorName) {
    }

    @SensitiveObject
    record Party(
            @InternalIdentifier String id,
            @SensitiveData(classifications = DataClassification.PII, namespace = PrivacyNamespace.PERSON_NAME,
                    suggestedAction = PrivacyAction.SYNTHESIZE) String name) {
    }

    /** The applicant and the guarantor as nested objects with identifiers of their own. */
    @LlmExposedModel
    record NestedLoan(@InternalIdentifier String applicationId, Party applicant, Party guarantor) {
    }

    private static final Clock CLOCK = Clock.fixed(Instant.parse("2026-01-01T00:00:00Z"), ZoneOffset.UTC);
    private static final StaticSecretKeyProvider KEYS =
            StaticSecretKeyProvider.of("development-only-key-not-for-any-real-data");
    private static final PrivacyContext CONTEXT = new PrivacyContext("C", PrivacyScopeType.CASE, "DEFAULT", "test",
            Instant.parse("2030-01-01T00:00:00Z"), PseudonymisationVersion.HMAC_SHA256_V1);
    private static final FieldMetadataResolver RESOLVER = new DefaultFieldMetadataResolver();

    private static Loan loan(String applicantId, String applicantName) {
        return new Loan("APP-7", applicantId, applicantName, "G-2", "Cy Marsh");
    }

    private static NestedLoan nestedLoan(String applicantId, String applicantName) {
        return new NestedLoan("APP-7", new Party(applicantId, applicantName), new Party("G-2", "Cy Marsh"));
    }

    private static List<ConsistencyFinding.Kind> kinds(Object loan) {
        return new NamespaceCorrelationService(RESOLVER).correlate(List.of(
                asked("crm", new Customer("C-1", "Ann Quill")), asked("loans", loan)), CONTEXT)
                .stream().map(ConsistencyFinding::kind).toList();
    }

    private static SourceRecord asked(String source, Object record) {
        return new SourceRecord(source, record, Optional.empty(), Optional.of("C-1"));
    }

    @Test
    void anApplicantNamedBySubjectIsComparedAndTheGuarantorIsNot() {
        assertThat(kinds(loan("C-1", "Bea Holt"))).containsExactly(ConsistencyFinding.Kind.INCONSISTENT);
        assertThat(kinds(loan("C-1", "Ann Quill"))).containsExactly(ConsistencyFinding.Kind.CONSISTENT);
    }

    @Test
    void anApplicantWithAnIdentifierOfItsOwnIsComparedAndTheGuarantorIsNot() {
        assertThat(kinds(nestedLoan("C-1", "Bea Holt"))).containsExactly(ConsistencyFinding.Kind.INCONSISTENT);
        assertThat(kinds(nestedLoan("C-1", "Ann Quill"))).containsExactly(ConsistencyFinding.Kind.CONSISTENT);
    }

    @Test
    void theOldConstructorsGiveTheOldRule() {
        var records = List.of(new SourceRecord("crm", new Customer("C-1", "Ann Quill")),
                new SourceRecord("loans", loan("C-1", "Bea Holt"), Optional.empty()));

        assertThat(new NamespaceCorrelationService(RESOLVER).correlate(records, CONTEXT))
                .extracting(ConsistencyFinding::kind)
                .containsExactly(ConsistencyFinding.Kind.MISSING_IN_SOME_SOURCES);
    }

    @Test
    void aSourceRecordPrintsNeitherTheRequestedIdNorTheRecordAndABlankIdIsNone() {
        var record = asked("loans", loan("C-1", "Bea Holt"));

        assertThat(record.toString()).contains("loans").doesNotContain("C-1", "Bea Holt", "APP-7");
        assertThat(new SourceRecord("a", new Object(), Optional.empty(), Optional.of("  ")).requestedId())
                .isEmpty();
    }

    // The caller asks for CAN-1; loans is keyed by its own L-C-9, which is the key that counts.
    @Test
    void theOrchestratorPassesTheKeyOfEachSourcesOwnRequest() {
        ContextResponse other = compare(loan("L-C-9", "Bea Holt"));
        ContextResponse same = compare(loan("L-C-9", "Ann Quill"));

        assertThat(other.findings()).extracting(ConsistencyFinding::kind)
                .containsExactly(ConsistencyFinding.Kind.INCONSISTENT);
        assertThat(same.findings()).extracting(ConsistencyFinding::kind)
                .containsExactly(ConsistencyFinding.Kind.CONSISTENT);
        assertThat(other.sources().keySet().stream()
                .flatMap(key -> other.fieldsFor(key, PrivacyNamespace.PERSON_NAME).stream()))
                .containsExactlyInAnyOrder("name", "applicantName");
    }

    private static ContextResponse compare(Loan loan) {
        ScrubbingEngine scrubber = (source, ctx) ->
                new ScrubResult(JsonMapper.builder().build().createObjectNode().put("value", "ok"), Set.of());
        LlmResponseValidator pass = (response, prohibited, emitted, ctx) -> ValidationResult.ok();
        Map<String, String> keys = Map.of("crm", "C-1", "loans", "L-C-9");
        IdentityResolver identities = new IdentityResolver() {
            @Override
            public CanonicalId resolve(SourceRef ref) {
                return new CanonicalId("CAN-1");
            }

            @Override
            public List<SourceRef> expand(CanonicalId id, List<String> sourceNames) {
                return sourceNames.stream().map(name -> new SourceRef(name, keys.get(name))).toList();
            }
        };
        var orchestrator = new DefaultContextOrchestrator(
                List.of(source("crm", new Customer("C-1", "Ann Quill")), source("loans", loan)),
                scrubber, RESOLVER, List.of(pass), (subjectId, namespace, ctx) -> "SUBJ-1",
                new ParameterFingerprinter(KEYS), new AuditRecorder(event -> { }, CLOCK, "test-1"), identities,
                new SourceFanOut(SourceCircuitBreaker.disabled(), Clock.systemUTC(), SourceFanOutOptions.defaults()),
                new InMemoryScopeBudget(), RequestLimits.DEFAULT, new NamespaceCorrelationService(RESOLVER),
                new SourceAliasing(new HmacValueTokenSource(KEYS)), PrivacyMetrics.none(),
                OrchestrationOptions.defaults());
        return orchestrator.buildContext(
                ContextRequest.comparison("CUSTOMER", "CAN-1", Set.of(), "compare_entity_sources"), CONTEXT,
                new InvestigationContext("investigator-1", "client-1", "CASE-1", Set.of(),
                        SourceGrant.of(Set.of("*"))));
    }

    @SuppressWarnings("unchecked")
    private static <T> DataSourceAdapter<T> source(String name, T record) {
        return new DataSourceAdapter<>() {
            @Override
            public String sourceName() {
                return name;
            }

            @Override
            public Class<T> responseType() {
                return (Class<T>) record.getClass();
            }

            @Override
            public T fetch(DataRequest request) {
                return record;
            }
        };
    }
}
