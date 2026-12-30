package io.github.aindriub.dataprism.orchestration.bulk;

import io.github.aindriub.dataprism.core.metrics.Metric;
import io.github.aindriub.dataprism.core.link.LinkAttemptLimiter;
import io.github.aindriub.dataprism.core.correlation.CorrelationIdPolicy;
import io.github.aindriub.dataprism.core.correlation.CorrelationMdc;
import io.github.aindriub.dataprism.core.link.AttemptSubject;
import io.github.aindriub.dataprism.core.refusal.PrivacyRefusedException;
import io.github.aindriub.dataprism.core.spi.KeyResolutionException;
import io.github.aindriub.dataprism.core.spi.KeyResolver;
import io.github.aindriub.dataprism.orchestration.AuditedRefusalException;
import io.github.aindriub.dataprism.orchestration.SourceCircuitBreaker;
import io.github.aindriub.dataprism.orchestration.SourceOutcome;
import io.github.aindriub.dataprism.orchestration.bulk.BulkFollowResponse.DrillIn;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.slf4j.spi.MDCAdapter;

import java.lang.reflect.ParameterizedType;
import java.lang.reflect.Proxy;
import java.lang.reflect.RecordComponent;
import java.lang.reflect.Type;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.IntStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.catchThrowable;

/** {@code follow_bulk}: many sealed links followed, and only how each ended returned (task 343). */
@Timeout(value = 60, threadMode = Timeout.ThreadMode.SEPARATE_THREAD)
class BulkFollowTest {

    private static List<String> direct(BulkRig rig, String source, String prefix, int count) {
        return IntStream.range(0, count).mapToObj(i -> rig.direct(source, prefix + "-" + i)).toList();
    }

    private static List<String> forged(BulkRig rig, int count) {
        return IntStream.range(0, count).mapToObj(rig::forged).toList();
    }

    private static List<String> join(List<String> first, List<String> second) {
        List<String> all = new ArrayList<>(first);
        all.addAll(second);
        return all;
    }

    private static String code(Throwable thrown) {
        assertThat(thrown).isInstanceOf(AuditedRefusalException.class);
        return ((PrivacyRefusedException) thrown).code();
    }

    private static int total(BulkFollowResponse response) {
        return response.targets().values().stream()
                .flatMap(t -> t.counts().values().stream()).mapToInt(Integer::intValue).sum()
                + (response.invalidLinks() == null ? 0 : response.invalidLinks());
    }

    // ---- admission ----

    @Test
    void aLockedCallerIsRefusedWholeBeforeAnyLinkIsLookedAt() {
        BulkRig rig = new BulkRig();
        rig.limiter = new BulkRigLimiter(LinkAttemptLimiter.LockState.LOCKED);
        String link = rig.direct("parcel-api", "P-1");

        assertThat(code(catchThrowable(() -> rig.run(link)))).isEqualTo("LINK_ATTEMPTS_EXHAUSTED");
        assertThat(rig.reads).isEmpty();
        assertThat(rig.events).hasSize(1);
    }

    @Test
    void aLockedCallerWithTooManyLinksIsToldItIsLocked() {
        BulkRig rig = new BulkRig();
        rig.limiter = new BulkRigLimiter(LinkAttemptLimiter.LockState.LOCKED);
        rig.bulk = new BulkSettings(2, 2, Duration.ofSeconds(30));

        assertThat(code(catchThrowable(() -> rig.run(direct(rig, "parcel-api", "P", 3)))))
                .isEqualTo("LINK_ATTEMPTS_EXHAUSTED");
    }

    @Test
    void exactlyMaxLinksAreFollowed() {
        BulkRig rig = new BulkRig();
        rig.bulk = new BulkSettings(3, 1, Duration.ofSeconds(30));

        BulkFollowResponse response = rig.run(direct(rig, "parcel-api", "P", 3));

        assertThat(response.requested()).isEqualTo(3);
        assertThat(rig.counts(response, "parcel-api")).containsExactlyEntriesOf(Map.of("ANSWERED", 3));
    }

    @Test
    void oneLinkOverMaxLinksRefusesTheCallAndReadsNothing() {
        BulkRig rig = new BulkRig();
        rig.bulk = new BulkSettings(3, 1, Duration.ofSeconds(30));
        List<String> links = direct(rig, "parcel-api", "P", 4);

        assertThat(code(catchThrowable(() -> rig.run(links)))).isEqualTo("BULK_TOO_LARGE");
        assertThat(rig.reads).isEmpty();
        assertThat(rig.pseudonyms).isEmpty();
    }

    @Test
    void theDefaultSettingsAreTheOnesOfTheContract() {
        assertThat(BulkSettings.defaults()).isEqualTo(new BulkSettings(100, 20, Duration.ofSeconds(30)));
    }

    @Test
    void aBadSettingIsAnIllegalArgument() {
        Duration ok = Duration.ofSeconds(1);
        for (org.assertj.core.api.ThrowableAssert.ThrowingCallable bad
                : List.<org.assertj.core.api.ThrowableAssert.ThrowingCallable>of(
                () -> new BulkSettings(0, 1, ok), () -> new BulkSettings(1, 0, ok),
                () -> new BulkSettings(1, 2, ok), () -> new BulkSettings(1, 1, Duration.ZERO),
                () -> new BulkSettings(1, 1, Duration.ofSeconds(-1)))) {
            assertThatThrownBy(bad).isExactlyInstanceOf(IllegalArgumentException.class);
        }
        assertThat(new BulkSettings(1, 1, ok).maxLinks()).isEqualTo(1);
    }

    // ---- verification ----

    @Test
    void nineteenForgedLinksAreCountedAndTheCallGoesOn() {
        BulkRig rig = new BulkRig();

        BulkFollowResponse response = rig.run(join(forged(rig, 19), direct(rig, "parcel-api", "P", 81)));

        assertThat(response.requested()).isEqualTo(100);
        assertThat(response.invalidLinks()).isEqualTo(19);
        assertThat(rig.counts(response, "parcel-api")).containsExactlyEntriesOf(Map.of("ANSWERED", 81));
        assertThat(total(response)).isEqualTo(100);
        assertThat(rig.count(io.github.aindriub.dataprism.core.metrics.Metric.BULK_LINKS_INVALID)).isEqualTo(19);
    }

    @Test
    void twentyForgedLinksRefuseTheWholeCallAndNothingIsRead() {
        BulkRig rig = new BulkRig();
        // A valid one first: it is verified, and still not read.
        List<String> links = join(direct(rig, "parcel-api", "P", 1),
                join(forged(rig, 20), direct(rig, "parcel-api", "Q", 79)));

        assertThat(code(catchThrowable(() -> rig.run(links)))).isEqualTo("LINK_ATTEMPTS_EXHAUSTED");
        assertThat(rig.reads).isEmpty();
        assertThat(rig.pseudonyms).isEmpty();
        // The valid link, twenty forged ones, the one that met the lock, and the envelope.
        assertThat(rig.events).hasSize(23);
    }

    @Test
    void theCounterIsTheOneFollowUses() {
        BulkRig rig = new BulkRig();
        rig.run(join(forged(rig, 19), direct(rig, "parcel-api", "P", 1)));
        catchThrowable(() -> rig.follow(rig.forged(99)));

        assertThat(code(catchThrowable(() -> rig.run(direct(rig, "parcel-api", "R", 1)))))
                .isEqualTo("LINK_ATTEMPTS_EXHAUSTED");
    }

    @Test
    void expiredPageAndForbiddenLinksAreInvalidAndNotCountedByTheLimiter() {
        BulkRig rig = new BulkRig();
        AtomicInteger failures = new AtomicInteger();
        rig.limiter = new BulkRigLimiter(failures);
        String expired = rig.direct("parcel-api", "P-1");
        rig.clock.advance(Duration.ofMinutes(31));
        String page = rig.page("parcel-api", "P-2");
        String forbidden = rig.direct("depot-api", "P-3");
        rig.hidden.add("depot-api");
        String fine = rig.direct("parcel-api", "P-4");

        BulkFollowResponse response = rig.run(expired, page, forbidden, fine);

        assertThat(response.invalidLinks()).isEqualTo(3);
        assertThat(failures).hasValue(0);
        assertThat(rig.reads).containsExactly("parcel-api P-4");
        assertThat(response.targets()).containsOnlyKeys(rig.label("parcel-api"));
        assertThat(response.exceptions()).isEmpty();
        // The gate refuses the page link itself, before any target check.
        assertThat(rig.events.get(1).fieldDispositions()).containsEntry("link", "REFUSED:LINK_WRONG_TOOL");
    }

    @Test
    void aGateThatCannotCheckStopsTheCallWhateverItsCode() {
        for (boolean open : List.of(true, false)) {
            BulkRig rig = new BulkRig();
            rig.limiter = new LinkAttemptLimiter() {
                @Override
                public LockState lockState(AttemptSubject subject) {
                    return LockState.UNLOCKED;
                }

                @Override
                public Admission recordFailure(AttemptSubject subject) {
                    if (open) {
                        return Admission.UNAVAILABLE;
                    }
                    throw new IllegalStateException("down");
                }
            };
            List<String> links = List.of(rig.forged(1), rig.direct("parcel-api", "P-1"));

            assertThat(code(catchThrowable(() -> rig.run(links)))).isEqualTo("LINK_CHECK_UNAVAILABLE");
            assertThat(rig.reads).isEmpty();
        }
    }

    @Test
    void withFollowOffEveryLinkIsInvalidAndNothingIsRead() {
        BulkRig rig = new BulkRig();
        String link = rig.direct("parcel-api", "P-1");
        rig.followEnabled = false;

        BulkFollowResponse response = rig.run(link, link);

        assertThat(response.invalidLinks()).isEqualTo(2);
        assertThat(response.targets()).isEmpty();
        assertThat(rig.reads).isEmpty();
        // The reason a single follow records.
        assertThat(rig.events.get(0).fieldDispositions()).containsEntry("link", "REFUSED:LINK_RELATION_UNDECLARED");
    }

    @Test
    void aScopeWithoutAnEndRefusesEveryLink() {
        BulkRig rig = new BulkRig();
        String link = rig.direct("parcel-api", "P-1");
        rig.scopeEnd = null;

        assertThat(rig.run(link).invalidLinks()).isEqualTo(1);
        assertThat(rig.reads).isEmpty();
        assertThat(rig.events.get(0).fieldDispositions()).containsEntry("link", "REFUSED:LINK_MALFORMED");
    }

    // ---- reading ----

    @Test
    void linksAreReadInInputOrder() {
        BulkRig rig = new BulkRig();
        rig.maxConcurrency = 1;

        rig.run(direct(rig, "parcel-api", "P", 8));

        assertThat(rig.reads).containsExactlyElementsOf(
                IntStream.range(0, 8).mapToObj(i -> "parcel-api P-" + i).toList());
    }

    @Test
    void theLinkThatDoesNotFitTheBudgetIsCountedAndTheRunGoesOn() {
        BulkRig rig = new BulkRig();
        rig.scopeTotalBudget = 2;
        List<String> links = direct(rig, "parcel-api", "P", 4);

        BulkFollowResponse response = rig.run(links);

        assertThat(rig.counts(response, "parcel-api"))
                .containsExactlyInAnyOrderEntriesOf(Map.of("ANSWERED", 2, "SCOPE_READ_BUDGET", 2));
        assertThat(rig.reads).containsExactlyInAnyOrder("parcel-api P-0", "parcel-api P-1");
        assertThat(response.exceptions()).isEmpty();
        assertThat(rig.pseudonyms).containsExactly("P-0", "P-1");
    }

    @Test
    void aSubjectOverItsBudgetDoesNotStopTheNextSubject() {
        BulkRig rig = new BulkRig();
        rig.subjectBudget = 1;
        String one = rig.direct("parcel-api", "P-1");

        BulkFollowResponse response = rig.run(one, one, rig.direct("parcel-api", "P-2"));

        assertThat(rig.counts(response, "parcel-api"))
                .containsExactlyInAnyOrderEntriesOf(Map.of("ANSWERED", 2, "SCOPE_READ_BUDGET", 1));
        assertThat(rig.charged("P-1")).isEqualTo(1);
    }

    @Test
    void readsAreChargedAsFollowChargesThemAResolverCallIncluded() {
        BulkRig followed = new BulkRig().resolver("routes", key -> BulkRig.keys("R-1", "R-2"));
        followed.follow(followed.translated("depot-api", "routes", "O-1"));
        BulkRig bulk = new BulkRig().resolver("routes", key -> BulkRig.keys("R-1", "R-2"));

        bulk.run(bulk.translated("depot-api", "routes", "O-1"));

        for (String key : List.of("O-1", "R-1", "R-2")) {
            assertThat(bulk.charged(key)).as(key).isEqualTo(1).isEqualTo(followed.charged(key));
        }
        assertThat(bulk.budget.scopeReads(BulkRig.SCOPE)).isEqualTo(3);
    }

    @Test
    void aLinkWhoseResolverCannotBeAffordedCallsNoResolver() {
        BulkRig rig = new BulkRig().resolver("routes", key -> BulkRig.keys("R-1"));
        rig.scopeTotalBudget = 1;

        BulkFollowResponse response = rig.run(rig.direct("parcel-api", "P-1"),
                rig.translated("depot-api", "routes", "O-1"));

        assertThat(rig.counts(response, "depot-api")).containsExactlyEntriesOf(Map.of("SCOPE_READ_BUDGET", 1));
        assertThat(rig.resolverCalls).isEmpty();
    }

    @Test
    void aLinkNotStartedByTheDeadlineIsDeferredAndHoldsNoRead() {
        BulkRig rig = new BulkRig();
        rig.maxConcurrency = 1;
        rig.bulk = new BulkSettings(100, 20, Duration.ofSeconds(5));
        rig.onFetch = (source, key) -> rig.clock.advance(Duration.ofSeconds(5));

        BulkFollowResponse response = rig.run(direct(rig, "parcel-api", "P", 3));

        assertThat(rig.counts(response, "parcel-api")).containsEntry("DEFERRED", 2);
        assertThat(total(response)).isEqualTo(3);
        assertThat(response.deferredBy()).isEqualTo(BulkFollowResponse.DeferredBy.DEADLINE);
        assertThat(response.exceptions()).extracting(DrillIn::index).doesNotContain(1, 2);
        assertThat(rig.charged("P-1")).isZero();
        assertThat(rig.charged("P-2")).isZero();
        assertThat(rig.pseudonyms).containsExactly("P-0");
    }

    @Test
    void aLinkStartedBeforeTheDeadlineIsNotDeferred() {
        BulkRig rig = new BulkRig();
        rig.maxConcurrency = 1;
        rig.bulk = new BulkSettings(100, 20, Duration.ofSeconds(5));
        rig.onFetch = (source, key) -> rig.clock.advance(Duration.ofSeconds(2));

        BulkFollowResponse response = rig.run(direct(rig, "parcel-api", "P", 3));

        assertThat(rig.reads).hasSize(3);
        assertThat(response.deferredBy()).isNull();
    }

    @Test
    void aOneToManyLinkStopsAtTheReadThatDoesNotFitAndCountsTheOnesRead() {
        BulkRig rig = new BulkRig().resolver("routes", key -> BulkRig.keys("nodata-1", "nodata-2"));
        rig.scopeTotalBudget = 2;

        BulkFollowResponse response = rig.run(rig.translated("depot-api", "routes", "O-1"));

        assertThat(rig.counts(response, "depot-api")).containsExactlyEntriesOf(Map.of("NO_DATA", 1));
    }

    @Test
    void aOneToManyLinkWhoseFirstReadDoesNotFitIsABudgetRefusal() {
        BulkRig rig = new BulkRig().resolver("routes", key -> BulkRig.keys("R-1"));
        rig.scopeTotalBudget = 1;

        BulkFollowResponse response = rig.run(rig.translated("depot-api", "routes", "O-1"));

        assertThat(rig.counts(response, "depot-api")).containsExactlyEntriesOf(Map.of("SCOPE_READ_BUDGET", 1));
        assertThat(rig.events.get(0).subjectPseudonym()).isEmpty();
    }

    @Test
    void everyReadOfALinkIsReservedBeforeTheNextLinkReservesAny() {
        BulkRig rig = new BulkRig().resolver("routes", key -> BulkRig.keys("R-1", "R-2"));
        rig.scopeTotalBudget = 3;
        CountDownLatch nextLinkRead = new CountDownLatch(1);
        rig.onFetch = (source, key) -> {
            if (key.startsWith("P-")) {
                nextLinkRead.countDown();
            } else if (rig.reads.size() == 1) {
                // Holds the first read open: the next link must not overtake the second reservation.
                await(nextLinkRead);
            }
        };

        BulkFollowResponse response = rig.run(rig.translated("depot-api", "routes", "O-1"),
                rig.direct("parcel-api", "P-1"));

        assertThat(rig.counts(response, "depot-api")).containsExactlyEntriesOf(Map.of("ANSWERED", 2));
        assertThat(rig.counts(response, "parcel-api")).containsExactlyEntriesOf(Map.of("SCOPE_READ_BUDGET", 1));
    }

    private static void await(CountDownLatch latch, long millis) {
        try {
            latch.await(millis, TimeUnit.MILLISECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    private static void await(CountDownLatch latch) {
        try {
            // A bound, not a delay the result depends on: in the correct order the latch is never released.
            latch.await(500, TimeUnit.MILLISECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    @Test
    void aResolverThatUsesUpTheTimeLeavesTheLinkTimedOutWithNoItem() {
        BulkRig rig = new BulkRig();
        rig.resolver("routes", key -> {
            rig.clock.advance(Duration.ofSeconds(5));
            return BulkRig.keys("R-1");
        });
        rig.bulk = new BulkSettings(100, 20, Duration.ofSeconds(5));

        BulkFollowResponse response = rig.run(rig.translated("depot-api", "routes", "O-1"));

        assertThat(rig.reads).isEmpty();
        assertThat(rig.counts(response, "depot-api")).containsExactlyEntriesOf(Map.of("TIMED_OUT", 1));
        assertThat(response.exceptions()).extracting(DrillIn::item).containsOnlyNulls();
    }

    @Test
    void theReadsOfALinkEndWithTheBulkDeadline() {
        BulkRig rig = new BulkRig();
        rig.bulk = new BulkSettings(100, 20, Duration.ofSeconds(2));
        // Longer than what is left of the bulk deadline, shorter than the request timeout.
        rig.onFetch = (source, key) -> rig.clock.advance(Duration.ofSeconds(3));

        BulkFollowResponse response = rig.run(rig.direct("parcel-api", "P-1"));

        assertThat(rig.counts(response, "parcel-api")).containsExactlyEntriesOf(Map.of("TIMED_OUT", 1));
    }

    // ---- status ----

    @Test
    void eachStatusIsWhatASingleFollowReports() {
        BulkRig rig = new BulkRig();
        rig.noteFor = key -> key.startsWith("scrub") ? "refuse" : key.startsWith("check") ? "invalid" : "fine";
        rig.onFetch = (source, key) -> {
            if (key.startsWith("down")) {
                throw new IllegalStateException("down");
            }
        };

        BulkFollowResponse response = rig.run(rig.direct("parcel-api", "ok-1"), rig.direct("parcel-api", "nodata-1"),
                rig.direct("parcel-api", "down-1"), rig.direct("parcel-api", "scrub-1"),
                rig.direct("parcel-api", "check-1"));

        assertThat(rig.counts(response, "parcel-api")).containsExactlyInAnyOrderEntriesOf(
                Map.of("ANSWERED", 1, "NO_DATA", 1, "FAILED", 1, "REFUSED", 2));
        assertThat(response.exceptions()).extracting(DrillIn::index, DrillIn::status).containsExactly(
                org.assertj.core.groups.Tuple.tuple(1, "NO_DATA"), org.assertj.core.groups.Tuple.tuple(2, "FAILED"),
                org.assertj.core.groups.Tuple.tuple(3, "REFUSED"), org.assertj.core.groups.Tuple.tuple(4, "REFUSED"));
    }

    @Test
    void aOneToManyLinkCountsEachItemARefusedOneIncluded() {
        BulkRig rig = new BulkRig().resolver("routes", key -> BulkRig.keys("ok-1", "nodata-1", "scrub-1"));
        rig.noteFor = key -> key.startsWith("scrub") ? "refuse" : "fine";

        BulkFollowResponse response = rig.run(rig.translated("depot-api", "routes", "O-1"));

        assertThat(rig.counts(response, "depot-api")).containsExactlyInAnyOrderEntriesOf(
                Map.of("ANSWERED", 1, "NO_DATA", 1, "REFUSED", 1));
        assertThat(rig.count(io.github.aindriub.dataprism.core.metrics.Metric.PRIVACY_SOURCE_WITHHELD)).isEqualTo(1);
        assertThat(response.requested()).isEqualTo(1);
        assertThat(total(response)).isEqualTo(3);
    }

    @Test
    void aOneToManyLinkWithNothingButRefusalsAndNoDataKeepsEachItemsStatus() {
        BulkRig rig = new BulkRig().resolver("routes", key -> BulkRig.keys("nodata-1", "scrub-1"));
        rig.noteFor = key -> "refuse";

        BulkFollowResponse response = rig.run(rig.translated("depot-api", "routes", "O-1"));

        assertThat(rig.counts(response, "depot-api")).containsExactlyInAnyOrderEntriesOf(
                Map.of("NO_DATA", 1, "REFUSED", 1));
    }

    @Test
    void aResolverThatFailsOrFindsNothingCountsOneStatusForTheLink() {
        BulkRig rig = new BulkRig().resolver("routes", key -> {
            if (key.startsWith("down")) {
                throw new KeyResolutionException(KeyResolutionException.Reason.UNAVAILABLE);
            }
            return BulkRig.keys();
        });

        BulkFollowResponse response = rig.run(rig.translated("depot-api", "routes", "down-1"),
                rig.translated("depot-api", "routes", "O-2"));

        assertThat(rig.counts(response, "depot-api")).containsExactlyInAnyOrderEntriesOf(
                Map.of("RESOLVER_FAILED", 1, "NO_DATA", 1));
        assertThat(response.exceptions()).extracting(DrillIn::item).containsOnlyNulls();
    }

    @Test
    void aRecordAtThePerSourceCapIsAnsweredAndOneOverIsCutAndStillAnsweredWithoutSealingAnything() {
        BulkRig rig = new BulkRig();
        rig.recordsPerSource = 4;
        // The root object is one record: three elements are at the cap, four are one over.
        rig.noteFor = key -> key.equals("at") ? "list-3" : "list-4";

        String over = rig.direct("parcel-api", "over");
        // The invented record has no raw array, so no page link can be sealed: the stated limit.
        assertThat(code(catchThrowable(() -> rig.follow(over)))).isEqualTo("TOO_MANY_RECORDS");

        BulkFollowResponse response = rig.run(rig.direct("parcel-api", "at"), over);

        assertThat(rig.counts(response, "parcel-api")).containsExactlyEntriesOf(Map.of("ANSWERED", 2));
        assertThat(rig.seals).hasValue(0);
    }

    @Test
    void aSourceOverItsCapThatCannotBeCutIsRefused() {
        BulkRig rig = new BulkRig();
        // Under the whole-call cap, so only the per-source cap can refuse it.
        rig.bytesPerSource = 2000;
        rig.noteFor = key -> "x".repeat(3000);

        BulkFollowResponse response = rig.run(rig.direct("parcel-api", "P-1"));

        assertThat(rig.counts(response, "parcel-api")).containsExactlyEntriesOf(Map.of("REFUSED", 1));
    }

    @Test
    void anItemOverThePerSourceCapIsRefusedAsASingleFollowRefusesIt() {
        BulkRig rig = new BulkRig().resolver("routes", key -> BulkRig.keys("R-1"));
        rig.recordsPerSource = 4;
        rig.noteFor = key -> "list-4";
        String link = rig.translated("depot-api", "routes", "O-1");
        assertThat(code(catchThrowable(() -> rig.follow(link)))).isEqualTo("TOO_MANY_RECORDS");

        BulkFollowResponse response = rig.run(link);

        assertThat(rig.counts(response, "depot-api")).containsExactlyEntriesOf(Map.of("REFUSED", 1));
    }

    @Test
    void aWholeCallRecordCapOverTheItemsRefusesTheLinkAsASingleFollowDoes() {
        BulkRig rig = new BulkRig().resolver("routes", key -> BulkRig.keys("R-1", "R-2"));
        rig.maxRecords = 3;
        rig.recordsPerSource = 3;
        rig.noteFor = key -> "list-1";
        String link = rig.translated("depot-api", "routes", "O-1");
        assertThat(code(catchThrowable(() -> rig.follow(link)))).isEqualTo("TOO_MANY_RECORDS");

        BulkFollowResponse response = rig.run(link);

        assertThat(rig.counts(response, "depot-api")).containsExactlyEntriesOf(Map.of("REFUSED", 2));
    }

    @Test
    void aLinkThatBreaksOnItsFirstOrLastKeyCountsEveryKeyItWasToReadRefused() {
        for (int broken : new int[] {1, 3}) {
            BulkRig rig = new BulkRig().resolver("routes", key -> BulkRig.keys("R-1", "R-2", "R-3"));
            AtomicInteger read = new AtomicInteger();
            rig.noteFor = key -> read.incrementAndGet() == broken ? "broken" : "well";

            BulkFollowResponse response = rig.run(rig.translated("depot-api", "routes", "O-1"));

            assertThat(rig.counts(response, "depot-api")).as("key %s breaks", broken)
                    .containsExactlyEntriesOf(Map.of("REFUSED", 3));
            assertThat(rig.count(Metric.BULK_LINKS_REFUSED)).as("key %s breaks", broken).isEqualTo(3);
        }
    }

    @Test
    void aLinkCutShortByTheDeadlineAndThenRefusedCountsTheKeysItRead() {
        BulkRig rig = new BulkRig().resolver("routes", key -> BulkRig.keys("R-1", "R-2", "R-3"));
        rig.maxRecords = 3;
        rig.recordsPerSource = 3;
        rig.noteFor = key -> "list-1";
        String link = rig.translated("depot-api", "routes", "O-1");
        rig.onValidated = () -> {
            if (rig.validations.get() == 2) {
                rig.clock.advance(Duration.ofMinutes(1));
            }
        };

        BulkFollowResponse response = rig.run(link);

        assertThat(rig.reads).hasSize(2);
        // Two items of two records each pass the cap of three together; the third key was never read.
        assertThat(rig.counts(response, "depot-api")).containsExactlyEntriesOf(Map.of("REFUSED", 2));
    }

    // ---- counts, result shape and drill-in ----

    @Test
    void countsArePerTargetAndNeverAddedAcrossTargets() {
        BulkRig rig = new BulkRig();
        rig.onFetch = (source, key) -> {
            if (source.equals("depot-api")) {
                throw new IllegalStateException("down");
            }
        };

        BulkFollowResponse response = rig.run(join(direct(rig, "parcel-api", "P", 3), direct(rig, "depot-api", "D", 2)));

        assertThat(response.targets()).containsOnlyKeys(rig.label("parcel-api"), rig.label("depot-api"));
        assertThat(rig.counts(response, "parcel-api")).containsExactlyEntriesOf(Map.of("ANSWERED", 3));
        assertThat(rig.counts(response, "depot-api")).containsExactlyEntriesOf(Map.of("FAILED", 2));
        assertThat(total(response)).isEqualTo(response.requested());
    }

    @Test
    void theResultTypeHoldsNoRecordNoFieldAndNoSize() {
        assertPlain(BulkFollowResponse.class);
    }

    private static void assertPlain(Type type) {
        if (type instanceof ParameterizedType generic) {
            assertThat(generic.getRawType()).isIn(Map.class, List.class);
            if (generic.getRawType() == Map.class) {
                assertThat(generic.getActualTypeArguments()[0]).isEqualTo(String.class);
            }
            assertPlain(generic.getActualTypeArguments()[generic.getActualTypeArguments().length - 1]);
        } else if (type instanceof Class<?> plain && plain.isRecord()) {
            assertThat(plain.getPackageName()).isEqualTo(BulkFollowResponse.class.getPackageName());
            for (RecordComponent component : plain.getRecordComponents()) {
                assertPlain(component.getGenericType());
            }
        } else {
            assertThat(type).isIn(String.class, int.class, Integer.class, BulkFollowResponse.DeferredBy.class);
        }
    }

    @Test
    void thePipelineRunsForEveryLinkReadThoughItsRecordIsDropped() {
        BulkRig rig = new BulkRig();

        rig.run(direct(rig, "parcel-api", "P", 5));

        // Per link: the record on its own, then the final check.
        assertThat(rig.validations).hasValue(10);
    }

    @Test
    void aDrillInLinkIsTheInputLinkWithItsOwnExpiry() {
        BulkRig rig = new BulkRig();
        String first = rig.direct("parcel-api", "nodata-1");
        rig.clock.advance(Duration.ofMinutes(10));
        String second = rig.direct("depot-api", "nodata-2");
        rig.clock.advance(Duration.ofMinutes(5));

        BulkFollowResponse response = rig.run(first, second);

        assertThat(response.exceptions()).extracting(DrillIn::index, DrillIn::link, DrillIn::expiresAt,
                DrillIn::target, DrillIn::item).containsExactly(
                org.assertj.core.groups.Tuple.tuple(0, first, "2090-01-01T00:30:00Z", rig.label("parcel-api"), null),
                org.assertj.core.groups.Tuple.tuple(1, second, "2090-01-01T00:40:00Z", rig.label("depot-api"), null));
        assertThat(rig.seals).hasValue(0);
    }

    @Test
    void anItemOfAOneToManyLinkCarriesTheTranslatedLinkAndItsPosition() {
        BulkRig rig = new BulkRig().resolver("routes", key -> BulkRig.keys("nodata-1", "nodata-2"));
        String link = rig.translated("depot-api", "routes", "O-1");

        BulkFollowResponse response = rig.run(link);

        assertThat(response.exceptions()).extracting(DrillIn::index, DrillIn::item, DrillIn::link)
                .containsExactly(org.assertj.core.groups.Tuple.tuple(0, 0, link),
                        org.assertj.core.groups.Tuple.tuple(0, 1, link));
    }

    @Test
    void theStatusesAskedForAreTheOnesWithDrillInLinksButNeverABudgetRefusal() {
        BulkRig rig = new BulkRig();
        rig.scopeTotalBudget = 2;
        List<String> links = List.of(rig.direct("parcel-api", "ok-1"), rig.direct("parcel-api", "nodata-1"),
                rig.direct("parcel-api", "ok-2"));

        BulkFollowResponse response = rig.run(new BulkFollowRequest(links,
                Set.of("ANSWERED", "SCOPE_READ_BUDGET", "DEFERRED"), "", "", Set.of(), null));

        assertThat(response.exceptions()).extracting(DrillIn::index).containsExactly(0);
    }

    @Test
    void asManyExceptionsAsTheCapOmitNone() {
        BulkRig rig = new BulkRig();
        rig.bulk = new BulkSettings(100, 3, Duration.ofSeconds(30));

        BulkFollowResponse response = rig.run(direct(rig, "parcel-api", "nodata", 3));

        assertThat(response.exceptions()).hasSize(3);
        assertThat(response.targets().get(rig.label("parcel-api")).exceptionsOmitted()).isNull();
    }

    @Test
    void overTheCapTheChoiceTakesTurnsByTargetThenStatusThenIndexAndTheOmissionsAreExact() {
        BulkRig rig = new BulkRig();
        rig.bulk = new BulkSettings(100, 4, Duration.ofSeconds(30));
        rig.onFetch = (source, key) -> {
            if (key.startsWith("down")) {
                throw new IllegalStateException("down");
            }
        };
        List<String> links = List.of(
                rig.direct("parcel-api", "down-0"), rig.direct("parcel-api", "down-1"),
                rig.direct("parcel-api", "nodata-2"), rig.direct("parcel-api", "nodata-3"),
                rig.direct("parcel-api", "nodata-4"),
                rig.direct("depot-api", "down-5"), rig.direct("depot-api", "down-6"),
                rig.direct("depot-api", "down-7"));

        BulkFollowResponse response = rig.run(links);

        // Each target gets two: parcel one NO_DATA (the first status) and one FAILED, depot two FAILED.
        assertThat(response.exceptions()).extracting(DrillIn::index).containsExactly(0, 2, 5, 6);
        assertThat(response.targets().get(rig.label("parcel-api")).exceptionsOmitted()).isEqualTo(3);
        assertThat(response.targets().get(rig.label("depot-api")).exceptionsOmitted()).isEqualTo(1);
        assertThat(rig.run(links).exceptions()).isEqualTo(response.exceptions());
    }

    @Test
    void anOddCapGivesTheExtraLinkToTheFirstLabelInOrder() {
        BulkRig rig = new BulkRig();
        rig.bulk = new BulkSettings(100, 1, Duration.ofSeconds(30));
        String parcel = rig.label("parcel-api");
        String depot = rig.label("depot-api");
        String first = parcel.compareTo(depot) < 0 ? "parcel-api" : "depot-api";
        String second = first.equals("parcel-api") ? "depot-api" : "parcel-api";

        BulkFollowResponse response = rig.run(rig.direct(second, "nodata-1"), rig.direct(first, "nodata-2"));

        assertThat(response.exceptions()).extracting(DrillIn::target).containsExactly(rig.label(first));
    }

    // ---- the budget does not depend on timing ----

    /** A breaker that opens at the first failure and stays open. */
    private static SourceCircuitBreaker opening(BulkRig rig, Duration cooldown) {
        return new SourceCircuitBreaker(1, cooldown, rig.clock);
    }

    private static void fail(SourceCircuitBreaker breaker, String source) {
        breaker.record(new SourceOutcome(source, SourceOutcome.Status.FAILED, Duration.ZERO, null));
    }

    private static BulkRig threeLinkRig() {
        BulkRig rig = new BulkRig().resolver("routes", key -> BulkRig.keys("R-1"));
        rig.breaker = opening(rig, Duration.ofHours(1));
        rig.scopeTotalBudget = 3;
        return rig;
    }

    private static List<String> threeLinks(BulkRig rig) {
        return List.of(rig.direct("parcel-api", "down-1"), rig.translated("parcel-api", "routes", "O-1"),
                rig.direct("depot-api", "D-1"));
    }

    @Test
    void aBreakerOpenBeforeTheCallDoesNotChangeWhichLinkGetsTheBudgetRefusal() {
        BulkRig rig = threeLinkRig();
        fail(rig.breaker, "parcel-api");

        BulkFollowResponse response = rig.run(threeLinks(rig));

        assertThat(rig.counts(response, "parcel-api")).containsExactlyEntriesOf(Map.of("CIRCUIT_OPEN", 2));
        assertThat(rig.counts(response, "depot-api")).containsExactlyEntriesOf(Map.of("SCOPE_READ_BUDGET", 1));
        // What single follows would have charged: the resolver call alone.
        assertThat(rig.budget.scopeReads(BulkRig.SCOPE)).isEqualTo(1);
    }

    @Test
    void aBreakerThatOpensAfterTheNextLinkHasStartedGivesTheSameBudgetRefusal() {
        BulkRig rig = threeLinkRig();
        CountDownLatch secondReads = new CountDownLatch(1);
        rig.onFetch = (source, key) -> {
            if (key.equals("down-1")) {
                await(secondReads, 20_000);
                throw new IllegalStateException("down");
            }
            secondReads.countDown();
        };

        BulkFollowResponse response = rig.run(threeLinks(rig));

        assertThat(rig.counts(response, "parcel-api"))
                .containsExactlyInAnyOrderEntriesOf(Map.of("FAILED", 1, "ANSWERED", 1));
        assertThat(rig.counts(response, "depot-api")).containsExactlyEntriesOf(Map.of("SCOPE_READ_BUDGET", 1));
        assertThat(rig.budget.scopeReads(BulkRig.SCOPE)).isEqualTo(3);
    }

    @Test
    void aReadTheLinksWindowLeftNoTimeForIsHeldUntilTheCallEnds() {
        BulkRig rig = new BulkRig();
        rig.scopeTotalBudget = 1;
        rig.onPseudonym = key -> {
            if (key.equals("P-1")) {
                // The request timeout, well inside the bulk deadline: the next link is still started.
                rig.clock.advance(Duration.ofSeconds(10));
            }
        };

        BulkFollowResponse response = rig.run(rig.direct("parcel-api", "P-1"), rig.direct("depot-api", "D-1"));

        assertThat(rig.counts(response, "depot-api")).containsExactlyEntriesOf(Map.of("SCOPE_READ_BUDGET", 1));
        assertThat(rig.reads).isEmpty();
        assertThat(rig.budget.scopeReads(BulkRig.SCOPE)).isZero();
    }

    @Test
    void theKeysADeadlineLeftUnreadAreHeldToo() {
        BulkRig rig = new BulkRig().resolver("routes", key -> BulkRig.keys("R-1", "R-2"));
        rig.scopeTotalBudget = 3;
        rig.onFetch = (source, key) -> rig.clock.advance(Duration.ofSeconds(10));

        BulkFollowResponse response = rig.run(rig.translated("parcel-api", "routes", "O-1"),
                rig.direct("depot-api", "D-1"));

        assertThat(rig.counts(response, "depot-api")).containsExactlyEntriesOf(Map.of("SCOPE_READ_BUDGET", 1));
        assertThat(rig.reads).hasSize(1);
        assertThat(rig.budget.scopeReads(BulkRig.SCOPE)).isEqualTo(2);
        assertThat(response.targets().get(rig.label("parcel-api")).truncatedLinks()).isEqualTo(1);
    }

    @Test
    void theReadOfACallThatNeverStartedIsHeldUntilTheCallEnds() {
        BulkRig rig = new BulkRig();
        // The MDC fails as the call's thread opens it, before the source is called.
        rig.mdc = CorrelationMdc.of("test_id", (MDCAdapter) Proxy.newProxyInstance(MDCAdapter.class.getClassLoader(),
                new Class<?>[] {MDCAdapter.class}, (proxy, method, args) -> {
                    throw new IllegalStateException("no context");
                }));
        rig.scopeTotalBudget = 1;

        BulkFollowResponse response = rig.run(new BulkFollowRequest(
                List.of(rig.direct("parcel-api", "P-1"), rig.direct("depot-api", "D-1")), Set.of(), "", "", Set.of(),
                CorrelationIdPolicy.opaque("[a-z0-9-]+").validate("external-1")));

        assertThat(rig.counts(response, "depot-api")).containsExactlyEntriesOf(Map.of("SCOPE_READ_BUDGET", 1));
        assertThat(rig.reads).isEmpty();
        assertThat(rig.budget.scopeReads(BulkRig.SCOPE)).isZero();
    }

    @Test
    void aFirstReadThatDoesNotFitIsABudgetRefusalEvenWhenNoTimeIsLeft() {
        BulkRig rig = new BulkRig();
        rig.resolver("routes", key -> {
            rig.clock.advance(Duration.ofSeconds(10));
            return BulkRig.keys("R-1");
        });
        rig.scopeTotalBudget = 1;

        BulkFollowResponse response = rig.run(rig.translated("depot-api", "routes", "O-1"));

        assertThat(rig.counts(response, "depot-api")).containsExactlyEntriesOf(Map.of("SCOPE_READ_BUDGET", 1));
    }

    /** A parcel link whose source is not called, so its read is held, then a depot link. */
    private static BulkRig heldRig() {
        BulkRig rig = new BulkRig();
        rig.breaker = opening(rig, Duration.ofHours(1));
        fail(rig.breaker, "parcel-api");
        return rig;
    }

    @Test
    void aHeldReadIsGivenBackWhenTheDispatchThrows() {
        BulkRig rig = heldRig();
        rig.onPseudonym = key -> {
            if (key.equals("D-1")) {
                throw new AssertionError("broken");
            }
        };

        assertThatThrownBy(() -> rig.run(rig.direct("parcel-api", "P-1"), rig.direct("depot-api", "D-1")))
                .isInstanceOf(AssertionError.class);

        assertThat(rig.charged("P-1")).isZero();
    }

    @Test
    void aHeldReadIsGivenBackOnAnInterruptAndTheReadThatHappenedStaysCharged() {
        BulkRig rig = heldRig();
        Thread caller = Thread.currentThread();
        CountDownLatch never = new CountDownLatch(1);
        rig.onFetch = (source, key) -> {
            caller.interrupt();
            await(never, 20_000);
        };

        rig.run(rig.direct("parcel-api", "P-1"), rig.direct("depot-api", "D-1"));

        assertThat(Thread.interrupted()).isTrue();
        assertThat(rig.charged("P-1")).isZero();
        assertThat(rig.charged("D-1")).isEqualTo(1);
    }

    @Test
    void aHeldReadIsGivenBackWhenTheWholeCallIsRefused() {
        BulkRig rig = heldRig();
        rig.auditFails = event -> true;

        assertThat(catchThrowable(() -> rig.run(rig.direct("parcel-api", "P-1"), rig.direct("depot-api", "D-1"))))
                .isNotNull();

        assertThat(rig.charged("P-1")).isZero();
        assertThat(rig.charged("D-1")).isEqualTo(1);
    }

    // ---- half-open trials ----

    /** parcel-api is half open: the next admission takes its one trial. */
    private static BulkRig halfOpenRig() {
        BulkRig rig = new BulkRig();
        rig.breaker = opening(rig, Duration.ZERO);
        fail(rig.breaker, "parcel-api");
        return rig;
    }

    private static void assertTrialIsFree(BulkRig rig) {
        assertThat(rig.breaker.admit("parcel-api").holdsTrial()).isTrue();
    }

    @Test
    void aTrialComesBackWhenTheLinkThrowsBeforeItsRead() {
        BulkRig rig = halfOpenRig();
        rig.onPseudonym = key -> {
            throw new IllegalStateException("no pseudonym");
        };

        BulkFollowResponse response = rig.run(rig.direct("parcel-api", "P-1"));

        assertThat(rig.counts(response, "parcel-api")).containsExactlyEntriesOf(Map.of("REFUSED", 1));
        assertThat(rig.reads).isEmpty();
        assertTrialIsFree(rig);
    }

    @Test
    void aTrialComesBackWhenTheDeadlinePassesBeforeTheRead() {
        BulkRig rig = halfOpenRig();
        rig.onPseudonym = key -> rig.clock.advance(Duration.ofSeconds(10));

        BulkFollowResponse response = rig.run(rig.direct("parcel-api", "P-1"));

        assertThat(rig.counts(response, "parcel-api")).containsExactlyEntriesOf(Map.of("TIMED_OUT", 1));
        assertThat(rig.reads).isEmpty();
        assertTrialIsFree(rig);
    }

    @Test
    void aTrialComesBackWhenTheReadDoesNotFitTheBudget() {
        BulkRig rig = halfOpenRig().resolver("routes", key -> BulkRig.keys("R-1"));
        rig.scopeTotalBudget = 1;

        BulkFollowResponse response = rig.run(rig.translated("parcel-api", "routes", "O-1"));

        assertThat(rig.counts(response, "parcel-api")).containsExactlyEntriesOf(Map.of("SCOPE_READ_BUDGET", 1));
        assertTrialIsFree(rig);
    }

    @Test
    void aTrialComesBackWhenALaterKeyDoesNotFitTheBudget() {
        BulkRig rig = halfOpenRig().resolver("routes", key -> BulkRig.keys("R-1", "R-2"));
        rig.scopeTotalBudget = 2;
        // The first read fails, which re-opens the breaker: the second key takes a trial again.
        rig.onFetch = (source, key) -> {
            throw new IllegalStateException("down");
        };

        rig.run(rig.translated("parcel-api", "routes", "O-1"));

        assertThat(rig.reads).hasSize(1);
        assertTrialIsFree(rig);
    }

    // ---- items and truncation ----

    @Test
    void theItemOfAnExceptionIsItsPositionInTheItemsAFollowReturns() {
        BulkRig rig = new BulkRig().resolver("routes", key -> BulkRig.keys("ok-1", "nodata-1", "scrub-1"));
        rig.noteFor = key -> key.startsWith("scrub") ? "refuse" : "fine";
        String link = rig.translated("depot-api", "routes", "O-1");
        var items = rig.follow(link).sources().get(rig.label("depot-api")).items();

        BulkFollowResponse response = rig.run(new BulkFollowRequest(List.of(link),
                Set.of("ANSWERED", "NO_DATA", "REFUSED"), "", "", Set.of(), null));

        assertThat(items).hasSize(2);
        assertThat(response.exceptions()).hasSize(3);
        for (DrillIn exception : response.exceptions()) {
            if (exception.status().equals("REFUSED")) {
                assertThat(exception.item()).isNull();
            } else {
                assertThat(items.get(exception.item()).status()).isEqualTo(exception.status());
            }
        }
    }

    private static Integer truncated(BulkRig rig, BulkFollowResponse response) {
        return response.targets().get(rig.label("depot-api")).truncatedLinks();
    }

    @Test
    void aLinkWithRoomForOneOfItsTwoKeysIsCountedTruncated() {
        BulkRig rig = new BulkRig().resolver("routes", key -> BulkRig.keys("R-1", "R-2"));
        rig.scopeTotalBudget = 2;

        BulkFollowResponse response = rig.run(rig.translated("depot-api", "routes", "O-1"));

        assertThat(truncated(rig, response)).isEqualTo(1);
        assertThat(total(response)).isEqualTo(1);
    }

    @Test
    void linksWhoseResolverHasMoreKeysAreCountedPerTarget() {
        BulkRig rig = new BulkRig().resolver("routes",
                key -> new KeyResolver.Resolution(List.of("R-" + key), key.startsWith("more")));

        BulkFollowResponse response = rig.run(rig.translated("depot-api", "routes", "more-1"),
                rig.translated("depot-api", "routes", "more-2"), rig.translated("depot-api", "routes", "all-1"));

        assertThat(truncated(rig, response)).isEqualTo(2);
    }

    @Test
    void aLinkWhoseResolverLeftNoTimeForAnyReadIsCountedTruncated() {
        BulkRig rig = new BulkRig();
        rig.resolver("routes", key -> {
            rig.clock.advance(Duration.ofSeconds(10));
            return BulkRig.keys("R-1");
        });

        BulkFollowResponse response = rig.run(rig.translated("depot-api", "routes", "O-1"));

        assertThat(truncated(rig, response)).isEqualTo(1);
    }

    @Test
    void aLinkReadInFullOrRefusedOrOverTheBudgetIsNotCountedTruncated() {
        BulkRig rig = new BulkRig().resolver("routes",
                key -> new KeyResolver.Resolution(List.of("R-" + key), key.startsWith("scrub")));
        rig.noteFor = key -> key.startsWith("R-scrub") ? "refuse" : "fine";
        rig.scopeTotalBudget = 6;

        BulkFollowResponse response = rig.run(rig.direct("depot-api", "P-1"),
                rig.translated("depot-api", "routes", "O-1"), rig.translated("depot-api", "routes", "scrub-1"),
                rig.translated("depot-api", "routes", "O-2"));

        assertThat(rig.counts(response, "depot-api")).containsExactlyInAnyOrderEntriesOf(
                Map.of("ANSWERED", 2, "REFUSED", 1, "SCOPE_READ_BUDGET", 1));
        assertThat(truncated(rig, response)).isNull();
    }

    @Test
    void aLinkThatIsRefusedAfterItsReadsIsNotCountedTruncated() {
        BulkRig rig = new BulkRig().resolver("routes",
                key -> new KeyResolver.Resolution(List.of("R-1", "R-2"), true));
        rig.maxRecords = 3;
        rig.recordsPerSource = 3;
        rig.noteFor = key -> "list-1";

        BulkFollowResponse response = rig.run(rig.translated("depot-api", "routes", "O-1"));

        assertThat(rig.counts(response, "depot-api")).containsExactlyEntriesOf(Map.of("REFUSED", 2));
        assertThat(truncated(rig, response)).isNull();
    }

    @Test
    void aLinkWhoseEventIsTooLargeForAFollowIsNotCountedTruncated() {
        BulkRig rig = new BulkRig().resolver("routes",
                key -> new KeyResolver.Resolution(List.of("R-1"), true));
        rig.maxAuditEntryBytes = 3000;
        rig.noteFor = key -> "fat";
        String link = rig.translated("depot-api", "routes", "O-1");
        assertThatThrownBy(() -> rig.follow(link)).isInstanceOfSatisfying(PrivacyRefusedException.class,
                refused -> assertThat(refused.code()).isEqualTo("AUDIT_ENTRY_TOO_LARGE"));

        BulkFollowResponse response = rig.run(link);

        assertThat(rig.counts(response, "depot-api")).containsExactlyEntriesOf(Map.of("REFUSED", 1));
        assertThat(truncated(rig, response)).isNull();
    }

    @Test
    void aLinkAFollowRefusesWholeGivesItsExceptionsNoItem() {
        BulkRig rig = new BulkRig().resolver("routes", key -> BulkRig.keys("nodata-1", "scrub-1"));
        rig.noteFor = key -> "refuse";
        String link = rig.translated("depot-api", "routes", "O-1");
        assertThatThrownBy(() -> rig.follow(link)).isInstanceOf(PrivacyRefusedException.class);

        BulkFollowResponse response = rig.run(new BulkFollowRequest(List.of(link),
                Set.of("NO_DATA", "REFUSED"), "", "", Set.of(), null));

        assertThat(response.exceptions()).extracting(DrillIn::status, DrillIn::item).containsExactlyInAnyOrder(
                org.assertj.core.groups.Tuple.tuple("NO_DATA", null),
                org.assertj.core.groups.Tuple.tuple("REFUSED", null));
    }

    @Test
    void aLinkThatFailsToOpenStopsTheCallThoughItsCodeIsLinkInvalid() {
        BulkRig rig = new BulkRig();
        AtomicInteger checks = new AtomicInteger();
        rig.limiter = new LinkAttemptLimiter() {
            @Override
            public LockState lockState(AttemptSubject subject) {
                // The second check is the first link's: the clock then fails inside its open.
                if (checks.incrementAndGet() == 2) {
                    rig.clock.failOnce();
                }
                return LockState.UNLOCKED;
            }

            @Override
            public Admission recordFailure(AttemptSubject subject) {
                return Admission.WITHIN_LIMIT;
            }
        };
        List<String> links = List.of(rig.direct("parcel-api", "P-0"), rig.direct("parcel-api", "P-1"));

        assertThat(code(catchThrowable(() -> rig.run(links)))).isEqualTo("LINK_INVALID");
        assertThat(rig.events.get(0).fieldDispositions())
                .containsEntry("link", "REFUSED:LINK_ATTEMPTS_OPEN_FAILED");
        assertThat(rig.reads).isEmpty();
    }

    /** A limiter whose lock state is fixed, or that counts the failures it is told of. */
    private static final class BulkRigLimiter implements LinkAttemptLimiter {
        private final LockState state;
        private final AtomicInteger failures;

        BulkRigLimiter(LockState state) {
            this.state = state;
            this.failures = new AtomicInteger();
        }

        BulkRigLimiter(AtomicInteger failures) {
            this.state = LockState.UNLOCKED;
            this.failures = failures;
        }

        @Override
        public LockState lockState(AttemptSubject subject) {
            return state;
        }

        @Override
        public Admission recordFailure(AttemptSubject subject) {
            failures.incrementAndGet();
            return Admission.WITHIN_LIMIT;
        }
    }
}
