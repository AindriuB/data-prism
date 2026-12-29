package io.github.aindriub.dataprism.orchestration.links;

import io.github.aindriub.dataprism.annotations.InternalIdentifier;
import io.github.aindriub.dataprism.annotations.LlmExposedModel;
import io.github.aindriub.dataprism.annotations.NonSensitive;
import io.github.aindriub.dataprism.core.link.LinkAttemptGate;
import io.github.aindriub.dataprism.core.model.PrivacyContext;
import io.github.aindriub.dataprism.core.spi.ChainableView;
import io.github.aindriub.dataprism.core.model.ScrubResult;
import io.github.aindriub.dataprism.core.spi.ScrubbingEngine;
import io.github.aindriub.dataprism.core.engine.SourceTree;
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
import java.util.Optional;
import java.util.Set;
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

    /** The next of the first read's marker for {@code path}, which starts after {@code kept} records. */
    private static String linkAfter(SourceResult first, String path, int kept) {
        TruncationMarker marker = first.truncated().stream().filter(m -> m.path().equals(path)).findFirst()
                .orElseThrow();
        assertThat(marker.kept()).isEqualTo(kept);
        return marker.next().link();
    }

    private static String linkAfterThreeOf(SourceResult first, String path) {
        return linkAfter(first, path, 3);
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

    private static Delivery of(List<Scan> scans) {
        return new Delivery("PARCEL-KEY-1", "a delivery", List.copyOf(scans));
    }

    @Test
    void aChangeOfAnEarlierRecordIsDrift() {
        Rig rig = rig(12);
        String link = next(only(rig.root()));

        rig.data.put("scan-api", with(delivery(12), 0, "changed"));

        assertDrift(rig, link);
    }

    @Test
    void earlierRecordsThatChangedPlacesAreDrift() {
        Rig rig = rig(12);
        String link = next(only(rig.root()));
        List<Scan> scans = new ArrayList<>(delivery(12).scans());

        Collections.swap(scans, 1, 2);
        rig.data.put("scan-api", of(scans));

        assertDrift(rig, link);
    }

    @Test
    void recordsInsertedInFrontAreDriftThoughTheRecordBeforeTheOffsetLooksTheSame() {
        Scan ok = scan(1, 0);
        List<Scan> scans = new ArrayList<>(List.of(scan(0, 0), ok, scan(2, 0), ok));
        IntStream.range(4, 12).forEach(i -> scans.add(scan(i, 0)));
        Rig rig = new Rig().source("scan-api", of(scans));
        String link = linkAfter(only(rig.root()), "scans", 4);

        scans.addAll(0, List.of(scan(98, 0), scan(99, 0)));
        rig.data.put("scan-api", of(scans));

        assertDrift(rig, link);
    }

    private static List<Mark> list(String... values) {
        return java.util.Arrays.stream(values).map(Mark::new).toList();
    }

    private static Delivery oneScan(List<Mark> marks) {
        return of(List.of(new Scan("DEPOT-KEY-1000", "code-0", "Courier Secretname0", marks)));
    }

    /** One scan of six marks, three of which the first read keeps. */
    private static Rig marked() {
        Rig rig = new Rig().source("scan-api", oneScan(list("m0", "m1", "m2", "m3", "m4", "m5")));
        rig.perRecords = 5;
        return rig;
    }

    @Test
    void aChangeOfTheNestedRecordBeforeTheOffsetIsDrift() {
        Rig rig = marked();
        String link = linkAfterThreeOf(only(rig.root()), "scans[0].marks");

        rig.data.put("scan-api", oneScan(list("m0", "m1", "changed", "m3", "m4", "m5")));

        assertDrift(rig, link);
    }

    @Test
    void aChangeOfAnEarlierNestedRecordIsDrift() {
        Rig rig = marked();
        String link = linkAfterThreeOf(only(rig.root()), "scans[0].marks");

        rig.data.put("scan-api", oneScan(list("changed", "m1", "m2", "m3", "m4", "m5")));

        assertDrift(rig, link);
    }

    @LlmExposedModel
    public record Group(@NonSensitive(reason = "test") List<Mark> items,
                        @NonSensitive(reason = "test") List<Mark> tags) {
    }

    @LlmExposedModel
    public record NamedGroup(@NonSensitive(reason = "test") String name,
                             @NonSensitive(reason = "test") List<Mark> items,
                             @NonSensitive(reason = "test") List<Mark> tags) {
    }

    @LlmExposedModel
    public record Board(@InternalIdentifier String id, @NonSensitive(reason = "test") String title,
                        @NonSensitive(reason = "test") List<Group> groups,
                        @NonSensitive(reason = "test") List<Mark> extras) {
    }

    @LlmExposedModel
    public record NamedBoard(@InternalIdentifier String id,
                             @NonSensitive(reason = "test") List<NamedGroup> groups) {
    }

    /** Six items: two that every group shares, then four of its own. */
    private static List<Mark> items(String own) {
        return list("ok", "ok", own + "-2", own + "-3", own + "-4", own + "-5");
    }

    private static Group group(String own) {
        return new Group(items(own), list(own + "-tag"));
    }

    private static Board board(Group... groups) {
        return new Board("BOARD-KEY-1", "a board", List.of(groups), list("x0"));
    }

    private static Rig boardRig(Board board) {
        Rig rig = new Rig().source("board-api", board);
        rig.perRecords = 8;
        return rig;
    }

    @Test
    void parentsWithoutAnOwnPartThatChangedPlacesAreDrift() {
        Rig rig = boardRig(board(group("a"), group("b")));
        SourceResult first = only(rig.root());
        String items = linkAfter(first, "groups[0].items", 2);
        String tags = linkAfter(first, "groups[1].tags", 0);

        rig.data.put("board-api", board(group("b"), group("a")));

        assertDrift(rig, items);
        assertDrift(rig, tags);
    }

    private static NamedBoard named(String first, String second) {
        return new NamedBoard("BOARD-KEY-1", java.util.stream.Stream.of(first, second)
                .map(own -> new NamedGroup("same", items(own), list(own + "-tag"))).toList());
    }

    @Test
    void parentsWithAnEqualOwnPartThatChangedPlacesAreDrift() {
        Rig rig = new Rig().source("board-api", named("a", "b"));
        rig.perRecords = 7;
        SourceResult first = only(rig.root());
        String items = linkAfter(first, "groups[0].items", 2);
        String tags = linkAfter(first, "groups[1].tags", 0);

        rig.data.put("board-api", named("b", "a"));

        assertDrift(rig, items);
        assertDrift(rig, tags);
    }

    @LlmExposedModel
    public record Bin(@NonSensitive(reason = "test") List<Mark> items) {
    }

    @LlmExposedModel
    public record Bins(@InternalIdentifier String id, @NonSensitive(reason = "test") List<Bin> groups) {
    }

    @Test
    void aParentInsertedInFrontIsDriftWhereTheParentsHaveNeitherAnOwnPartNorASibling() {
        Bin a = new Bin(list("a0", "a1", "a2"));
        Bin b = new Bin(list("b0", "b1", "b2"));
        Rig rig = new Rig().source("bin-api", new Bins("BIN-KEY-1", List.of(a, b)));
        String link = linkAfter(only(rig.root()), "groups[1].items", 0);

        rig.data.put("bin-api", new Bins("BIN-KEY-1", List.of(new Bin(list("new")), a, b)));

        assertDrift(rig, link);
    }

    @Test
    void aSiblingArrayOfTheEnclosingRecordThatGrewIsDrift() {
        Rig rig = boardRig(board(group("a")));
        rig.perRecords = 6;
        String link = linkAfter(only(rig.root()), "groups[0].items", 2);

        rig.data.put("board-api", board(new Group(items("a"), list("a-tag", "another"))));

        assertDrift(rig, link);
    }

    @Test
    void aRecordAppendedToThePagedArrayIsNotDrift() {
        Rig rig = rig(12);
        String link = next(only(rig.root()));

        rig.data.put("scan-api", delivery(13));

        assertThat(codes(only(rig.follow(link)).entity())).containsExactly("code-4", "code-5", "code-6", "code-7");
    }

    @Test
    void aRecordAppendedToAPagedNestedArrayIsNotDrift() {
        Rig rig = marked();
        String link = linkAfterThreeOf(only(rig.root()), "scans[0].marks");

        rig.data.put("scan-api", oneScan(list("m0", "m1", "m2", "m3", "m4", "m5", "m6")));

        assertThat(only(rig.follow(link)).status()).isEqualTo("ANSWERED");
    }

    @Test
    void aChangeOfALaterParentIsNotDrift() {
        Rig rig = boardRig(board(group("a"), group("b")));
        String link = linkAfter(only(rig.root()), "groups[0].items", 2);

        rig.data.put("board-api", board(group("a"), group("changed")));

        assertThat(only(rig.follow(link)).status()).isEqualTo("ANSWERED");
    }

    @Test
    void aChangeOfTheRootsOwnPartOrAnotherRootArrayIsNotDrift() {
        Rig rig = boardRig(board(group("a"), group("b")));
        SourceResult first = only(rig.root());
        String items = linkAfter(first, "groups[0].items", 2);
        String tags = linkAfter(first, "groups[1].tags", 0);

        rig.data.put("board-api", new Board("BOARD-KEY-1", "renamed", List.of(group("a"), group("b")),
                list("changed", "more")));

        assertThat(only(rig.follow(items)).status()).isEqualTo("ANSWERED");
        assertThat(only(rig.follow(tags)).status()).isEqualTo("ANSWERED");
    }

    /** The residual: nothing ahead of the boundary tells the two parents apart. */
    @Test
    void parentsThatChangedPlacesWithEverythingAheadOfTheBoundaryEqualAnswerWithTheCurrentRecords() {
        Group a = new Group(items("a"), list("tag"));
        Group b = new Group(items("b"), list("tag"));
        Rig rig = boardRig(board(a, b));
        String link = linkAfter(only(rig.root()), "groups[0].items", 2);

        rig.data.put("board-api", board(b, a));

        SourceResult page = only(rig.follow(link));
        assertThat(page.entity().get("groups").get(0).get("items").get(0).get("mark").asString()).isEqualTo("b-2");
    }

    @Test
    void aRawArrayThatIsNotTheScrubbedOneRecordForRecordRefusesTheSource() {
        Rig rig = rig(12);
        rig.engine = delegate -> new ScrubbingEngine() {
            @Override
            public ScrubResult scrub(Object source, PrivacyContext context) {
                return delegate.scrub(source, context);
            }

            @Override
            public Optional<ChainableView> chainableView(String sourceName, Object record) {
                return Optional.of(new ChainableView(List.of(), SourceTree.of(delivery(13))));
            }
        };

        assertThat(refusal(rig::root).code()).isEqualTo("TOO_MANY_RECORDS");
    }

    @Test
    void aPageReadAuditsItsDispositions() {
        Rig rig = rig(12);
        String link = next(only(rig.root()));
        rig.audit.clear();

        rig.follow(link);

        assertThat(rig.lastAudit().fieldDispositions().entrySet()).anyMatch(e -> e.getKey().startsWith("scan-api:/")
                && e.getKey().endsWith("courier") && e.getValue().equals("SYNTHESIZE"));
    }

    @Test
    void aRefusedPageKeepsItsRefusedEntryInTheAudit() {
        Rig rig = rig(12);
        String link = next(only(rig.root()));
        rig.validators.add((tree, prohibited, emitted, context) -> tree.toString().contains("code-11")
                ? ValidationResult.failed(List.of(new Violation("$.scans", "STUB", "TEST"))) : ValidationResult.ok());

        assertThat(refusal(() -> rig.follow(link)).code()).isEqualTo("VALIDATION_FAILED");

        assertThat(rig.lastAudit().fieldDispositions())
                .containsEntry("scan-api:<refused>", "REFUSED:VALIDATION_FAILED");
    }

    /** The page link of a direct follow by {@code parcel-ref} to scan-api. */
    private static String chainedPageLink(Rig rig) {
        String followed = rig.root().sources().get("origin-api").links().stream()
                .filter(l -> l.target().equals("scan-api")).findFirst().orElseThrow().link();
        String link = next(only(rig.follow(followed)));
        rig.requests.clear();
        return link;
    }

    private static void assertUndeclared(Rig rig, String link) {
        assertThat(refused(rig, link).audit()).isEqualTo("REFUSED:LINK_RELATION_UNDECLARED");
        assertThat(rig.requests).isEmpty();
    }

    @Test
    void aRootPageLinkForASourceThatNoLongerServesTheEntityTypeIsRefused() {
        Rig rig = rig(12);
        String link = next(only(rig.root()));
        rig.requests.clear();

        rig.entityTypes.put("scan-api", Set.of("OTHER"));
        rig.redeclare("scan-api");

        assertUndeclared(rig, link);
    }

    @Test
    void aPageLinkForATargetNowReachedOnlyThroughAResolverIsRefused() {
        Rig rig = new Rig().source("scan-api", delivery(12), "parcel-ref").source("origin-api", delivery(1));
        String link = chainedPageLink(rig);

        rig.redeclare("scan-api", "scan-ref").resolver("parcel-ref", "scan-ref", List.of("OTHER-KEY"));

        assertUndeclared(rig, link);
    }

    @Test
    void aPageLinkForATargetThatDeclaresAnotherEntityTypeIsRefused() {
        Rig rig = new Rig().source("scan-api", delivery(12), "parcel-ref").source("origin-api", delivery(1));
        String link = chainedPageLink(rig);

        rig.entityTypes.put("scan-api", Set.of("OTHER"));
        rig.redeclare("scan-api", "parcel-ref");

        assertUndeclared(rig, link);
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
