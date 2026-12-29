package io.github.aindriub.dataprism.orchestration.batch;

import io.github.aindriub.dataprism.audit.AuditEvent;
import io.github.aindriub.dataprism.core.metrics.Metric;
import io.github.aindriub.dataprism.core.model.Capability;
import io.github.aindriub.dataprism.core.refusal.PrivacyRefusedException;
import io.github.aindriub.dataprism.orchestration.AuditedRefusalException;
import io.github.aindriub.dataprism.orchestration.ContextRequest;
import io.github.aindriub.dataprism.orchestration.DenialAuditFailedException;
import io.github.aindriub.dataprism.validation.ValidationResult;
import io.github.aindriub.dataprism.validation.Violation;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import tools.jackson.databind.json.JsonMapper;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.OptionalInt;
import java.util.Set;

import static io.github.aindriub.dataprism.orchestration.batch.BatchRig.caller;
import static io.github.aindriub.dataprism.orchestration.batch.BatchRig.context;
import static io.github.aindriub.dataprism.orchestration.batch.BatchRig.items;
import static io.github.aindriub.dataprism.orchestration.batch.BatchRig.outcomes;
import static io.github.aindriub.dataprism.orchestration.batch.BatchRig.rig;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** What {@code get_entity_contexts} audits, validates again, counts, and withholds. */
@Timeout(60)
class EntityContextBatchAuditTest {

    private static final String BATCH = "get_entity_contexts";

    private static BatchSettings capped(int cap) {
        return new BatchSettings(16, 64, List.of(), OptionalInt.of(cap), Duration.ofSeconds(30));
    }

    private static int bytes(BatchResponse response) {
        return JsonMapper.builder().build().writeValueAsString(response).getBytes(StandardCharsets.UTF_8).length;
    }

    private static String code(Throwable thrown) {
        return ((PrivacyRefusedException) thrown).code();
    }

    private static List<String> decisions(BatchRig rig) {
        return rig.events.stream().map(AuditEvent::policyDecision).toList();
    }

    private static List<String> subjects(BatchRig rig) {
        return rig.events.stream().map(AuditEvent::subjectPseudonym).toList();
    }

    private static boolean isEnvelope(AuditEvent event) {
        return event.subjectPseudonym().isEmpty() && event.sourceSystems().isEmpty()
                && event.policyDecision().equals("ALLOW");
    }

    // ---- AC8 ----

    @Test
    @DisplayName("one event per item in input order, then one envelope, all with the batch's id and tool")
    void oneEventPerItemThenAnEnvelope() {
        var rig = rig();

        BatchResponse response = rig.run("1", "nodata-2", "3");

        assertThat(subjects(rig)).containsExactly("SUBJ-1", "SUBJ-nodata-2", "SUBJ-3", "");
        assertThat(decisions(rig)).containsExactly("ALLOW", "DENY:NO_SOURCE_DATA", "ALLOW", "ALLOW");
        assertThat(rig.events).allSatisfy(event -> {
            assertThat(event.correlationId()).isEqualTo(response.correlationId());
            assertThat(event.tool()).isEqualTo(BATCH);
        });
        AuditEvent envelope = rig.events.get(3);
        assertThat(envelope.sourceSystems()).isEmpty();
        assertThat(envelope.fieldDispositions()).containsOnlyKeys("names");
    }

    @Test
    @DisplayName("an item's event has the fields a single call's event has")
    void itemEventHasTheSingleCallsFields() {
        var batched = rig();
        var single = rig();
        var item = new ContextRequest("THING", "1", Set.of("scopeId"), "ignored_tool", false, "", "",
                null, "THING");

        batched.orchestrator().buildContexts(BatchRequest.of(List.of(item)), context("S"), caller());
        single.orchestrator().buildContext(item, context("S"), caller());

        assertThat(batched.events.get(0)).usingRecursiveComparison()
                .ignoringFields("eventId", "timestamp", "tool", "correlationId", "instanceId", "sequence",
                        "previousHash", "eventHash")
                .isEqualTo(single.events.get(0));
        assertThat(batched.events.get(0).entityType()).isEqualTo("THING");
        assertThat(batched.events.get(0).sourceSystems()).containsExactlyInAnyOrder("alpha:ANSWERED",
                "beta:ANSWERED");
    }

    @Test
    @DisplayName("the envelope carries the reserved arguments of both levels, and the batch's approval is on all")
    void envelopeCarriesEveryRejectedArgument() {
        var rig = rig();
        var item = new ContextRequest("THING", "1", Set.of("purpose"), "x", false, "item-approval", "item-approver",
                null, "THING");

        rig.orchestrator().buildContexts(new BatchRequest(List.of(item), Set.of("scopeId"), "A-1", "second", null),
                context("S"), caller());

        assertThat(rig.events.get(0).rejectedArguments()).containsExactly("purpose");
        assertThat(rig.events.get(1).rejectedArguments()).containsExactlyInAnyOrder("purpose", "scopeId");
        assertThat(rig.events).allSatisfy(event -> {
            assertThat(event.approvalId()).isEqualTo("A-1");
            assertThat(event.approverId()).isEqualTo("second");
        });
    }

    @Test
    @DisplayName("an item deferred by the deadline has an empty event and no pseudonym is derived for it")
    void deadlineDeferredItemHasAnEmptyEvent() {
        var rig = rig(r -> {
            r.maxConcurrency = 1;
            r.sourceNames = List.of("alpha");
        });
        rig.onFetch = (source, id) -> rig.clock.advance(Duration.ofSeconds(31));

        rig.run("1", "2");

        AuditEvent deferred = rig.events.get(1);
        assertThat(deferred.policyDecision()).isEqualTo("DENY:BATCH_DEFERRED");
        assertThat(deferred.subjectPseudonym()).isEmpty();
        assertThat(deferred.sourceSystems()).isEmpty();
        assertThat(deferred.fieldDispositions()).containsOnlyKeys("names");
        assertThat(rig.synthetics.get()).isEqualTo(1);
        assertThat(rig.events).hasSize(3);
    }

    @Test
    @DisplayName("an item refused before the deadline cut and deferred by it keeps nothing of its refusal")
    void deferredItemHasNoTraceOfItsPreparation() {
        var rig = rig(r -> {
            r.maxConcurrency = 1;
            r.sourceNames = List.of("alpha");
        });
        rig.onFetch = (source, id) -> rig.clock.advance(Duration.ofSeconds(31));
        var unknownLabel = ContextRequest.of("THING", "2").withTargetSources(List.of("no-such-label"));

        // The third item reads, so it waits for the first one's permit, and the second is looked at before it.
        BatchResponse response = rig.run(List.of(ContextRequest.of("THING", "1"), ContextRequest.of("THING", "3"),
                unknownLabel));

        assertThat(outcomes(response)).containsExactly("REFUSED NO_SOURCE_DATA", "DEFERRED DEADLINE",
                "DEFERRED DEADLINE");
        AuditEvent deferred = rig.events.get(2);
        assertThat(deferred.sourceSystems()).isEmpty();
        assertThat(deferred.fieldDispositions()).containsOnlyKeys("names");
        assertThat(deferred.parameterFingerprint()).isNotBlank();
    }

    @Test
    @DisplayName("a refused item's event has the fields the refused single call's event has")
    void refusedItemEventHasTheSingleCallsFields() {
        var batched = rig();
        var single = rig();
        var item = ContextRequest.of("THING", "nodata-1");

        batched.orchestrator().buildContexts(BatchRequest.of(List.of(item)), context("S"), caller());
        assertThatThrownBy(() -> single.orchestrator().buildContext(item, context("S"), caller()))
                .isInstanceOf(AuditedRefusalException.class);

        assertThat(batched.events.get(0)).usingRecursiveComparison()
                .ignoringFields("eventId", "timestamp", "tool", "correlationId", "instanceId", "sequence",
                        "previousHash", "eventHash")
                .isEqualTo(single.events.get(0));
    }

    @Test
    @DisplayName("an item read and then deferred by the cap is audited with its subject, sources and dispositions")
    void capDeferredItemKeepsItsRead() {
        int whole = bytes(rig().run("1", "2"));
        var rig = rig(r -> r.batch = capped(whole - 1));

        rig.run("1", "2");

        AuditEvent deferred = rig.events.get(1);
        assertThat(deferred.policyDecision()).isEqualTo("DENY:BATCH_DEFERRED");
        assertThat(deferred.subjectPseudonym()).isEqualTo("SUBJ-2");
        assertThat(deferred.sourceSystems()).containsExactlyInAnyOrder("alpha:ANSWERED", "beta:ANSWERED");
        assertThat(deferred.fieldDispositions()).containsKey("alpha:/value");
    }

    @Test
    @DisplayName("an over-long batch leaves one denial, the envelope")
    void overLongBatchIsAuditedOnce() {
        var rig = rig(r -> r.batch = new BatchSettings(1, 64, List.of(), OptionalInt.empty(),
                Duration.ofSeconds(30)));

        assertThatThrownBy(() -> rig.run("1", "2")).isInstanceOfSatisfying(AuditedRefusalException.class, refused -> {
            assertThat(refused.code()).isEqualTo("BATCH_TOO_LARGE");
            assertThat(refused.correlationId()).isEqualTo(rig.events.get(0).correlationId());
        });

        assertThat(decisions(rig)).containsExactly("DENY:BATCH_TOO_LARGE");
        assertThat(subjects(rig)).containsExactly("");
        assertThat(rig.count(Metric.PRIVACY_FAILCLOSED)).isEqualTo(1);
    }

    @Test
    @DisplayName("an item event that cannot be written refuses the call, and nothing is returned")
    void unwritableItemEventRefusesTheCall() {
        var rig = rig();
        rig.auditFails = event -> event.subjectPseudonym().equals("SUBJ-2");

        assertThatThrownBy(() -> rig.run("1", "2")).isInstanceOf(DenialAuditFailedException.class)
                .hasMessage("AUDIT_UNAVAILABLE");
        assertThat(rig.count(Metric.BATCH_ITEMS_DONE)).isZero();
    }

    @Test
    @DisplayName("an envelope that cannot be written refuses the call")
    void unwritableEnvelopeRefusesTheCall() {
        var rig = rig();
        rig.auditFails = EntityContextBatchAuditTest::isEnvelope;

        assertThatThrownBy(() -> rig.run("1", "2")).isInstanceOf(DenialAuditFailedException.class);
    }

    // ---- AC9 ----


    @Test
    @DisplayName("a violation the assembled body shows in one item refuses that item alone")
    void violationInOneItemRefusesThatItem() {
        var rig = rig();
        rig.validators.add((response, prohibited, emitted, context) -> response.size() == 6
                ? ValidationResult.failed(List.of(new Violation("$[2].value", "COMBINATION", "test")))
                : ValidationResult.ok());

        BatchResponse response = rig.run("1", "2", "3");

        // Each item holds two trees, so the third tree of the body is the second item's first.
        assertThat(outcomes(response)).containsExactly("DONE", "REFUSED VALIDATION_FAILED", "DONE");
        assertThat(decisions(rig)).containsExactly("ALLOW", "DENY:VALIDATION_FAILED", "ALLOW", "ALLOW");
        assertThat(response.results().get(1).sources()).isNull();
    }

    @Test
    @DisplayName("a raw value of one item that another item carries refuses the item that carries it")
    void rawValueOfAnotherItemIsCaught() {
        var rig = rig(r -> r.sourceNames = List.of("alpha"));
        rig.validators.add(new io.github.aindriub.dataprism.validation.RawValueLeakValidator());

        // The first item's identifier is "clean", which the second item's record shows.
        BatchResponse response = rig.run("clean", "leaks-nothing");

        assertThat(outcomes(response)).containsExactly("DONE", "REFUSED VALIDATION_FAILED");
    }

    @Test
    @DisplayName("a value one item's scrubbing emitted does not refuse the assembled body")
    void emittedValuesAreExemptInTheAssembledBody() {
        var rig = rig();
        rig.validators.add(new io.github.aindriub.dataprism.validation.SensitivePatternValidator());

        assertThat(outcomes(rig.run("mail-1", "2"))).containsExactly("DONE", "DONE");
    }

    @Test
    @DisplayName("a validator that reports one violation at a time still refuses every item that breaks its rule")
    void theAssembledBodyIsCheckedUntilItIsClean() {
        var rig = rig();
        rig.validators.add((response, prohibited, emitted, context) -> response.size() >= 4
                ? ValidationResult.failed(List.of(new Violation("$[0].value", "COMBINATION", "test")))
                : ValidationResult.ok());

        assertThat(outcomes(rig.run("1", "2", "3")))
                .containsExactly("REFUSED VALIDATION_FAILED", "REFUSED VALIDATION_FAILED", "DONE");
    }

    @Test
    @DisplayName("a violation that belongs to no item refuses the call, and every read is still audited")
    void violationOfNoItemRefusesTheCall() {
        var rig = rig();
        rig.validators.add((response, prohibited, emitted, context) -> response.size() > 2
                ? ValidationResult.failed(List.of(new Violation("$", "COMBINATION", "test")))
                : ValidationResult.ok());

        assertThatThrownBy(() -> rig.run("1", "2"))
                .satisfies(t -> assertThat(code(t)).isEqualTo("VALIDATION_FAILED"));

        assertThat(decisions(rig)).containsExactly("DENY:VALIDATION_FAILED", "DENY:VALIDATION_FAILED",
                "DENY:VALIDATION_FAILED");
        assertThat(subjects(rig)).containsExactly("SUBJ-1", "SUBJ-2", "");
        assertThat(rig.count(Metric.BATCH_ITEMS_DONE)).isZero();
    }

    @Test
    @DisplayName("a validator that fails on the assembled body refuses the call with a stable code")
    void failingValidatorRefusesTheCall() {
        var rig = rig();
        rig.validators.add((response, prohibited, emitted, context) -> {
            if (response.size() > 2) {
                throw new IllegalStateException("secret detail");
            }
            return ValidationResult.ok();
        });

        assertThatThrownBy(() -> rig.run("1", "2")).satisfies(t -> {
            assertThat(code(t)).isEqualTo("REQUEST_FAILED");
            assertThat(t.getMessage()).doesNotContain("secret detail");
        });
        assertThat(decisions(rig)).containsOnly("DENY:REQUEST_FAILED").hasSize(3);
    }

    // ---- AC10 ----

    @Test
    @DisplayName("the batch capability is known and is not the single call's")
    void theBatchHasItsOwnCapability() {
        assertThat(Capability.KNOWN).contains(Capability.GET_ENTITY_CONTEXTS);
        assertThat(Capability.GET_ENTITY_CONTEXTS).isEqualTo("GET_ENTITY_CONTEXTS")
                .isNotEqualTo(Capability.GET_ENTITY_CONTEXT);
    }

    @Test
    @DisplayName("done, refused and deferred items are counted, each on its own metric")
    void outcomesAreCounted() {
        var rig = rig(r -> {
            r.maxConcurrency = 1;
            r.sourceNames = List.of("alpha");
        });
        rig.onFetch = (source, id) -> {
            if (id.equals("3")) {
                rig.clock.advance(Duration.ofSeconds(31));
            }
        };

        rig.run("1", "2", "3", "4", "5", "6");

        assertThat(rig.count(Metric.BATCH_ITEMS_DONE)).isEqualTo(2);
        assertThat(rig.count(Metric.BATCH_ITEMS_REFUSED)).isEqualTo(1);
        assertThat(rig.count(Metric.BATCH_ITEMS_DEFERRED)).isEqualTo(3);
        assertThat(rig.count(Metric.PRIVACY_FAILCLOSED)).isEqualTo(1);
    }

    @Test
    @DisplayName("a source withheld from a DONE item is counted as in a single call")
    void withheldSourceOfADoneItemIsCounted() {
        var rig = rig();
        rig.onFetch = (source, id) -> {
            if (source.equals("beta")) {
                throw new io.github.aindriub.dataprism.core.spi.SourceCallRefusedException("NOT_SENT", "beta");
            }
        };

        assertThat(outcomes(rig.run("1", "2"))).containsExactly("DONE", "DONE");
        assertThat(rig.count(Metric.PRIVACY_SOURCE_WITHHELD)).isEqualTo(2);
    }

    // ---- AC15 ----

    @Test
    @DisplayName("an item whose event is over the cap is refused, none of its data leaves and the rest run on")
    void overLargeEventRefusesItsItemOnly() {
        var rig = rig(r -> r.maxAuditEntryBytes = 4000);

        BatchResponse response = rig.run("1", "fat", "3");

        assertThat(outcomes(response)).containsExactly("DONE", "REFUSED AUDIT_ENTRY_TOO_LARGE", "DONE");
        assertThat(response.summary()).isEqualTo(new BatchResponse.Summary(2, 1, 0));
        assertThat(JsonMapper.builder().build().writeValueAsString(response)).doesNotContain("kept-nowhere");
        assertThat(decisions(rig)).containsExactly("ALLOW", "DENY:AUDIT_ENTRY_TOO_LARGE", "ALLOW", "ALLOW");
        assertThat(rig.events.get(1).fieldDispositions()).containsEntry("entry", "REFUSED:AUDIT_ENTRY_TOO_LARGE")
                .doesNotContainKey("alpha:/field0");
        assertThat(rig.count(Metric.BATCH_ITEMS_DONE)).isEqualTo(2);
        assertThat(rig.count(Metric.BATCH_ITEMS_REFUSED)).isEqualTo(1);
        assertThat(rig.count(Metric.AUDIT_ENTRY_TOO_LARGE)).isEqualTo(1);
        assertThat(rig.count(Metric.PRIVACY_FAILCLOSED)).isEqualTo(1);
    }

    @Test
    @DisplayName("the body after a withheld item is within the batch cap")
    void bodyWithAWithheldItemIsWithinTheCap() {
        int whole = bytes(rig().run("1", "fat", "3"));
        var rig = rig(r -> {
            r.maxAuditEntryBytes = 4000;
            r.batch = capped(whole);
        });

        BatchResponse response = rig.run("1", "fat", "3");

        assertThat(outcomes(response)).containsExactly("DONE", "REFUSED AUDIT_ENTRY_TOO_LARGE", "DONE");
        assertThat(bytes(response)).isLessThanOrEqualTo(whole);
    }

    @Test
    @DisplayName("a deferred item with an over-large event keeps its own code and gains only the marker")
    void deferredItemWithAnOverLargeEventKeepsItsCode() {
        var rig = rig(r -> {
            r.maxAuditEntryBytes = 4000;
            r.batch = capped(100 + bytes(rig().run("1")));
        });

        BatchResponse response = rig.run("1", "fat");

        assertThat(outcomes(response)).containsExactly("DONE", "DEFERRED RESPONSE_CAP");
        assertThat(rig.events.get(1).policyDecision()).isEqualTo("DENY:BATCH_DEFERRED");
        assertThat(rig.events.get(1).fieldDispositions()).containsKey("entry");
    }

    @Test
    @DisplayName("an envelope whose entry is over the cap withholds the whole response")
    void overLargeEnvelopeRefusesTheCall() {
        var rig = rig(r -> r.maxAuditEntryBytes = 4000);
        var rejected = java.util.stream.IntStream.range(0, 200).mapToObj(i -> "argument-" + i + "-" + "y".repeat(20))
                .collect(java.util.stream.Collectors.toSet());

        assertThatThrownBy(() -> rig.orchestrator().buildContexts(
                new BatchRequest(items("1"), rejected, "", "", null), context("S"), caller()))
                .isInstanceOf(DenialAuditFailedException.class);
    }
}
