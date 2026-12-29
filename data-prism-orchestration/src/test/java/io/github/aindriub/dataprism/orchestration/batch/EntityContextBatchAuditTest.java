package io.github.aindriub.dataprism.orchestration.batch;

import io.github.aindriub.dataprism.annotations.PrivacyNamespace;
import io.github.aindriub.dataprism.audit.AuditEvent;
import io.github.aindriub.dataprism.core.correlation.CorrelationIdPolicy;
import io.github.aindriub.dataprism.core.correlation.ExternalCorrelationId;
import io.github.aindriub.dataprism.core.metrics.Metric;
import io.github.aindriub.dataprism.core.model.Capability;
import io.github.aindriub.dataprism.core.model.PrivacyContext;
import io.github.aindriub.dataprism.core.refusal.PrivacyRefusedException;
import io.github.aindriub.dataprism.core.spi.IdentityResolver;
import io.github.aindriub.dataprism.core.spi.ValueTokenSource;
import io.github.aindriub.dataprism.orchestration.AuditedRefusalException;
import io.github.aindriub.dataprism.orchestration.ContextRequest;
import io.github.aindriub.dataprism.orchestration.DenialAuditFailedException;
import io.github.aindriub.dataprism.validation.LlmResponseValidator;
import io.github.aindriub.dataprism.validation.RawValueLeakValidator;
import io.github.aindriub.dataprism.validation.SensitiveDataScanner;
import io.github.aindriub.dataprism.validation.SensitivePatternValidator;
import io.github.aindriub.dataprism.validation.ValidationResult;
import io.github.aindriub.dataprism.validation.Violation;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import tools.jackson.databind.json.JsonMapper;

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;
import java.util.stream.IntStream;
import java.util.stream.Stream;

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
        rig.validators.add(new RawValueLeakValidator());

        // The first item's identifier is "clean", which the second item's record shows.
        BatchResponse response = rig.run("clean", "leaks-nothing");

        assertThat(outcomes(response)).containsExactly("DONE", "REFUSED VALIDATION_FAILED");
    }

    @Test
    @DisplayName("a value one item's scrubbing emitted does not refuse the assembled body")
    void emittedValuesAreExemptInTheAssembledBody() {
        var rig = rig();
        rig.validators.add(new SensitivePatternValidator());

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

    @Test
    @DisplayName("a path with a line break still names its item")
    void aPathWithALineBreakNamesItsItem() {
        var rig = rig();
        rig.validators.add((response, prohibited, emitted, context) -> response.isArray() && response.size() == 4
                ? ValidationResult.failed(List.of(new Violation("$[2].a\nb", "COMBINATION", "test")))
                : ValidationResult.ok());

        assertThat(outcomes(rig.run("1", "2"))).containsExactly("DONE", "REFUSED VALIDATION_FAILED");
    }

    @Test
    @DisplayName("the raw values of an item refused while it was scrubbed are prohibited, every source's")
    void rawValuesOfARefusedItemAreAllProhibited() {
        // The second source's record names "clean", which the other item shows; scrubbing breaks on the first.
        var rig = rig(r -> r.person = (source, id) -> source.equals("beta") && id.startsWith("broken")
                ? "clean" : "Invented Person");
        rig.validators.add(new RawValueLeakValidator());

        assertThat(outcomes(rig.run("broken-1", "leaks-nothing")))
                .containsExactly("REFUSED REQUEST_FAILED", "REFUSED VALIDATION_FAILED");
    }

    // ---- AC9: a record that was read and whose raw values cannot be collected ----

    /** The beta record of "first" names "clean", which "leaks-x" shows; the resolver breaks on one call. */
    private static BatchRig uncollectable(int brokenCall, RuntimeException broken) {
        var rig = rig(r -> r.person = (source, id) -> source.equals("beta") && id.equals("first")
                ? "clean" : "Invented Person");
        rig.validators.add(new RawValueLeakValidator());
        rig.resolveFailure = call -> call == brokenCall ? broken : null;
        return rig;
    }

    static Stream<Arguments> uncollectableRecords() {
        var broken = new IllegalStateException("secret detail");
        return Stream.of(
                Arguments.of(List.of("first", "leaks-x", "scrubrefused-3"), 1, broken, "REQUEST_FAILED"),
                Arguments.of(List.of("leaks-x", "first", "scrubrefused-3"), 3, broken, "REQUEST_FAILED"),
                // Refused by itself, it keeps its own code.
                Arguments.of(List.of("scrubrefused", "first", "3"), 3, broken, "REQUEST_FAILED"),
                Arguments.of(List.of("first", "scrubrefused-2", "3"), 5, broken, "REQUEST_FAILED"),
                Arguments.of(List.of("first", "leaks-x", "scrubrefused-3"), 1,
                        new PrivacyRefusedException("UNKNOWN_FIELD_TYPE", "$", "refused"), "UNKNOWN_FIELD_TYPE"));
    }

    private static final Optional<ExternalCorrelationId> EXTERNAL = CorrelationIdPolicy
            .opaque(CorrelationIdPolicy.DEFAULT_OPAQUE_PATTERN).validate("abcdefabcdef0001");

    /** An item with a value in everything a caller can put into its audit event. */
    private static ContextRequest annotated(String id) {
        return new ContextRequest("THING", id, Set.of("purpose"), "x", false, "A-1", "second", EXTERNAL, "THING");
    }

    private static BatchResponse runAnnotated(BatchRig rig, List<String> ids) {
        return rig.orchestrator().buildContexts(new BatchRequest(
                ids.stream().map(EntityContextBatchAuditTest::annotated).toList(), Set.of(), "A-1", "second",
                EXTERNAL), context("S"), caller());
    }

    /** The event of the single call for an item, which may be refused. */
    private static AuditEvent singleEvent(BatchRig single, String id) {
        try {
            single.orchestrator().buildContext(annotated(id), context("S"), caller());
        } catch (AuditedRefusalException refused) {
            // Its event is what is asked for.
        }
        assertThat(single.events).hasSize(1);
        return single.events.get(0);
    }

    /**
     * Every field of the single call's event. So is the decision of an item refused by itself; one that was not
     * has the refusal of the whole call.
     */
    private static void assertReadAsASingleCall(AuditEvent batched, AuditEvent single, String callDecision) {
        String decision = single.policyDecision().equals("ALLOW") ? callDecision : single.policyDecision();
        assertThat(batched).usingRecursiveComparison()
                .ignoringFields("eventId", "timestamp", "tool", "correlationId", "instanceId", "sequence",
                        "previousHash", "eventHash", "policyDecision")
                .isEqualTo(single);
        assertThat(batched.policyDecision()).isEqualTo(decision);
        assertThat(List.of(batched.subjectPseudonym(), batched.parameterFingerprint(), batched.approvalId(),
                batched.approverId(), batched.externalCorrelationId(), batched.principalId(),
                batched.clientId(), batched.caseId(), batched.purpose(), batched.scopeId(),
                batched.entityType())).allSatisfy(value -> assertThat(value).isNotBlank());
        assertThat(batched.rejectedArguments()).isNotEmpty();
    }

    @ParameterizedTest
    @MethodSource("uncollectableRecords")
    @DisplayName("raw values that cannot be collected refuse the whole call, each read audited as a single call")
    void uncollectableRawValuesRefuseTheCall(List<String> ids, int brokenCall, RuntimeException broken,
                                             String expected) {
        var single = uncollectable(1, broken);
        assertThatThrownBy(() -> single.orchestrator().buildContext(ContextRequest.of("THING", "first"),
                context("S"), caller()))
                .satisfies(t -> assertThat(code(t)).isEqualTo(expected));
        var rig = uncollectable(brokenCall, broken);

        assertThatThrownBy(() -> runAnnotated(rig, ids)).satisfies(t -> {
            assertThat(code(t)).isEqualTo(expected);
            assertThat(t.getMessage()).doesNotContain("secret detail");
        });

        assertThat(rig.events).hasSize(4);
        for (int i = 0; i < ids.size(); i++) {
            AuditEvent event = rig.events.get(i);
            assertReadAsASingleCall(event, singleEvent(uncollectable(0, broken), ids.get(i)), "DENY:" + expected);
            assertThat(event.subjectPseudonym()).isEqualTo("SUBJ-" + ids.get(i));
            assertThat(event.sourceSystems()).hasSize(2);
            assertThat(event.fieldDispositions()).hasSizeGreaterThan(1);
        }
        assertThat(rig.events.get(3).policyDecision()).isEqualTo("DENY:" + expected);
        assertThat(rig.events.get(3).subjectPseudonym()).isEmpty();
        assertThat(ids).allSatisfy(id -> assertThat(rig.reads(id)).isEqualTo(2));
        assertNoItemCounted(rig);
        assertThat(rig.count(Metric.PRIVACY_FAILCLOSED))
                .isEqualTo(broken instanceof PrivacyRefusedException ? 1 : 0);
    }

    private static void assertNoItemCounted(BatchRig rig) {
        assertThat(rig.count(Metric.BATCH_ITEMS_DONE)).isZero();
        assertThat(rig.count(Metric.BATCH_ITEMS_REFUSED)).isZero();
        assertThat(rig.count(Metric.BATCH_ITEMS_DEFERRED)).isZero();
    }

    @Test
    @DisplayName("an item its own evaluation refused keeps its own code when the raw values refuse the call")
    void anItemRefusedByItsEvaluationKeepsItsOwnCode() {
        var broken = new IllegalStateException("secret detail");
        var ids = List.of("invalid", "nodata-2", "3");
        // The second item read nothing, so the third call is for the last item's record.
        var rig = uncollectable(3, broken);

        assertThatThrownBy(() -> runAnnotated(rig, ids))
                .satisfies(t -> assertThat(code(t)).isEqualTo("REQUEST_FAILED"));

        for (int i = 0; i < ids.size(); i++) {
            assertReadAsASingleCall(rig.events.get(i), singleEvent(uncollectable(0, broken), ids.get(i)),
                    "DENY:REQUEST_FAILED");
        }
        assertThat(decisions(rig)).containsExactly("DENY:VALIDATION_FAILED", "DENY:NO_SOURCE_DATA",
                "DENY:REQUEST_FAILED", "DENY:REQUEST_FAILED");
        assertNoItemCounted(rig);
        assertThat(rig.count(Metric.PRIVACY_FAILCLOSED)).isZero();
    }

    @Test
    @DisplayName("an item refused before its fetch keeps its own code when the raw values refuse the call")
    void anItemThatReadNothingKeepsItsOwnCode() {
        var unknownLabel = ContextRequest.of("THING", "2").withTargetSources(List.of("no-such-label"));
        var rig = uncollectable(1, new IllegalStateException("secret detail"));

        assertThatThrownBy(() -> rig.run(List.of(ContextRequest.of("THING", "first"), unknownLabel)))
                .satisfies(t -> assertThat(code(t)).isEqualTo("REQUEST_FAILED"));

        assertThat(decisions(rig)).containsExactly("DENY:REQUEST_FAILED", "DENY:SOURCE_NOT_AVAILABLE",
                "DENY:REQUEST_FAILED");
        assertNoItemCounted(rig);
    }

    @Test
    @DisplayName("of several records that cannot be collected, the first gives the call its code")
    void theFirstUncollectableRecordGivesTheCode() {
        var rig = rig();
        rig.resolveFailure = call -> call == 1
                ? new PrivacyRefusedException("UNKNOWN_FIELD_TYPE", "$", "refused")
                : call <= 3 ? new IllegalStateException("secret detail") : null;

        assertThatThrownBy(() -> rig.run("1", "2"))
                .satisfies(t -> assertThat(code(t)).isEqualTo("UNKNOWN_FIELD_TYPE"));

        assertThat(decisions(rig)).containsOnly("DENY:UNKNOWN_FIELD_TYPE").hasSize(3);
    }

    @Test
    @DisplayName("raw values that cannot be collected refuse the call although their item would be deferred")
    void uncollectableRawValuesOfADeferredItemRefuseTheCall() {
        BatchSettings onlyOne = capped(100 + bytes(rig().run("1")));
        assertThat(outcomes(rig(r -> r.batch = onlyOne).run("1", "2")))
                .containsExactly("DONE", "DEFERRED RESPONSE_CAP");
        var rig = rig(r -> r.batch = onlyOne);
        rig.resolveFailure = call -> call == 3 ? new IllegalStateException("secret detail") : null;

        assertThatThrownBy(() -> rig.run("1", "2"))
                .satisfies(t -> assertThat(code(t)).isEqualTo("REQUEST_FAILED"));

        assertThat(decisions(rig)).containsExactly("DENY:REQUEST_FAILED", "DENY:REQUEST_FAILED",
                "DENY:REQUEST_FAILED");
    }

    /**
     * A fan-out clock that throws once, on the thread that waits for the calls, while the beta call of
     * {@code id} is open and after {@code earlier} other calls are over.
     */
    private static void breakFanOut(BatchRig rig, String id, int earlier) {
        var armed = new AtomicBoolean();
        var broke = new CountDownLatch(1);
        var over = new CountDownLatch(earlier);
        rig.onLatency = over::countDown;
        rig.fanOutClock = new Clock() {
            @Override
            public Instant instant() {
                if (StackWalker.getInstance().walk(frames -> frames.anyMatch(
                        frame -> frame.getClassName().endsWith(".SourceFanOut")
                                && frame.getMethodName().equals("run")))
                        && armed.compareAndSet(true, false)) {
                    broke.countDown();
                    throw new IllegalStateException("secret detail");
                }
                return rig.clock.instant();
            }

            @Override
            public ZoneId getZone() {
                return ZoneOffset.UTC;
            }

            @Override
            public Clock withZone(ZoneId zone) {
                return this;
            }
        };
        rig.onFetch = (source, asked) -> {
            if (source.equals("beta") && asked.equals(id)) {
                try {
                    over.await();
                    armed.set(true);
                    broke.await();
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            }
        };
    }

    @Test
    @DisplayName("a fan-out that breaks refuses the whole call, each read audited as a single call")
    void brokenFanOutRefusesTheCall() {
        var ids = List.of("1", "scrubrefused-2", "3");
        var rig = rig();
        breakFanOut(rig, "3", 4);

        assertThatThrownBy(() -> runAnnotated(rig, ids))
                .satisfies(t -> assertThat(code(t)).isEqualTo("REQUEST_FAILED"));

        assertThat(rig.events).hasSize(4);
        for (int i = 0; i < ids.size(); i++) {
            var single = rig();
            if (ids.get(i).equals("3")) {
                breakFanOut(single, "3", 0);
            }
            assertReadAsASingleCall(rig.events.get(i), singleEvent(single, ids.get(i)), "DENY:REQUEST_FAILED");
        }
        assertThat(rig.events.get(0).sourceSystems()).containsExactlyInAnyOrder("alpha:ANSWERED",
                "beta:ANSWERED");
        assertThat(rig.events.get(1).sourceSystems()).containsExactlyInAnyOrder("alpha:REFUSED", "beta:REFUSED");
        assertThat(rig.events.get(2).sourceSystems()).isEmpty();
        assertThat(rig.events.get(0).fieldDispositions()).containsKey("alpha:/value");
        assertThat(rig.events.get(1).fieldDispositions()).containsKey("alpha:<refused>");
        assertThat(rig.events.get(3).policyDecision()).isEqualTo("DENY:REQUEST_FAILED");
        assertNoItemCounted(rig);
    }

    // ---- AC16: the final scan ----

    /** One source, and the pattern scan alone with this many characters. */
    private static BatchRig scanning(int budget) {
        return rig(r -> {
            r.sourceNames = List.of("alpha");
            r.validators = new ArrayList<>(List.of(patterns(budget)));
        });
    }

    private static LlmResponseValidator patterns(int budget) {
        return new SensitivePatternValidator(new SensitiveDataScanner(budget), List.of());
    }

    private static Violation incomplete() {
        return new Violation("$", SensitivePatternValidator.SCAN_INCOMPLETE, "test");
    }

    @Test
    @DisplayName("1: a batch with more text than one scan reads is cut, and a retry from the cut gets on")
    void aBatchOverTheScanBudgetIsCut() {
        var rig = rig(r -> {
            r.sourceNames = List.of("alpha");
            r.validators = new ArrayList<>(List.of(new SensitivePatternValidator()));
        });
        String[] ids = IntStream.range(0, 14).mapToObj(i -> "text-20000-" + i).toArray(String[]::new);

        BatchResponse response = rig.run(ids);

        // 13 values of 20,000 characters and their names fit in 256 KiB; 14 do not.
        assertThat(outcomes(response).subList(0, 13)).containsOnly("DONE");
        assertThat(outcomes(response).get(13)).isEqualTo("DEFERRED RESPONSE_CAP");
        assertThat(response.summary()).isEqualTo(new BatchResponse.Summary(13, 0, 1));
        assertThat(rig.count(Metric.BATCH_ITEMS_DONE)).isEqualTo(13);
        assertThat(rig.count(Metric.BATCH_ITEMS_DEFERRED)).isEqualTo(1);
        assertThat(rig.count(Metric.PRIVACY_VALIDATION_FAILURES)).isZero();
        assertThat(rig.count(Metric.PRIVACY_FAILCLOSED)).isZero();
        assertThat(ids).allSatisfy(id -> assertThat(rig.reads(id)).isEqualTo(1));
        assertThat(rig.events).hasSize(15);
        AuditEvent cut = rig.events.get(13);
        assertThat(cut.policyDecision()).isEqualTo("DENY:BATCH_DEFERRED");
        assertThat(cut.subjectPseudonym()).isEqualTo("SUBJ-text-20000-13");
        assertThat(cut.sourceSystems()).containsExactly("alpha:ANSWERED");
        assertThat(cut.fieldDispositions()).containsKey("alpha:/value");

        assertThat(outcomes(rig.run(ids[13]))).containsExactly("DONE");
    }

    @Test
    @DisplayName("2: a body of exactly the scan budget leaves whole, one character more defers only the last item")
    void theScanBudgetIsExact() {
        // Each item's scan reads "value" and ten characters.
        assertThat(outcomes(scanning(45).run("text-10-a", "text-10-b", "text-10-c")))
                .containsExactly("DONE", "DONE", "DONE");

        var over = scanning(45);
        BatchResponse response = over.run("text-10-a", "text-10-b", "text-11-c");

        assertThat(outcomes(response)).containsExactly("DONE", "DONE", "DEFERRED RESPONSE_CAP");
        assertThat(response.results().get(2).sources()).isNull();
        assertThat(JsonMapper.builder().build().writeValueAsString(response)).doesNotContain("xxxxxxxxxxx");
    }

    @Test
    @DisplayName("3: an item its own call cannot scan is refused with the single call's code")
    void anItemItsOwnCallCannotScanKeepsItsCode() {
        var single = scanning(100);
        assertThatThrownBy(() -> single.orchestrator().buildContext(ContextRequest.of("THING", "text-200-b"),
                context("S"), caller()))
                .satisfies(t -> assertThat(code(t)).isEqualTo("VALIDATION_FAILED"));

        assertThat(outcomes(scanning(100).run("text-10-a", "text-200-b", "text-10-c")))
                .containsExactly("DONE", "REFUSED VALIDATION_FAILED", "DONE");
    }

    @Test
    @DisplayName("4: an item that cannot be scanned as the only item is refused and the later ones are deferred")
    void anItemThatCannotBeScannedAloneIsRefused() {
        var rig = scanning(100_000);
        var ownCall = new AtomicBoolean(true);
        rig.validators.add((response, prohibited, emitted, context) -> {
            if (!response.isArray() || !response.toString().contains("xxx")
                    || response.size() == 1 && ownCall.getAndSet(false)) {
                return ValidationResult.ok();
            }
            return ValidationResult.failed(List.of(incomplete()));
        });

        BatchResponse response = rig.run("text-10-a", "2", "3");

        assertThat(outcomes(response)).containsExactly("REFUSED RESPONSE_TOO_LARGE", "DEFERRED RESPONSE_CAP",
                "DEFERRED RESPONSE_CAP");
        assertThat(response.summary()).isEqualTo(new BatchResponse.Summary(0, 1, 2));
        assertThat(decisions(rig)).containsExactly("DENY:RESPONSE_TOO_LARGE", "DENY:BATCH_DEFERRED",
                "DENY:BATCH_DEFERRED", "ALLOW");
        assertThat(rig.events.get(0).fieldDispositions()).containsEntry("merged:<refused>", "REFUSED");
        assertThat(rig.count(Metric.BATCH_ITEMS_REFUSED)).isEqualTo(1);
        assertThat(rig.count(Metric.PRIVACY_FAILCLOSED)).isEqualTo(1);
        assertThat(rig.count(Metric.PRIVACY_VALIDATION_FAILURES)).isEqualTo(1);
    }

    @Test
    @DisplayName("5: a cut keeps a refused item before it and defers a refused item after it")
    void aCutTakesLaterRefusedItems() {
        var rig = scanning(20);

        BatchResponse response = rig.run("nodata-1", "text-10-a", "text-10-b", "nodata-4");

        assertThat(outcomes(response)).containsExactly("REFUSED NO_SOURCE_DATA", "DONE", "DEFERRED RESPONSE_CAP",
                "DEFERRED RESPONSE_CAP");
        assertThat(response.summary()).isEqualTo(new BatchResponse.Summary(1, 1, 2));
        assertThat(decisions(rig)).containsExactly("DENY:NO_SOURCE_DATA", "ALLOW", "DENY:BATCH_DEFERRED",
                "DENY:BATCH_DEFERRED", "ALLOW");
        assertThat(rig.count(Metric.BATCH_ITEMS_REFUSED)).isEqualTo(1);
        assertThat(rig.count(Metric.BATCH_ITEMS_DEFERRED)).isEqualTo(2);
    }

    @Test
    @DisplayName("6: an incomplete scan with another violation of no item refuses the call")
    void anIncompleteScanDoesNotHideAViolationOfNoItem() {
        var rig = scanning(100_000);
        rig.validators.add((response, prohibited, emitted, context) -> response.isArray() && response.size() > 1
                ? ValidationResult.failed(List.of(incomplete(), new Violation("$", "COMBINATION", "test")))
                : ValidationResult.ok());

        assertThatThrownBy(() -> rig.run("1", "2"))
                .satisfies(t -> assertThat(code(t)).isEqualTo("VALIDATION_FAILED"));

        assertThat(decisions(rig)).containsOnly("DENY:VALIDATION_FAILED").hasSize(3);
        assertThat(rig.count(Metric.PRIVACY_VALIDATION_FAILURES)).isEqualTo(2);
    }

    @Test
    @DisplayName("a violation in an item is dealt with before the incomplete scan that came with it")
    void namedViolationsGoBeforeTheCut() {
        var rig = scanning(100_000);
        rig.validators.add((response, prohibited, emitted, context) -> response.isArray() && response.size() == 3
                ? ValidationResult.failed(List.of(incomplete(),
                        new Violation("$[1].value", "COMBINATION", "test")))
                : ValidationResult.ok());

        assertThat(outcomes(rig.run("1", "2", "3")))
                .containsExactly("DONE", "REFUSED VALIDATION_FAILED", "DONE");
        assertThat(rig.count(Metric.PRIVACY_VALIDATION_FAILURES)).isEqualTo(1);
    }

    @Test
    @DisplayName("an incomplete scan that names an item is a violation in that item, not a cut")
    void anIncompleteScanThatNamesAnItemRefusesIt() {
        var rig = scanning(100_000);
        rig.validators.add((response, prohibited, emitted, context) -> response.isArray() && response.size() == 2
                ? ValidationResult.failed(List.of(
                        new Violation("$[0].value", SensitivePatternValidator.SCAN_INCOMPLETE, "test")))
                : ValidationResult.ok());

        assertThat(outcomes(rig.run("1", "2"))).containsExactly("REFUSED VALIDATION_FAILED", "DONE");
    }

    @Test
    @DisplayName("7: an item that shows a raw value of an item the scan deferred is refused")
    void rawValuesOfADeferredItemStayProhibited() {
        var rig = rig(r -> r.sourceNames = List.of("alpha"));
        var leaks = new RawValueLeakValidator();
        // Incomplete until the last item is cut, so the leak is looked for only afterwards.
        rig.validators.add((response, prohibited, emitted, context) -> response.isArray() && response.size() > 2
                ? ValidationResult.failed(List.of(incomplete()))
                : leaks.validate(response, prohibited, emitted, context));

        // The last item's identifier is "clean", which the first item's record shows.
        BatchResponse response = rig.run("leaks-nothing", "2", "clean");

        assertThat(outcomes(response)).containsExactly("REFUSED VALIDATION_FAILED", "DONE",
                "DEFERRED RESPONSE_CAP");
    }

    /** How often the validators ran over the assembled body of a batch of six items of this length. */
    private static int bodyRuns(int length, int budget) {
        var calls = new AtomicInteger();
        var rig = rig(r -> r.sourceNames = List.of("alpha"));
        var scan = patterns(budget);
        rig.validators = new ArrayList<>(List.of((response, prohibited, emitted, context) -> {
            calls.incrementAndGet();
            return scan.validate(response, prohibited, emitted, context);
        }));
        rig.run(IntStream.range(0, 6).mapToObj(i -> "text-" + length + "-" + i).toArray(String[]::new));
        // Each item is checked twice on its own: its source's tree, and its assembled array.
        return calls.get() - 12;
    }

    @Test
    @DisplayName("8: the body is scanned at most once per item and once more, whatever its text's length")
    void theNumberOfRunsIsBounded() {
        assertThat(bodyRuns(10, 100_000)).isEqualTo(1);
        int cut = bodyRuns(10, 2 * 15);
        assertThat(cut).isEqualTo(5).isLessThanOrEqualTo(7);
        assertThat(bodyRuns(1000, 2 * 1005)).isEqualTo(cut);
    }

    // ---- AC8: refused before its fetch ----

    record Early(String name, String code, ContextRequest item, Consumer<BatchRig> setup) {
        @Override
        public String toString() {
            return name;
        }
    }

    private static IdentityResolver failing(RuntimeException failure) {
        return new IdentityResolver() {
            @Override
            public CanonicalId resolve(SourceRef ref) {
                throw failure;
            }

            @Override
            public List<SourceRef> expand(CanonicalId id, List<String> sourceNames) {
                throw failure;
            }
        };
    }

    static Stream<Early> refusedBeforeTheFetch() {
        ContextRequest plain = ContextRequest.of("THING", "bad");
        ValueTokenSource oneLabel = new ValueTokenSource() {
            @Override
            public String hash(String value, PrivacyNamespace namespace, PrivacyContext context) {
                return "h";
            }

            @Override
            public String token(String value, PrivacyNamespace namespace, PrivacyContext context) {
                return "same-label";
            }
        };
        return Stream.of(
                new Early("unknown label", "SOURCE_NOT_AVAILABLE",
                        plain.withTargetSources(List.of("no-such-label")), r -> { }),
                new Early("too many labels", "SOURCE_SELECTION_TOO_LARGE",
                        plain.withTargetSources(List.of("x", "y", "z")), r -> r.maxSources = 2),
                new Early("too many sources planned", "SOURCE_SELECTION_TOO_LARGE", plain, r -> r.maxSources = 1),
                new Early("selection required", "SOURCE_SELECTION_REQUIRED", plain, r -> r.unselectedLimit = 1),
                new Early("label collision", "SOURCE_LABEL_COLLISION", plain, r -> r.aliasTokens = oneLabel),
                new Early("subject budget", "SCOPE_READ_BUDGET", plain, r -> {
                    r.subjectBudget = 2;
                    r.budget.delegate.reserve("S", "bad", 1, 2, 50_000);
                }),
                new Early("scope total", "SCOPE_READ_BUDGET", plain, r -> r.scopeTotalBudget = 1),
                new Early("identity refusal", "IDENTITY_UNKNOWN", plain, r -> r.identities = failing(
                        new PrivacyRefusedException("IDENTITY_UNKNOWN", "$", "unknown"))),
                new Early("identity failure", "REQUEST_FAILED", plain,
                        r -> r.identities = failing(new IllegalStateException("resolver down"))),
                new Early("budget failure", "REQUEST_FAILED", plain, r -> r.onReserve = id -> {
                    throw new IllegalStateException("budget down");
                }));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("refusedBeforeTheFetch")
    @DisplayName("an item refused before its fetch has the event and the counts the single call has")
    void anItemRefusedBeforeItsFetchIsAuditedAsASingleCall(Early early) {
        var batched = rig(early.setup());
        var single = rig(early.setup());

        BatchResponse response = batched.orchestrator()
                .buildContexts(BatchRequest.of(List.of(early.item())), context("S"), caller());
        assertThatThrownBy(() -> single.orchestrator().buildContext(early.item(), context("S"), caller()))
                .satisfies(t -> assertThat(code(t)).isEqualTo(early.code()));

        assertThat(outcomes(response)).containsExactly("REFUSED " + early.code());
        assertThat(batched.events.get(0)).usingRecursiveComparison()
                .ignoringFields("eventId", "timestamp", "tool", "correlationId", "instanceId", "sequence",
                        "previousHash", "eventHash")
                .isEqualTo(single.events.get(0));
        assertThat(batched.events.get(0).subjectPseudonym()).isEqualTo("SUBJ-bad");
        assertThat(batched.events.get(0).parameterFingerprint()).isNotBlank();
        assertThat(batched.count(Metric.PRIVACY_FAILCLOSED)).isEqualTo(single.count(Metric.PRIVACY_FAILCLOSED));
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
