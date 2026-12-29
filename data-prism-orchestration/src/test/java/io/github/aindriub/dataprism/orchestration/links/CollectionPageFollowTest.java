package io.github.aindriub.dataprism.orchestration.links;

import io.github.aindriub.dataprism.annotations.InternalIdentifier;
import io.github.aindriub.dataprism.annotations.LlmExposedModel;
import io.github.aindriub.dataprism.annotations.NonSensitive;
import io.github.aindriub.dataprism.core.link.LinkAttemptGate;
import io.github.aindriub.dataprism.core.metrics.PrivacyMetrics;
import io.github.aindriub.dataprism.core.refusal.PrivacyRefusedException;
import io.github.aindriub.dataprism.orchestration.CollectionTruncationTest.Delivery;
import io.github.aindriub.dataprism.orchestration.CollectionTruncationTest.Depot;
import io.github.aindriub.dataprism.orchestration.CollectionTruncationTest.Mark;
import io.github.aindriub.dataprism.orchestration.CollectionTruncationTest.Rig;
import io.github.aindriub.dataprism.orchestration.CollectionTruncationTest.Scan;
import io.github.aindriub.dataprism.orchestration.ContextResponse;
import io.github.aindriub.dataprism.orchestration.SourceAliasing;
import io.github.aindriub.dataprism.orchestration.SourceResult;
import io.github.aindriub.dataprism.orchestration.catalog.CatalogQueries;
import io.github.aindriub.dataprism.orchestration.catalog.PagingSettings;
import io.github.aindriub.dataprism.orchestration.catalog.RealNamesPolicy;
import io.github.aindriub.dataprism.orchestration.catalog.SourceCatalog;
import io.github.aindriub.dataprism.orchestration.truncation.PageInfo;
import io.github.aindriub.dataprism.orchestration.truncation.TruncationMarker;
import io.github.aindriub.dataprism.pseudonymisation.HmacValueTokenSource;
import io.github.aindriub.dataprism.validation.ValidationResult;
import io.github.aindriub.dataprism.validation.Violation;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import java.time.Duration;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.stream.IntStream;

import static io.github.aindriub.dataprism.orchestration.CollectionTruncationTest.codes;
import static io.github.aindriub.dataprism.orchestration.CollectionTruncationTest.delivery;
import static io.github.aindriub.dataprism.orchestration.CollectionTruncationTest.refusal;
import static io.github.aindriub.dataprism.orchestration.CollectionTruncationTest.scan;
import static org.assertj.core.api.Assertions.assertThat;

/** {@code follow} of a collection page link: the next records of a cut array, or a uniform refusal. */
@Timeout(value = 60, threadMode = Timeout.ThreadMode.SEPARATE_THREAD)
class CollectionPageFollowTest {

    private static Rig rig(int scans) {
        return new Rig().source("scan-api", delivery(scans));
    }

    /** Three scans of six marks each. */
    private static Delivery nested() {
        return new Delivery("PARCEL-KEY-1", "a delivery",
                IntStream.range(0, 3).mapToObj(i -> scan(i, 6)).toList());
    }

    private static Delivery with(Delivery from, int index, String code) {
        List<Scan> scans = new ArrayList<>(from.scans());
        Scan old = scans.get(index);
        scans.set(index, new Scan(old.depot(), code, old.courier(), old.marks()));
        return new Delivery(from.id(), from.title(), scans);
    }

    private static SourceResult only(ContextResponse response) {
        assertThat(response.sources()).hasSize(1);
        return response.sources().values().iterator().next();
    }

    private static String next(SourceResult result) {
        return result.truncated().get(0).next().link();
    }

    /** Follows every next, nested ones too, and returns every page, the first read included. */
    private static List<SourceResult> walk(Rig rig, SourceResult first) {
        List<SourceResult> pages = new ArrayList<>(List.of(first));
        ArrayDeque<TruncationMarker> pending = new ArrayDeque<>(first.truncated());
        while (!pending.isEmpty()) {
            assertThat(pages.size()).isLessThan(100);
            SourceResult page = only(rig.follow(pending.removeFirst().next().link()));
            assertThat(page.status()).isEqualTo("ANSWERED");
            pages.add(page);
            pending.addAll(page.truncated());
        }
        return pages;
    }

    private static List<String> allCodes(List<SourceResult> pages) {
        List<String> codes = new ArrayList<>();
        pages.forEach(page -> page.entity().get("scans").forEach(scan -> {
            if (scan.has("code")) {
                codes.add(scan.get("code").asString());
            }
        }));
        return codes;
    }

    private static List<String> allMarks(List<SourceResult> pages) {
        List<String> marks = new ArrayList<>();
        pages.forEach(page -> page.entity().get("scans").forEach(scan -> {
            if (scan.has("marks")) {
                scan.get("marks").forEach(mark -> marks.add(mark.get("mark").asString()));
            }
        }));
        return marks;
    }

    @Test
    void followingEveryNextReturnsEveryRecordOnceInTheSourcesOrder() {
        Rig rig = rig(15);

        List<SourceResult> pages = walk(rig, only(rig.root()));

        assertThat(allCodes(pages)).containsExactlyElementsOf(IntStream.range(0, 15).mapToObj(i -> "code-" + i)
                .toList());
        assertThat(pages).hasSizeGreaterThan(2);
    }

    @Test
    void followingNestedNextsReturnsEveryNestedRecordOnce() {
        Rig rig = new Rig().source("scan-api", nested());

        List<SourceResult> pages = walk(rig, only(rig.root()));

        assertThat(allCodes(pages)).containsExactly("code-0", "code-1", "code-2");
        List<String> expected = new ArrayList<>();
        for (int i = 0; i < 3; i++) {
            for (int m = 0; m < 6; m++) {
                expected.add("mark-" + i + "-" + m);
            }
        }
        assertThat(allMarks(pages)).containsExactlyInAnyOrderElementsOf(expected);
        for (int i = 0; i < 3; i++) {
            String prefix = "mark-" + i + "-";
            assertThat(allMarks(pages).stream().filter(m -> m.startsWith(prefix)).toList()).isSorted();
        }
    }

    @Test
    void aFirstRecordThatDoesNotFitComesAloneWithItsOwnMarkerAndLastIsAboutThePagedArray() {
        Rig rig = new Rig().source("scan-api", new Delivery("PARCEL-KEY-1", "a delivery",
                IntStream.range(0, 4).mapToObj(i -> scan(i, 6)).toList()));

        List<SourceResult> pages = walk(rig, only(rig.root()));

        assertThat(pages).anySatisfy(page -> {
            assertThat(page.page()).isNotNull();
            assertThat(page.page().path()).isEqualTo("scans");
            assertThat(page.page().kept()).isEqualTo(1);
            assertThat(page.page().last()).isTrue();
            assertThat(page.truncated()).extracting(TruncationMarker::path).containsExactly("scans[3].marks");
        });
    }

    @Test
    void aPageHoldsOnlyTheCollectionAndTheLastOneSaysSo() {
        Rig rig = rig(6);
        SourceResult first = only(rig.root());

        SourceResult page = only(rig.follow(next(first)));

        assertThat(page.page()).isEqualTo(new PageInfo("scans", 4, 2, true));
        assertThat(page.truncated()).isEmpty();
        assertThat(page.entity().propertyNames()).containsExactly("scans");
        assertThat(codes(page.entity())).containsExactly("code-4", "code-5");
    }

    @Test
    void aPagesLinksIndexIntoItsEntityAndCarryTheKeysOfItsOwnRecords() {
        Rig rig = rig(8).source("depot-api", new Depot("north"), "depot-ref");
        SourceResult first = rig.root().sources().get("scan-api");

        SourceResult page = only(rig.follow(next(first)));

        assertThat(page.links()).extracting(IssuedLink::field)
                .containsExactly("scans[0].depot", "scans[1].depot", "scans[2].depot", "scans[3].depot");
        rig.follow(page.links().get(0).link());
        assertThat(rig.requests.get(rig.requests.size() - 1).subjectId()).isEqualTo("DEPOT-KEY-1004");
    }

    @Test
    void aPageReadIsChargedToTheSameSubjectAsTheFirstRead() {
        Rig rig = rig(15);
        rig.subjectBudget = 2;
        String link = next(only(rig.root()));
        String second = next(only(rig.follow(link)));

        assertThat(refusal(() -> rig.follow(second)).code()).isEqualTo("SCOPE_READ_BUDGET");
    }

    @Test
    void aPageReadIsChargedToTheScopeTotal() {
        Rig rig = rig(15);
        rig.totalBudget = 2;
        String second = next(only(rig.follow(next(only(rig.root())))));

        assertThat(refusal(() -> rig.follow(second)).code()).isEqualTo("SCOPE_READ_BUDGET");
    }

    @Test
    void aPageReadValidatesTheWholeRecordAgain() {
        Rig rig = rig(15);
        String link = next(only(rig.root()));
        rig.validators.add((tree, prohibited, emitted, context) -> tree.toString().contains("code-14")
                ? ValidationResult.failed(List.of(new Violation("$.scans", "STUB", "TEST"))) : ValidationResult.ok());

        assertThat(refusal(() -> rig.follow(link)).code()).isEqualTo("VALIDATION_FAILED");
    }

    @Test
    void aPageReadIsOneFollowAuditEvent() {
        Rig rig = rig(15);
        String link = next(only(rig.root()));
        rig.audit.clear();

        rig.follow(link);

        assertThat(rig.audit).singleElement().satisfies(event -> {
            assertThat(event.tool()).isEqualTo("follow");
            assertThat(event.policyDecision()).isEqualTo("ALLOW");
            assertThat(event.subjectPseudonym()).isEqualTo("SUBJ-1");
            assertThat(event.sourceSystems()).containsExactly("scan-api:ANSWERED");
        });
    }

    @Test
    void aRootPageLinkGoesThroughTheIdentityResolverAgain() {
        Rig rig = rig(15);
        String link = next(only(rig.root()));
        rig.expanded.clear();

        rig.follow(link);

        assertThat(rig.expanded).containsExactly("subject-secret-1");
    }

    @Test
    void aPageLinkOfADirectFollowReadsTheSameChainedKeyAgain() {
        Rig rig = new Rig().source("scan-api", delivery(12), "parcel-ref").source("origin-api", delivery(1));
        String link = rig.root().sources().get("origin-api").links().stream()
                .filter(l -> l.target().equals("scan-api")).findFirst().orElseThrow().link();
        String next = next(only(rig.follow(link)));
        rig.requests.clear();

        SourceResult page = only(rig.follow(next));

        assertThat(codes(page.entity())).containsExactly("code-4", "code-5", "code-6", "code-7");
        assertThat(rig.requests).singleElement().satisfies(request -> {
            assertThat(request.subjectId()).isEqualTo("PARCEL-KEY-1");
            assertThat(request.keyNamespace()).map(Object::toString).hasValueSatisfying(
                    namespace -> assertThat(namespace).contains("parcel-ref"));
        });
    }

    private static void assertDrift(Rig rig, String link) {
        PrivacyRefusedException refused = refusal(() -> rig.follow(link));
        assertThat(refused.code()).isEqualTo("LINK_INVALID");
        assertThat(rig.lastAudit().policyDecision()).isEqualTo("DENY:LINK_INVALID");
        assertThat(rig.lastAudit().fieldDispositions()).containsEntry("link", "REFUSED:LINK_ORIGIN_DRIFT")
                .doesNotContainKey("merged:<refused>");
    }

    @Test
    void aChangeAtTheBoundaryIsDriftAndIsNotCountedByTheLimiter() {
        Rig rig = rig(12);
        String link = next(only(rig.root()));
        rig.data.put("scan-api", with(delivery(12), 3, "changed"));
        for (int i = 0; i < 5; i++) {
            assertDrift(rig, link);
        }

        rig.data.put("scan-api", delivery(12));

        assertThat(only(rig.follow(link)).status()).isEqualTo("ANSWERED");
    }

    @Test
    void aRecordInsertedAheadOfTheBoundaryIsDrift() {
        Rig rig = rig(12);
        String link = next(only(rig.root()));
        List<Scan> scans = new ArrayList<>(delivery(12).scans());
        scans.add(0, scan(99, 0));
        rig.data.put("scan-api", new Delivery("PARCEL-KEY-1", "a delivery", scans));

        assertDrift(rig, link);
    }

    @Test
    void aChangeBehindTheBoundaryShowsInTheLaterPage() {
        Rig rig = rig(12);
        String link = next(only(rig.root()));
        rig.data.put("scan-api", with(delivery(12), 5, "changed"));

        assertThat(codes(only(rig.follow(link)).entity())).containsExactly("code-4", "changed", "code-6", "code-7");
    }

    @Test
    void aMissingBoundaryRecordOrRecordIsDrift() {
        Rig rig = rig(12);
        String link = next(only(rig.root()));

        rig.data.put("scan-api", delivery(3));
        assertDrift(rig, link);

        rig.data.remove("scan-api");
        assertDrift(rig, link);
    }

    @Test
    void aReorderedParentIsNoticedAtOffsetZeroOfANestedArray() {
        Delivery two = new Delivery("PARCEL-KEY-1", "a delivery", List.of(scan(0, 6), scan(1, 6)));
        Rig rig = new Rig().source("scan-api", two);
        rig.perRecords = 3;
        SourceResult first = only(rig.root());
        assertThat(first.truncated()).extracting(TruncationMarker::kept).containsOnly(0);
        String link = next(first);
        List<Scan> swapped = new ArrayList<>(two.scans());
        Collections.reverse(swapped);
        rig.data.put("scan-api", new Delivery(two.id(), two.title(), swapped));

        assertDrift(rig, link);
    }

    /** The next of the first read's marker for {@code path}, which starts after three records. */
    private static String linkAfterThreeOf(SourceResult first, String path) {
        TruncationMarker marker = first.truncated().stream().filter(m -> m.path().equals(path)).findFirst()
                .orElseThrow();
        assertThat(marker.kept()).isEqualTo(3);
        return marker.next().link();
    }

    /** Three marks that every record shares, then three of its own. */
    private static List<Mark> marks(String own) {
        return IntStream.range(0, 6).mapToObj(m -> new Mark(m < 3 ? "ok" : own + "-" + m)).toList();
    }

    @Test
    void aSwappedParentIsDriftAtAnOffsetPastZeroOfANestedArray() {
        List<Scan> two = new ArrayList<>(List.of(new Scan("DEPOT-KEY-1000", "code-0", "Courier Secretname0",
                marks("zero")), new Scan("DEPOT-KEY-1001", "code-1", "Courier Secretname1", marks("one"))));
        Rig rig = new Rig().source("scan-api", new Delivery("PARCEL-KEY-1", "a delivery", List.copyOf(two)));
        rig.perRecords = 7;
        String link = linkAfterThreeOf(only(rig.root()), "scans[0].marks");
        Collections.reverse(two);
        rig.data.put("scan-api", new Delivery("PARCEL-KEY-1", "a delivery", two));

        assertDrift(rig, link);
    }

    @LlmExposedModel
    public record Stop(@NonSensitive(reason = "test") String label,
                       @NonSensitive(reason = "test") List<Mark> marks) {
    }

    @LlmExposedModel
    public record Leg(@NonSensitive(reason = "test") String code,
                      @NonSensitive(reason = "test") List<Stop> stops) {
    }

    @LlmExposedModel
    public record Route(@InternalIdentifier String id, @NonSensitive(reason = "test") String title,
                        @NonSensitive(reason = "test") List<Leg> legs) {
    }

    private static Leg leg(String code) {
        return new Leg(code, List.of(new Stop("stop", marks(code))));
    }

    @Test
    void swappedGrandparentsAreDriftThoughTheParentsLookTheSame() {
        Rig rig = new Rig().source("route-api",
                new Route("ROUTE-KEY-1", "a route", List.of(leg("leg-a"), leg("leg-b"))));
        rig.perRecords = 9;
        String link = linkAfterThreeOf(only(rig.root()), "legs[0].stops[0].marks");
        rig.data.put("route-api", new Route("ROUTE-KEY-1", "a route", List.of(leg("leg-b"), leg("leg-a"))));

        assertDrift(rig, link);
    }

    @Test
    void aChangeOfTheRootsOwnPartIsNotDriftForANestedPage() {
        Rig rig = new Rig().source("route-api", new Route("ROUTE-KEY-1", "a route", List.of(leg("leg-a"))));
        rig.perRecords = 6;
        String link = linkAfterThreeOf(only(rig.root()), "legs[0].stops[0].marks");
        rig.data.put("route-api", new Route("ROUTE-KEY-1", "renamed", List.of(leg("leg-a"))));

        assertThat(only(rig.follow(link)).status()).isEqualTo("ANSWERED");
    }

    @Test
    void aPageLinkSealedBeforeALinkKeyRotationStillPages() {
        Rig rig = rig(12);
        String link = next(only(rig.root()));
        rig.rotateLinkKey();

        assertThat(codes(only(rig.follow(link)).entity())).containsExactly("code-4", "code-5", "code-6", "code-7");
    }

    @Test
    void aRootPageReadShowsTheSubjectIdWhereTheFirstReadShowsIt() {
        Delivery titled = new Delivery("PARCEL-KEY-1", "subject-secret-1", delivery(12).scans());
        Rig rig = new Rig().source("scan-api", titled);
        SourceResult first = only(rig.root());
        assertThat(first.entity().get("title").asString()).isEqualTo("subject-secret-1");

        SourceResult page = only(rig.follow(next(first)));

        assertThat(page.status()).isEqualTo("ANSWERED");
        assertThat(codes(page.entity())).containsExactly("code-4", "code-5", "code-6", "code-7");
    }

    @Test
    void aPageOfANamespacedReadStillRefusesARecordThatShowsItsChainedKey() {
        Rig rig = new Rig().source("scan-api", delivery(12), "parcel-ref").source("origin-api", delivery(1));
        String link = rig.root().sources().get("origin-api").links().stream()
                .filter(l -> l.target().equals("scan-api")).findFirst().orElseThrow().link();
        String next = next(only(rig.follow(link)));
        // The record's own id is another one, so only the chained key says that this value is raw.
        rig.data.put("scan-api", new Delivery("PARCEL-KEY-2", "PARCEL-KEY-1", delivery(12).scans()));

        assertThat(refusal(() -> rig.follow(next)).code()).isEqualTo("VALIDATION_FAILED");
    }

    private record Refusal(String message, Object audit) {
    }

    private static Refusal refused(Rig rig, String link) {
        PrivacyRefusedException refused = refusal(() -> rig.follow(link));
        assertThat(refused.code()).isEqualTo("LINK_INVALID");
        return new Refusal(refused.getMessage(), rig.lastAudit().fieldDispositions().get("link"));
    }

    @Test
    void aPageLinkIsRefusedAsEveryInvalidLinkInAnotherScopeForAnotherCallerAndOnceExpired() {
        Rig rig = rig(12);
        String link = next(only(rig.root()));

        rig.scope = "SCOPE-2";
        Refusal scope = refused(rig, link);
        rig.scope = Rig.SCOPE;
        rig.principal = "investigator-2";
        Refusal caller = refused(rig, link);
        rig.principal = "investigator-1";
        rig.now = rig.now.plus(Duration.ofMinutes(31));
        Refusal expired = refused(rig, link);

        assertThat(List.of(scope.message(), caller.message(), expired.message())).containsOnly(scope.message());
        assertThat(expired.audit()).isEqualTo("REFUSED:LINK_EXPIRED");
    }

    @Test
    void aPageLinkForATargetNoLongerPermittedOrDeclaringItsNamespaceIsRefused() {
        Rig rig = new Rig().source("scan-api", delivery(12), "parcel-ref").source("origin-api", delivery(1));
        String followed = rig.root().sources().get("origin-api").links().stream()
                .filter(l -> l.target().equals("scan-api")).findFirst().orElseThrow().link();
        String link = next(only(rig.follow(followed)));
        rig.requests.clear();

        rig.visibility = (caller, name) -> !name.equals("scan-api");
        Refusal hidden = refused(rig, link);
        rig.visibility = (caller, name) -> true;
        rig.redeclare("scan-api");
        Refusal undeclared = refused(rig, link);

        assertThat(hidden.message()).isEqualTo(undeclared.message());
        assertThat(hidden.audit()).isEqualTo("REFUSED:LINK_TARGET_NOT_PERMITTED");
        assertThat(undeclared.audit()).isEqualTo("REFUSED:LINK_RELATION_UNDECLARED");
        assertThat(rig.requests).isEmpty();
    }

    @Test
    void listSourcesDoesNotTakeAPageLink() {
        Rig rig = rig(12);
        String link = next(only(rig.root()));
        CatalogQueries queries = new CatalogQueries(SourceCatalog.build(List.of(), Map.of()), rig.visibility,
                new SourceAliasing(new HmacValueTokenSource(rig.secrets)), new RealNamesPolicy(List.of()),
                rig.orchestrator(), rig.validators, new PagingSettings(25, 100, Duration.ofMinutes(15)),
                new CatalogQueries.PageLinks(rig.codec(), rig.keys, new LinkAttemptGate(rig.codec(), rig.limiter)),
                true, PrivacyMetrics.none(), java.time.Clock.fixed(rig.now, java.time.ZoneOffset.UTC));

        CatalogQueries.Outcome outcome = queries.listSources(new CatalogQueries.ListRequest(null, null, null, link),
                rig.caller(), rig.context(), null, "c-1");

        assertThat(outcome.refusalCode()).isEqualTo("LINK_INVALID");
        assertThat(outcome.dispositions()).containsEntry("link", "REFUSED:LINK_WRONG_TOOL");
    }
}
