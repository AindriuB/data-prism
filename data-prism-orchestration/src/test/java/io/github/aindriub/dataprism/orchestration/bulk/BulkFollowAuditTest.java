package io.github.aindriub.dataprism.orchestration.bulk;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.classic.spi.ThrowableProxyUtil;
import ch.qos.logback.core.read.ListAppender;
import io.github.aindriub.dataprism.audit.AuditEvent;
import io.github.aindriub.dataprism.core.correlation.CorrelationIdPolicy;
import io.github.aindriub.dataprism.core.metrics.Metric;
import io.github.aindriub.dataprism.core.model.Capability;
import io.github.aindriub.dataprism.core.refusal.PrivacyRefusedException;
import io.github.aindriub.dataprism.orchestration.AuditedRefusalException;
import io.github.aindriub.dataprism.orchestration.DenialAuditFailedException;
import ch.qos.logback.classic.spi.IThrowableProxy;
import io.github.aindriub.dataprism.orchestration.SourceCircuitBreaker;
import io.github.aindriub.dataprism.orchestration.SourceOutcome;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.slf4j.LoggerFactory;

import java.time.Duration;
import java.util.ArrayList;
import java.util.stream.IntStream;
import java.util.stream.Collectors;
import java.util.regex.Pattern;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;
import static org.assertj.core.groups.Tuple.tuple;

/** The audit events, metrics and logs of {@code follow_bulk} (task 343). */
@Timeout(value = 60, threadMode = Timeout.ThreadMode.SEPARATE_THREAD)
class BulkFollowAuditTest {

    private static BulkFollowRequest request(List<String> links) {
        return new BulkFollowRequest(links, Set.of(), "approval-1", "approver-1", Set.of("scopeId"),
                CorrelationIdPolicy.opaque("ext-[a-z0-9-]{1,40}").validate("ext-1"));
    }

    private static List<AuditEvent> links(BulkRig rig) {
        return rig.events.subList(0, rig.events.size() - 1);
    }

    private static AuditEvent envelope(BulkRig rig) {
        return rig.events.get(rig.events.size() - 1);
    }

    @Test
    void thereIsOneEventPerLinkInInputOrderThenTheEnvelopeAllUnderOneCorrelationId() {
        BulkRig rig = new BulkRig();
        List<String> sent = List.of(rig.direct("parcel-api", "P-0"), rig.forged(1),
                rig.direct("depot-api", "nodata-2"));

        BulkFollowResponse response = rig.run(request(sent));

        assertThat(rig.events).hasSize(4);
        assertThat(rig.events).allSatisfy(event -> {
            assertThat(event.tool()).isEqualTo("follow_bulk");
            assertThat(event.correlationId()).isEqualTo(response.correlationId());
        });
        assertThat(links(rig)).extracting(AuditEvent::subjectPseudonym, AuditEvent::policyDecision)
                .containsExactly(tuple("SUBJ-" + Integer.toHexString("P-0".hashCode()), "ALLOW"),
                        tuple("", "DENY:LINK_INVALID"),
                        tuple("SUBJ-" + Integer.toHexString("nodata-2".hashCode()), "ALLOW"));
        assertThat(rig.events.get(0).sourceSystems()).containsExactly("parcel-api:ANSWERED");
        assertThat(rig.events.get(1).sourceSystems()).isEmpty();
        assertThat(rig.events.get(1).fieldDispositions()).containsEntry("link", "REFUSED:LINK_AUTH_FAILED");
        assertThat(rig.events.get(2).sourceSystems()).containsExactly("depot-api:NO_DATA");
        assertThat(envelope(rig).subjectPseudonym()).isEmpty();
        assertThat(envelope(rig).sourceSystems()).isEmpty();
        assertThat(envelope(rig).policyDecision()).isEqualTo("ALLOW");
        assertThat(envelope(rig).rejectedArguments()).containsExactly("scopeId");
    }

    @Test
    void aFollowedLinksEventHasTheFieldsOfASingleFollows() {
        BulkRig followed = new BulkRig();
        followed.follow(followed.direct("parcel-api", "P-0"));
        AuditEvent single = followed.events.get(0);
        BulkRig rig = new BulkRig();

        rig.run(request(List.of(rig.direct("parcel-api", "P-0"))));

        AuditEvent event = rig.events.get(0);
        assertThat(event.principalId()).isEqualTo(single.principalId()).isNotEmpty();
        assertThat(event.clientId()).isEqualTo(single.clientId()).isNotEmpty();
        assertThat(event.entityType()).isEqualTo(single.entityType()).isNotEmpty();
        assertThat(event.subjectPseudonym()).isEqualTo(single.subjectPseudonym()).isNotEmpty();
        assertThat(event.privacyProfile()).isEqualTo(single.privacyProfile()).isNotEmpty();
        assertThat(event.scopeId()).isEqualTo(single.scopeId()).isNotEmpty();
        assertThat(event.purpose()).isEqualTo(single.purpose()).isNotEmpty();
        assertThat(event.caseId()).isEqualTo(single.caseId()).isNotEmpty();
        assertThat(event.policyDecision()).isEqualTo(single.policyDecision());
        assertThat(event.sourceSystems()).isEqualTo(single.sourceSystems()).isNotEmpty();
        assertThat(event.fieldDispositions()).isEqualTo(single.fieldDispositions()).hasSizeGreaterThan(1);
        assertThat(event.approvalId()).isEqualTo("approval-1");
        assertThat(event.approverId()).isEqualTo("approver-1");
        assertThat(event.externalCorrelationId()).isEqualTo("ext-1");
        assertThat(event.parameterFingerprint()).isNotEmpty().isNotEqualTo(single.parameterFingerprint());
    }

    @Test
    void theEventOfAnyFollowedLinkHoldsWhatASingleFollowOfItRecords() {
        for (String kind : List.of("translated", "refusedItem", "allRefused", "resolverFailed", "scrubRefused",
                "tooLarge")) {
            BulkRig followed = parityRig(kind);
            catchThrowable(() -> followed.follow(parityLink(followed, kind)));
            AuditEvent single = followed.events.get(0);
            BulkRig rig = parityRig(kind);

            rig.run(parityLink(rig, kind));

            AuditEvent event = rig.events.get(0);
            assertThat(event.policyDecision()).as(kind).isEqualTo(single.policyDecision());
            assertThat(event.subjectPseudonym()).as(kind).isEqualTo(single.subjectPseudonym()).isNotEmpty();
            assertThat(event.sourceSystems()).as(kind).isEqualTo(single.sourceSystems()).isNotEmpty();
            assertThat(event.fieldDispositions()).as(kind).isEqualTo(single.fieldDispositions());
        }
    }

    private static BulkRig parityRig(String kind) {
        BulkRig rig = new BulkRig().resolver("routes", key -> {
            if (kind.equals("resolverFailed")) {
                throw new IllegalStateException("down");
            }
            return kind.equals("allRefused") ? BulkRig.keys("scrub-1", "scrub-2") : BulkRig.keys("ok-1", "scrub-2");
        });
        if (kind.equals("translated")) {
            rig.noteFor = key -> "fine";
        } else if (kind.equals("tooLarge")) {
            rig.maxResponseBytes = 100;
            rig.noteFor = key -> "x".repeat(60);
        } else {
            rig.noteFor = key -> key.startsWith("scrub") ? "refuse" : "fine";
        }
        return rig;
    }

    private static String parityLink(BulkRig rig, String kind) {
        return kind.equals("scrubRefused") ? rig.direct("depot-api", "scrub-0")
                : rig.translated("depot-api", "routes", "O-1");
    }

    @Test
    void aRefusedTargetIsDeniedWithItsCodeAndTheCallStillReturns() {
        BulkRig rig = new BulkRig();
        rig.noteFor = key -> key.startsWith("scrub") ? "refuse" : key.startsWith("boom") ? "broken" : "invalid";
        String scrubbed = rig.direct("parcel-api", "scrub-0");

        rig.run(scrubbed, rig.direct("parcel-api", "check-1"), rig.direct("parcel-api", "boom-2"));

        assertThat(links(rig)).extracting(AuditEvent::policyDecision).containsExactly(
                "DENY:UNCLASSIFIED_FIELD", "DENY:VALIDATION_FAILED", "DENY:REQUEST_FAILED");
        assertThat(rig.events.get(0).fieldDispositions())
                .containsEntry("parcel-api:<refused>", "REFUSED:UNCLASSIFIED_FIELD");
        assertThat(envelope(rig).policyDecision()).isEqualTo("ALLOW");
        assertThat(rig.count(Metric.BULK_LINKS_REFUSED)).isEqualTo(3);
        assertThat(rig.count(Metric.PRIVACY_FAILCLOSED)).isEqualTo(2);
    }

    @Test
    void aBudgetRefusalAndADeferralHaveNoSubjectAndNoDisposition() {
        BulkRig rig = new BulkRig();
        rig.scopeTotalBudget = 1;
        rig.maxConcurrency = 1;
        rig.bulk = new BulkSettings(100, 20, Duration.ofSeconds(5));
        rig.onFetch = (source, key) -> rig.clock.advance(Duration.ofSeconds(5));

        rig.run(rig.direct("parcel-api", "P-0"), rig.direct("parcel-api", "P-1"));

        AuditEvent deferred = rig.events.get(1);
        assertThat(deferred.policyDecision()).isEqualTo("DENY:BULK_DEFERRED");
        assertThat(deferred.subjectPseudonym()).isEmpty();
        assertThat(deferred.sourceSystems()).isEmpty();
        assertThat(deferred.fieldDispositions()).containsOnlyKeys(AuditEvent.NAMES_KEY);
        assertThat(rig.pseudonyms).containsExactly("P-0");

        BulkRig poor = new BulkRig();
        poor.scopeTotalBudget = 1;
        poor.run(poor.direct("parcel-api", "P-0"), poor.direct("parcel-api", "P-1"));
        AuditEvent budget = poor.events.get(1);
        assertThat(budget.policyDecision()).isEqualTo("DENY:SCOPE_READ_BUDGET");
        assertThat(budget.subjectPseudonym()).isEmpty();
        assertThat(budget.sourceSystems()).isEmpty();
        assertThat(budget.fieldDispositions()).containsOnlyKeys(AuditEvent.NAMES_KEY);
    }

    @Test
    void aRefusalInVerificationHasAnEventForEachLinkLookedAtAndTheEnvelope() {
        BulkRig rig = new BulkRig();
        rig.limiter = new io.github.aindriub.dataprism.core.link.InMemoryLinkAttemptLimiter(2,
                Duration.ofMinutes(10), java.time.Clock.fixed(BulkRig.START, java.time.ZoneOffset.UTC));
        List<String> sent = List.of(rig.direct("parcel-api", "P-0"), rig.forged(1), rig.forged(2),
                rig.direct("parcel-api", "P-3"), rig.direct("parcel-api", "P-4"));

        Throwable thrown = catchThrowable(() -> rig.run(request(sent)));

        assertThat(thrown).isInstanceOf(AuditedRefusalException.class);
        assertThat(rig.events).extracting(AuditEvent::policyDecision).containsExactly(
                "DENY:LINK_ATTEMPTS_EXHAUSTED", "DENY:LINK_INVALID", "DENY:LINK_INVALID",
                "DENY:LINK_ATTEMPTS_EXHAUSTED", "DENY:LINK_ATTEMPTS_EXHAUSTED");
        assertThat(rig.events.get(3).fieldDispositions())
                .containsEntry("link", "REFUSED:LINK_ATTEMPTS_LOCKED");
        assertThat(rig.events).extracting(AuditEvent::subjectPseudonym).containsOnly("");
        assertThat(rig.events).extracting(AuditEvent::correlationId).containsOnly(rig.events.get(0).correlationId());
        assertThat(rig.events).extracting(AuditEvent::approvalId).containsOnly("approval-1");
        assertThat(envelope(rig).rejectedArguments()).containsExactly("scopeId");
        assertThat(rig.count(Metric.PRIVACY_FAILCLOSED)).isEqualTo(1);
        assertThat(rig.count(Metric.BULK_LINKS_INVALID)).isZero();
    }

    @Test
    void aWholeRefusalAtAdmissionHasTheEnvelopeAlone() {
        BulkRig rig = new BulkRig();
        rig.bulk = new BulkSettings(1, 1, Duration.ofSeconds(30));

        catchThrowable(() -> rig.run(rig.direct("parcel-api", "P-0"), rig.direct("parcel-api", "P-1")));

        assertThat(rig.events).extracting(AuditEvent::policyDecision, AuditEvent::tool, AuditEvent::subjectPseudonym)
                .containsExactly(tuple("DENY:BULK_TOO_LARGE", "follow_bulk", ""));
    }

    @Test
    void anEventThatCannotBeWrittenRefusesTheCall() {
        for (String target : List.of("parcel-api:ANSWERED", "envelope")) {
            BulkRig rig = new BulkRig();
            rig.auditFails = event -> target.equals("envelope") ? event.sourceSystems().isEmpty()
                    : event.sourceSystems().contains(target);

            Throwable thrown = catchThrowable(() -> rig.run(rig.direct("parcel-api", "P-0")));

            assertThat(thrown).as(target).isInstanceOf(DenialAuditFailedException.class);
            assertThat(rig.count(Metric.BULK_LINKS_ANSWERED)).isZero();
        }
    }

    @Test
    void aLinkWhoseEventIsTooLargeIsCountedRefused() {
        BulkRig rig = new BulkRig();
        rig.maxAuditEntryBytes = 3000;
        rig.noteFor = key -> key.startsWith("fat") ? "fat" : "fine";

        BulkFollowResponse response = rig.run(rig.direct("parcel-api", "P-0"), rig.direct("depot-api", "fat-1"));

        assertThat(rig.counts(response, "parcel-api")).containsExactlyEntriesOf(Map.of("ANSWERED", 1));
        assertThat(rig.counts(response, "depot-api")).containsExactlyEntriesOf(Map.of("REFUSED", 1));
        assertThat(rig.events.get(1).policyDecision()).isEqualTo("DENY:AUDIT_ENTRY_TOO_LARGE");
        assertThat(response.exceptions()).extracting(BulkFollowResponse.DrillIn::index).containsExactly(1);
        assertThat(rig.count(Metric.BULK_LINKS_ANSWERED)).isEqualTo(1);
        assertThat(rig.count(Metric.BULK_LINKS_REFUSED)).isEqualTo(1);
    }

    @Test
    void eachStatusBudgetRefusalDeferralAndInvalidLinkHasItsOwnCounter() {
        BulkRig rig = new BulkRig().resolver("routes", key -> {
            throw new IllegalStateException("down");
        });
        rig.noteFor = key -> key.startsWith("scrub") ? "refuse" : "fine";
        rig.onFetch = (source, key) -> {
            if (key.startsWith("down")) {
                throw new IllegalStateException("down");
            }
        };

        rig.run(rig.direct("parcel-api", "ok"), rig.direct("parcel-api", "nodata"),
                rig.direct("parcel-api", "down"), rig.direct("parcel-api", "scrub"),
                rig.translated("depot-api", "routes", "O-1"), rig.forged(1));

        for (Metric metric : List.of(Metric.BULK_LINKS_ANSWERED, Metric.BULK_LINKS_NO_DATA,
                Metric.BULK_LINKS_FAILED, Metric.BULK_LINKS_REFUSED, Metric.BULK_LINKS_RESOLVER_FAILED,
                Metric.BULK_LINKS_INVALID)) {
            assertThat(rig.count(metric)).as(metric.name()).isEqualTo(1);
        }
        assertThat(rig.count(Metric.PRIVACY_SOURCE_WITHHELD)).isZero();

        BulkRig poor = new BulkRig();
        poor.scopeTotalBudget = 1;
        poor.run(poor.direct("parcel-api", "P-0"), poor.direct("parcel-api", "P-1"));
        assertThat(poor.count(Metric.BULK_LINKS_SCOPE_READ_BUDGET)).isEqualTo(1);

        BulkRig slow = new BulkRig();
        slow.maxConcurrency = 1;
        slow.bulk = new BulkSettings(100, 20, Duration.ofSeconds(5));
        slow.onFetch = (source, key) -> slow.clock.advance(Duration.ofSeconds(5));
        slow.run(slow.direct("parcel-api", "P-0"), slow.direct("parcel-api", "P-1"));
        assertThat(slow.count(Metric.BULK_LINKS_DEFERRED)).isEqualTo(1);

        BulkRig late = new BulkRig();
        late.resolver("routes", key -> {
            late.clock.advance(Duration.ofSeconds(5));
            return BulkRig.keys("R-1");
        });
        late.bulk = new BulkSettings(100, 20, Duration.ofSeconds(5));
        late.run(late.translated("depot-api", "routes", "O-1"));
        assertThat(late.count(Metric.BULK_LINKS_TIMED_OUT)).isEqualTo(1);

        BulkRig open = new BulkRig();
        open.breaker = new SourceCircuitBreaker(1, Duration.ofHours(1), open.clock);
        open.breaker.record(new SourceOutcome("parcel-api", SourceOutcome.Status.FAILED, Duration.ZERO, null));
        open.run(open.direct("parcel-api", "P-0"));
        assertThat(open.count(Metric.BULK_LINKS_CIRCUIT_OPEN)).isEqualTo(1);
    }

    @Test
    void followBulkIsACapabilityOfItsOwn() {
        assertThat(Capability.KNOWN).contains(Capability.FOLLOW_BULK);
        assertThat(Capability.FOLLOW_BULK).isEqualTo("FOLLOW_BULK");
    }

    /** Every field but the sequence number and the time, which hold numbers of their own. */
    private static String fieldsThatCouldHoldACount(AuditEvent event) {
        return Arrays.stream(AuditEvent.class.getRecordComponents())
                .filter(c -> !c.getName().equals("sequence") && !c.getName().equals("timestamp"))
                .map(c -> {
                    try {
                        return String.valueOf(c.getAccessor().invoke(event));
                    } catch (ReflectiveOperationException e) {
                        throw new AssertionError(e);
                    }
                }).collect(Collectors.joining(" | "));
    }

    @Test
    void noTokenKeyValueOrCountIsInAnyEventLogMetricOrException() {
        Logger root = (Logger) LoggerFactory.getLogger(org.slf4j.Logger.ROOT_LOGGER_NAME);
        Level before = root.getLevel();
        ListAppender<ILoggingEvent> appender = new ListAppender<>();
        appender.start();
        root.addAppender(appender);
        root.setLevel(Level.TRACE);
        try {
            BulkRig rig = new BulkRig().resolver("routes", key -> BulkRig.keys("secretkey-R"));
            rig.noteFor = key -> key.startsWith("secretkey-b") ? "broken secretvalue"
                    : key.startsWith("secretkey-s") ? "refuse secretvalue" : "secretvalue";
            rig.onFetch = (source, key) -> {
                if (key.startsWith("secretkey-f")) {
                    throw new IllegalStateException("down");
                }
            };
            // Numbers no other text of the call would hold: a count in any of it is a leak.
            int answered = 131;
            int noData = 113;
            int failed = 151;
            int refused = 163;
            int invalid = 127;
            List<String> sent = new ArrayList<>();
            IntStream.range(0, answered).forEach(i -> sent.add(rig.direct("parcel-api", "secretkey-a" + i)));
            IntStream.range(0, noData).forEach(i -> sent.add(rig.direct("parcel-api", "nodata-secretkey" + i)));
            IntStream.range(0, failed).forEach(i -> sent.add(rig.direct("parcel-api", "secretkey-f" + i)));
            sent.add(rig.direct("parcel-api", "secretkey-b"));
            IntStream.range(1, refused).forEach(i -> sent.add(rig.direct("parcel-api", "secretkey-s" + i)));
            sent.add(rig.translated("depot-api", "routes", "secretkey-O"));
            IntStream.range(1, invalid).forEach(i -> sent.add(rig.page("parcel-api", "secretkey-p" + i)));
            sent.add(rig.forged(1));
            rig.bulk = new BulkSettings(sent.size(), 20, Duration.ofSeconds(30));
            BulkFollowResponse response = rig.run(request(sent));
            rig.bulk = new BulkSettings(1, 1, Duration.ofSeconds(30));
            BulkRig small = new BulkRig();
            small.bulk = rig.bulk;
            Throwable thrown = catchThrowable(() -> small.run(sent));

            List<String> seen = new ArrayList<>();
            rig.events.forEach(event -> seen.add(event.toString()));
            small.events.forEach(event -> seen.add(event.toString()));
            appender.list.forEach(event -> seen.add(event.getFormattedMessage()
                    + (event.getThrowableProxy() == null ? ""
                    : ThrowableProxyUtil.asString(event.getThrowableProxy()))));
            seen.add(thrown.getMessage());
            seen.add(((PrivacyRefusedException) thrown).path());
            seen.add(request(sent).toString());
            seen.add(response.exceptions().toString());
            rig.metrics.keySet().forEach(metric -> seen.add(metric.metricName()));

            assertThat(rig.counts(response, "parcel-api")).containsExactlyInAnyOrderEntriesOf(
                    Map.of("ANSWERED", answered, "NO_DATA", noData, "FAILED", failed, "REFUSED", refused));
            assertThat(response.invalidLinks()).isEqualTo(invalid);
            List<String> said = new ArrayList<>();
            rig.events.forEach(event -> said.add(fieldsThatCouldHoldACount(event)));
            small.events.forEach(event -> said.add(fieldsThatCouldHoldACount(event)));
            appender.list.forEach(event -> said.add(event.getFormattedMessage()));
            appender.list.forEach(event -> {
                for (IThrowableProxy cause = event.getThrowableProxy(); cause != null; cause = cause.getCause()) {
                    said.add(String.valueOf(cause.getMessage()));
                }
            });
            said.add(thrown.getMessage());
            rig.metrics.keySet().forEach(metric -> said.add(metric.metricName()));
            Pattern count = Pattern.compile("(?<![0-9A-Za-z])(" + String.join("|", IntStream.of(
                    sent.size(), answered, noData, failed, refused, invalid).mapToObj(Integer::toString).toList())
                    + ")(?![0-9A-Za-z])");
            assertThat(said).allSatisfy(text -> assertThat(text).doesNotContainPattern(count));

            assertThat(appender.list).isNotEmpty();
            assertThat(seen).allSatisfy(text -> {
                assertThat(text).doesNotContain("secretkey", "secretvalue");
                sent.forEach(token -> assertThat(text).doesNotContain(token));
            });
        } finally {
            root.detachAppender(appender);
            root.setLevel(before);
        }
    }
}
