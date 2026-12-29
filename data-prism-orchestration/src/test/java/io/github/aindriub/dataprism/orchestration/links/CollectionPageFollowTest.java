package io.github.aindriub.dataprism.orchestration.links;

import io.github.aindriub.dataprism.core.link.LinkBinding;
import io.github.aindriub.dataprism.core.link.LinkOpenResult;
import io.github.aindriub.dataprism.core.link.LinkRelation;
import io.github.aindriub.dataprism.core.link.CollectionPagePayload;
import io.github.aindriub.dataprism.core.link.SealResult;
import io.github.aindriub.dataprism.core.metrics.Metric;
import io.github.aindriub.dataprism.core.correlation.CorrelationIdPolicy;
import io.github.aindriub.dataprism.core.correlation.ExternalCorrelationId;
import io.github.aindriub.dataprism.core.spi.IdentityResolver;
import io.github.aindriub.dataprism.core.spi.KeyNamespace;
import io.github.aindriub.dataprism.orchestration.FollowRequest;
import io.github.aindriub.dataprism.orchestration.ResponseSize;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.JsonNodeFactory;
import java.time.Instant;
import java.util.TreeMap;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.UnaryOperator;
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
import io.github.aindriub.dataprism.orchestration.CollectionTruncationTest;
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
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ObjectNode;

import java.time.Duration;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;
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
                .doesNotContainKey("merged:<refused>")
                // A page that drifted is not answered, so no field of it is audited as disposed.
                .noneSatisfy((key, value) -> assertThat(key).contains(":/"));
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

    @LlmExposedModel
    public record Box(@NonSensitive(reason = "test") String note,
                      @NonSensitive(reason = "test") List<Mark> items) {
    }

    @LlmExposedModel
    public record Crate(@NonSensitive(reason = "test") Box box) {
    }

    @LlmExposedModel
    public record Hold(@InternalIdentifier String id, @NonSensitive(reason = "test") List<Crate> crates) {
    }

    private static Hold hold(String note) {
        return new Hold("HOLD-KEY-1", List.of(new Crate(new Box(note, list("m0", "m1", "m2", "m3", "m4", "m5")))));
    }

    @Test
    void aChangeOfWhatThePlainObjectAroundThePagedArrayHoldsIsDrift() {
        Rig rig = new Rig().source("hold-api", hold("first"));
        rig.perRecords = 5;
        String link = linkAfterThreeOf(only(rig.root()), "crates[0].box.items");

        rig.data.put("hold-api", hold("changed"));

        assertDrift(rig, link);
    }

    /** A rig whose raw tree is the one held here, as an engine with its own tree gives it. */
    private static AtomicReference<JsonNode> rawTreeOf(Rig rig, Object record) {
        AtomicReference<JsonNode> raw = new AtomicReference<>(SourceTree.of(record));
        rig.engine = delegate -> new ScrubbingEngine() {
            @Override
            public ScrubResult scrub(Object source, PrivacyContext context) {
                return delegate.scrub(source, context);
            }

            @Override
            public Optional<ChainableView> chainableView(String sourceName, Object ignored) {
                return Optional.of(new ChainableView(List.of(), raw.get()));
            }
        };
        return raw;
    }

    /** A copy of the tree with the first scan changed. */
    private static JsonNode firstScan(JsonNode tree, Consumer<ObjectNode> change) {
        JsonNode copy = tree.deepCopy();
        change.accept((ObjectNode) copy.get("scans").get(0));
        return copy;
    }

    @Test
    void aRawTreeThatOnlyWritesItsKeysInAnotherOrderIsNotDrift() {
        Rig rig = rig(12);
        AtomicReference<JsonNode> raw = rawTreeOf(rig, delivery(12));
        String link = next(only(rig.root()));

        raw.set(firstScan(raw.get(), scan -> scan.set("depot", scan.remove("depot"))));

        assertThat(codes(only(rig.follow(link)).entity())).containsExactly("code-4", "code-5", "code-6", "code-7");
    }

    @Test
    void aNumberThatBecameTextAheadOfTheBoundaryIsDrift() {
        Rig rig = rig(12);
        AtomicReference<JsonNode> raw = rawTreeOf(rig, delivery(12));
        raw.set(firstScan(raw.get(), scan -> scan.put("weight", 1)));
        String link = next(only(rig.root()));

        raw.set(firstScan(raw.get(), scan -> scan.put("weight", "1")));

        assertDrift(rig, link);
    }

    @Test
    void aNullFieldThatIsGoneAheadOfTheBoundaryIsDrift() {
        Rig rig = rig(12);
        AtomicReference<JsonNode> raw = rawTreeOf(rig, delivery(12));
        raw.set(firstScan(raw.get(), scan -> scan.putNull("weight")));
        String link = next(only(rig.root()));

        raw.set(firstScan(raw.get(), scan -> scan.remove("weight")));

        assertDrift(rig, link);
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
                .containsEntry("scan-api:<refused>", "REFUSED:VALIDATION_FAILED")
                .doesNotContainKey("merged:<refused>");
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

    // ---- what the final check is given ----

    private record Checked(JsonNode tree, Set<String> prohibited, Set<String> emitted) {
    }

    /** Holds what the last validation read; the final check of a call is its last. */
    private static AtomicReference<Checked> recordingChecks(Rig rig) {
        AtomicReference<Checked> last = new AtomicReference<>();
        rig.validators.add((tree, prohibited, emitted, context) -> {
            last.set(new Checked(tree.deepCopy(), Set.copyOf(prohibited), Set.copyOf(emitted)));
            return ValidationResult.ok();
        });
        return last;
    }

    /** The entities, then the links, then the markers, as they leave. */
    private static ArrayNode leaving(ContextResponse response) {
        ArrayNode all = JsonNodeFactory.instance.arrayNode();
        List<SourceResult> results = new TreeMap<>(response.sources()).values().stream().toList();
        results.forEach(result -> all.add(result.entity()));
        results.stream().filter(result -> !result.links().isEmpty()).forEach(result -> {
            ArrayNode links = all.addObject().putArray("_links");
            result.links().forEach(link -> {
                ObjectNode node = links.addObject().put("rel", link.rel()).put("target", link.target())
                        .put("field", link.field()).put("namespace", link.namespace());
                if (link.toNamespace() != null) {
                    node.put("toNamespace", link.toNamespace());
                }
                node.put("link", link.link()).put("expiresAt", link.expiresAt());
            });
        });
        results.stream().filter(result -> !result.truncated().isEmpty()).forEach(result -> {
            ArrayNode markers = all.addObject().putArray("_truncated");
            result.truncated().forEach(marker -> {
                ObjectNode node = markers.addObject().put("path", marker.path())
                        .put("reason", marker.reason().name());
                node.putObject("next").put("rel", marker.next().rel()).put("target", marker.next().target())
                        .put("field", marker.next().field()).put("link", marker.next().link())
                        .put("expiresAt", marker.next().expiresAt());
            });
        });
        return all;
    }

    private static void assertCheckedAsItLeaves(AtomicReference<Checked> last, ContextResponse response) {
        assertThat(last.get().tree()).isEqualTo(leaving(response));
        response.sources().values().forEach(result -> {
            result.links().forEach(link -> assertThat(last.get().emitted()).contains(link.link()));
            result.truncated().forEach(marker -> {
                assertThat(last.get().emitted()).contains(marker.next().link());
                assertThat(Instant.parse(marker.next().expiresAt()))
                        .isEqualTo(CollectionTruncationTest.NOW.plus(Duration.ofMinutes(30)));
            });
        });
        assertThat(last.get().emitted()).contains("Synthetic Person");
    }

    private static Rig chained() {
        return new Rig().source("scan-api", delivery(12), "parcel-ref").source("origin-api", delivery(1))
                .source("depot-api", new Depot("north"), "depot-ref");
    }

    private static String directLink(ContextResponse root, String target) {
        return root.sources().values().stream().flatMap(result -> result.links().stream())
                .filter(link -> link.target().equals(target)).findFirst().orElseThrow().link();
    }

    @Test
    void theFinalCheckIsGivenEverythingThatLeavesOnARootReadADirectFollowAndAPage() {
        Rig rig = chained();
        AtomicReference<Checked> last = recordingChecks(rig);

        ContextResponse root = rig.root();
        assertCheckedAsItLeaves(last, root);

        ContextResponse direct = rig.follow(directLink(root, "scan-api"));
        assertCheckedAsItLeaves(last, direct);
        assertThat(last.get().prohibited()).contains("PARCEL-KEY-1");

        ContextResponse page = rig.follow(next(only(direct)));
        assertThat(only(page).links()).isNotEmpty();
        assertThat(only(page).truncated()).isNotEmpty();
        assertCheckedAsItLeaves(last, page);
        assertThat(last.get().prohibited()).contains("PARCEL-KEY-1");
    }

    @Test
    void aFinalCheckRefusalOfAPageNamesTheDeclaredPath() {
        Rig rig = rig(12);
        String link = next(only(rig.root()));
        rig.validators.add((tree, prohibited, emitted, context) -> tree.isArray()
                ? ValidationResult.failed(List.of(new Violation("$[0].scans[0].code", "STUB", "TEST")))
                : ValidationResult.ok());

        assertThat(refusal(() -> rig.follow(link)).path()).contains("scans", "code");
    }

    // ---- what a page link seals ----

    private static CollectionPagePayload open(Rig rig, String token) {
        Instant end = Instant.parse("2030-01-01T00:00:00Z");
        LinkOpenResult opened = rig.codec().open(token, new LinkBinding(Rig.SCOPE, "investigator-1", end, end),
                Set.of(LinkRelation.COLLECTION_PAGE));
        return (CollectionPagePayload) ((LinkOpenResult.Opened) opened).payload();
    }

    @Test
    void aPageLinkSealsItsIssueTimeItsOwnIdAndThePageSizeItWasCutAt() {
        Rig rig = rig(12);
        String link = next(only(rig.root()));
        CollectionPagePayload payload = open(rig, link);

        assertThat(payload.issueTime()).isEqualTo(CollectionTruncationTest.NOW);
        assertThat(payload.pageRecords()).isEqualTo(5);
        assertThat(payload.linkId()).isNotEqualTo(open(rig, next(only(rig.root()))).linkId());
        rig.perRecords = 50; // a cap raised since does not widen the page
        assertThat(only(rig.follow(link)).page().kept()).isEqualTo(5);
    }

    @Test
    void aSealedPageLinkWithAMalformedNamespaceIsRefused() {
        Rig rig = rig(12);
        Instant end = Instant.parse("2030-01-01T00:00:00Z");
        SealResult sealed = rig.codec().sealDetailed(new CollectionPagePayload(new byte[8],
                        CollectionTruncationTest.NOW, "scan-api", "PARCEL", "a-key".getBytes(), "Not A Namespace",
                        "scans", 4, new byte[12], 5),
                new LinkBinding(Rig.SCOPE, "investigator-1", end, end));

        assertThat(refused(rig, ((SealResult.Issued) sealed).link().token()).audit())
                .isEqualTo("REFUSED:LINK_PAYLOAD_MISMATCH");
        assertThat(rig.requests).isEmpty();
    }

    // ---- the raw tree ----

    @Test
    void anUnreadableRawTreeRefusesTheSource() {
        Rig rig = rig(12).source("depot-api", new Depot("north"), "depot-ref");
        String link = next(rig.root().sources().get("scan-api"));
        rig.engine = delegate -> new ScrubbingEngine() {
            @Override
            public ScrubResult scrub(Object source, PrivacyContext context) {
                return delegate.scrub(source, context);
            }

            @Override
            public Optional<ChainableView> chainableView(String sourceName, Object record) {
                throw new IllegalStateException("no view");
            }
        };

        assertThat(rig.root().sources().get("scan-api").status()).isEqualTo("REFUSED");
        assertThat(rig.lastAudit().fieldDispositions())
                .containsEntry("scan-api:<refused>", "REFUSED:TOO_MANY_RECORDS");
        assertThat(refusal(() -> rig.follow(link)).code()).isEqualTo("RESPONSE_TOO_LARGE");
    }

    @Test
    void aRawArrayShorterThanTheScrubbedOneRefusesTheSource() {
        Rig rig = rig(12);
        rawTreeOf(rig, delivery(11));

        assertThat(refusal(rig::root).code()).isEqualTo("TOO_MANY_RECORDS");
    }

    @Test
    void aPageWhoseNextCannotBeSealedIsRefusedWithTheCodeOfItsCap() {
        Rig records = rig(12);
        AtomicReference<JsonNode> raw = rawTreeOf(records, delivery(12));
        String byRecords = next(only(records.root()));
        raw.set(SourceTree.of(delivery(13)));
        assertThat(refusal(() -> records.follow(byRecords)).code()).isEqualTo("TOO_MANY_RECORDS");

        Rig bytes = rig(100);
        bytes.perRecords = 200;
        bytes.perBytes = 3000;
        raw = rawTreeOf(bytes, delivery(100));
        String bySize = next(only(bytes.root()));
        raw.set(SourceTree.of(delivery(101)));
        assertThat(refusal(() -> bytes.follow(bySize)).code()).isEqualTo("RESPONSE_TOO_LARGE");
    }

    @Test
    void anyOtherValueOrFieldNameAheadOfTheBoundaryIsDrift() {
        Rig rig = rig(12);
        AtomicReference<JsonNode> raw = rawTreeOf(rig, delivery(12));
        raw.set(firstScan(raw.get(), scan -> {
            scan.put("count", 1).put("open", true).putPOJO("held", new byte[] {1});
            scan.put("blob", new byte[] {1});
        }));
        JsonNode before = raw.get();
        String link = next(only(rig.root()));
        List<Consumer<ObjectNode>> changes = List.of(
                scan -> scan.put("count", 2),
                scan -> scan.put("open", false),
                scan -> scan.putPOJO("held", new byte[] {2}),
                scan -> scan.put("blob", new byte[] {2}),
                scan -> scan.set("counu", scan.remove("count"))); // the same place in the sorted order

        for (Consumer<ObjectNode> change : changes) {
            raw.set(firstScan(before, change));
            assertDrift(rig, link);
        }
        raw.set(before);
        assertThat(only(rig.follow(link)).status()).isEqualTo("ANSWERED");
    }

    @Test
    void anArrayPathThatNamesTwoRawArraysRefusesTheSource() {
        Rig rig = marked();
        AtomicReference<JsonNode> raw = rawTreeOf(rig, oneScan(list("m0", "m1", "m2", "m3", "m4", "m5")));
        ObjectNode twice = (ObjectNode) raw.get().deepCopy();
        twice.set("scans[0]", raw.get().get("scans").get(0).deepCopy());
        raw.set(twice);

        assertThat(refusal(rig::root).code()).isEqualTo("TOO_MANY_RECORDS");
    }

    @Test
    void aRawTreeThatDiffersOutsideTheCutArraysStillAnswers() {
        Delivery read = with(delivery(12), 0, "code-0");
        List<Scan> scans = new ArrayList<>(read.scans());
        scans.set(0, scan(0, 2));
        Rig rig = new Rig().source("scan-api", of(scans));
        rig.perRecords = 7;
        scans.set(0, scan(0, 1));
        AtomicReference<JsonNode> raw = rawTreeOf(rig, of(scans));
        ((ObjectNode) raw.get()).putArray("extra").addObject();

        assertThat(only(rig.root()).status()).isEqualTo("ANSWERED");
    }

    // ---- the boundary at the ends ----

    @Test
    void aCollectionEmptiedBeforeItsPageIsDrift() {
        Rig top = rig(12);
        String link = next(only(top.root()));
        top.data.put("scan-api", delivery(0));
        assertDrift(top, link);

        Rig nested = new Rig().source("scan-api", of(List.of(scan(0, 6), scan(1, 6))));
        nested.perRecords = 3;
        String atZero = linkAfter(only(nested.root()), "scans[0].marks", 0);
        nested.data.put("scan-api", of(List.of(scan(0, 0), scan(1, 6))));
        assertDrift(nested, atZero);
    }

    @Test
    void aCollectionThatNowEndsAtTheOffsetAnswersAnEmptyLastPage() {
        Rig rig = rig(12);
        String link = next(only(rig.root()));
        rig.data.put("scan-api", delivery(4));

        SourceResult page = only(rig.follow(link));

        assertThat(page.page()).isEqualTo(new PageInfo("scans", 4, 0, true));
        assertThat(codes(page.entity())).isEmpty();
    }

    @Test
    void aPageWhoseScrubbedRecordNoLongerHasTheArrayIsDrift() {
        Rig rig = rig(12);
        rawTreeOf(rig, delivery(12));
        String link = next(only(rig.root()));
        rig.data.put("scan-api", delivery(0));

        assertDrift(rig, link);
    }

    @Test
    void aPageThatStartsAtTheFirstRecordOfARecordThatIsGoneAnswersNoData() {
        Rig rig = rig(12);
        rig.perRecords = 1;
        String link = linkAfter(only(rig.root()), "scans", 0);

        rig.refs = refs -> List.of();
        assertThat(only(rig.follow(link)).status()).isEqualTo("NO_DATA");

        rig.refs = UnaryOperator.identity();
        rig.data.remove("scan-api");
        assertThat(only(rig.follow(link)).status()).isEqualTo("NO_DATA");
    }

    // ---- refusals by size ----

    @Test
    void aSizeRefusalAtExactlyTheRecordCapSaysTooLarge() {
        String longCode = "x".repeat(400);
        Rig rig = new Rig().source("scan-api", with(with(with(with(delivery(4), 0, longCode), 1, longCode),
                2, longCode), 3, longCode));
        rig.perBytes = 1500;
        rig.scopeEndKnown = false;

        assertThat(refusal(rig::root).code()).isEqualTo("RESPONSE_TOO_LARGE");
    }

    @Test
    void anOverLargeArrayTheCutterCannotCutIsRefusedWithItsCode() {
        List<Scan> scans = new ArrayList<>(delivery(8).scans());
        scans.add(null);
        Rig rig = new Rig().source("scan-api", new Delivery("PARCEL-KEY-1", "a delivery", scans));

        assertThat(refusal(rig::root).code()).isEqualTo("TOO_MANY_RECORDS");
    }

    @Test
    void aPageWhoseFirstRecordCannotBeCutIsRefusedTooLarge() {
        Rig rig = new Rig().source("scan-api", with(delivery(12), 4, "x".repeat(5000)));
        rig.perBytes = 4000;
        String link = linkAfter(only(rig.root()), "scans", 4);

        assertThat(refusal(() -> rig.follow(link)).code()).isEqualTo("RESPONSE_TOO_LARGE");
    }

    @Test
    void aSourceThatCannotBeContinuedIsKeptUpToItsCapsAndRefusedPastThem() {
        ObjectNode entity = (ObjectNode) SourceTree.of(delivery(3));
        int records = (int) ResponseSize.records(entity);
        int bytes = (int) ResponseSize.tree(entity);

        assertThat(CollectionPages.limit(entity, records, bytes).refusal()).isNull();
        assertThat(CollectionPages.limit(entity, records - 1, bytes).refusal()).isEqualTo("TOO_MANY_RECORDS");
        assertThat(CollectionPages.limit(entity, records, bytes - 1).refusal()).isEqualTo("RESPONSE_TOO_LARGE");
    }

    @Test
    void theRoomKeptForANextIsThatOfTheLongestLink() {
        Rig rig = rig(100);
        rig.perRecords = 200;
        rig.perBytes = 3000;

        SourceResult first = only(rig.root());

        assertThat(ResponseSize.tree(first.entity())).isLessThanOrEqualTo(3000 - 768);
    }

    // ---- which arrays may be shown ----

    @Test
    void anArrayAtAPathTheEngineDidNotDeclareIsNotCut() {
        Rig rig = rig(12);
        rig.engine = delegate -> (source, context) -> {
            ScrubResult result = delegate.scrub(source, context);
            return new ScrubResult(result.tree(), result.emitted());
        };

        assertThat(refusal(rig::root).code()).isEqualTo("RESPONSE_TOO_LARGE");
    }

    @Test
    void everyNameOnANestedArraysPathMustBeShowable() {
        for (String name : List.of("scans", "marks")) {
            Rig rig = marked();
            rig.validators.add((tree, prohibited, emitted, context) ->
                    tree.toString().equals("{\"field\":\"" + name + "\"}")
                            ? ValidationResult.failed(List.of(new Violation("$", "STUB", "TEST")))
                            : ValidationResult.ok());

            assertThat(refusal(rig::root).code()).as(name).isEqualTo("RESPONSE_TOO_LARGE");
        }
    }

    // ---- links of records inside plain objects and nested arrays ----

    @LlmExposedModel
    public record Inner(@NonSensitive(reason = "test") List<Scan> scans) {
    }

    @LlmExposedModel
    public record Outer(@NonSensitive(reason = "test") Inner inner) {
    }

    @LlmExposedModel
    public record Pier(@InternalIdentifier String id, @NonSensitive(reason = "test") Outer outer) {
    }

    @LlmExposedModel
    public record Fleet(@InternalIdentifier String id, @NonSensitive(reason = "test") List<Inner> teams) {
    }

    /** The {@code depot} path of every scan the entity holds; the value itself is never shown. */
    private static List<String> depots(JsonNode node, String at) {
        List<String> paths = new ArrayList<>();
        for (var field : node.properties()) {
            String path = at.isEmpty() ? field.getKey() : at + "." + field.getKey();
            JsonNode value = field.getValue();
            for (int i = 0; value.isArray() && i < value.size(); i++) {
                if (field.getKey().equals("scans")) {
                    paths.add(path + "[" + i + "].depot");
                }
                paths.addAll(depots(value.get(i), path + "[" + i + "]"));
            }
            if (value.isObject()) {
                paths.addAll(depots(value, path));
            }
        }
        return paths;
    }

    private static void assertEveryPageLinksExactlyItsOwnRecords(Object record, int scans) {
        Rig rig = new Rig().source("pier-api", record).source("depot-api", new Depot("north"), "depot-ref");

        List<SourceResult> pages = walk(rig, rig.root().sources().get("pier-api"));

        assertThat(pages).hasSizeGreaterThan(1);
        pages.forEach(page -> assertThat(page.links()).extracting(IssuedLink::field)
                .containsExactlyInAnyOrderElementsOf(depots(page.entity(), "")));
        assertThat(pages.stream().mapToInt(page -> page.links().size()).sum()).isEqualTo(scans);
    }

    @Test
    void anArrayInsidePlainObjectsIsPagedWithTheLinksOfItsOwnRecords() {
        assertEveryPageLinksExactlyItsOwnRecords(new Pier("PIER-KEY-1", new Outer(new Inner(delivery(12).scans()))),
                12);
    }

    @Test
    void nestedArraysArePagedWithTheLinksOfTheirOwnRecords() {
        assertEveryPageLinksExactlyItsOwnRecords(new Fleet("FLEET-KEY-1",
                List.of(new Inner(delivery(9).scans()), new Inner(delivery(9).scans()))), 18);
    }

    @Test
    void aRecordReturnedAloneAndCutOnAPageLinksOnlyWhatItKeeps() {
        Inner one = new Inner(delivery(1).scans());

        assertEveryPageLinksExactlyItsOwnRecords(new Fleet("FLEET-KEY-1",
                List.of(one, one, one, one, new Inner(delivery(9).scans()))), 13);
    }

    @Test
    void aPageWhoseNextCannotBeSealedForWantOfTheCurrentKeyIsRefused() {
        Rig rig = rig(12);
        String link = next(only(rig.root()));
        rig.loseTheCurrentLinkKey();

        assertThat(refusal(() -> rig.follow(link)).code()).isEqualTo("TOO_MANY_RECORDS");
    }

    @Test
    void aLinkThatCannotBeSealedIsCountedAsOmittedOnACutReadAndOnAPage() {
        List<Scan> scans = new ArrayList<>(delivery(12).scans());
        for (int i : new int[] {1, 5}) {
            scans.set(i, new Scan("D".repeat(900), "code-" + i, "Courier Secretname" + i, List.of()));
        }
        Rig rig = new Rig().source("scan-api", of(scans)).source("depot-api", new Depot("north"), "depot-ref");
        AtomicInteger omitted = new AtomicInteger();
        rig.metrics = new PrivacyMetrics() {
            @Override
            public void increment(Metric metric) {
                if (metric == Metric.LINKS_OMITTED) {
                    omitted.incrementAndGet();
                }
            }

            @Override
            public void increment(Metric metric, String sourceName) {
            }

            @Override
            public void record(Metric metric, String sourceName, Duration duration) {
            }
        };

        SourceResult first = rig.root().sources().get("scan-api");
        assertThat(first.truncated()).isNotEmpty();
        assertThat(first.linksOmitted()).isEqualTo(1);
        omitted.set(0);

        assertThat(only(rig.follow(next(first))).linksOmitted()).isEqualTo(1);
        assertThat(omitted.get()).isEqualTo(1);
    }

    // ---- the read a page repeats ----

    @Test
    void aRootPageReadAsksTheSourceForTheKeyTheResolverGivesItNow() {
        Rig rig = rig(12);
        String link = next(only(rig.root()));
        rig.requests.clear();
        rig.refs = refs -> List.of(new IdentityResolver.SourceRef("scan-api", "OWN-KEY"),
                new IdentityResolver.SourceRef("other-api", "OTHER-KEY"));
        ExternalCorrelationId external = CorrelationIdPolicy.opaque("ext-[0-9]{1,8}").validate("ext-42")
                .orElseThrow();

        rig.orchestrator().follow(new FollowRequest(link, "follow", "", "", Set.of(), Optional.of(external)),
                rig.context(), rig.caller());

        assertThat(rig.requests).singleElement().satisfies(request -> {
            assertThat(request.subjectId()).isEqualTo("OWN-KEY");
            assertThat(request.context().externalCorrelationId()).contains(external);
        });
    }

    @Test
    void thePageOfAPageOfAChainedReadKeepsItsNamespaceAndCorrelationId() {
        Rig rig = chained();
        String second = next(only(rig.follow(next(only(rig.follow(directLink(rig.root(), "scan-api")))))));
        rig.requests.clear();
        rig.expanded.clear();
        ExternalCorrelationId external = CorrelationIdPolicy.opaque("ext-[0-9]{1,8}").validate("ext-42")
                .orElseThrow();

        rig.orchestrator().follow(new FollowRequest(second, "follow", "", "", Set.of(), Optional.of(external)),
                rig.context(), rig.caller());

        assertThat(rig.expanded).isEmpty();
        assertThat(rig.requests).singleElement().satisfies(request -> {
            assertThat(request.keyNamespace()).contains(new KeyNamespace("parcel-ref"));
            assertThat(request.context().externalCorrelationId()).contains(external);
        });
    }

    @Test
    void pageLinksFollowWhereSourceNamesAreAliased() {
        Rig rig = chained();
        rig.scope = "SCOPE-ALIASED";
        ContextResponse root = rig.root();
        Map.Entry<String, SourceResult> cut = root.sources().entrySet().stream()
                .filter(entry -> !entry.getValue().truncated().isEmpty()).findFirst().orElseThrow();
        assertThat(cut.getKey()).isNotEqualTo("scan-api");

        assertThat(walk(rig, cut.getValue())).hasSizeGreaterThan(2);
        assertThat(walk(rig, only(rig.follow(directLink(root, cut.getKey()))))).hasSizeGreaterThan(2);
    }

    @Test
    void aNodeThatIssuesNoLinkAnswersADirectLinkInFullAndRefusesAPageLink() {
        Rig rig = chained();
        ContextResponse root = rig.root();
        String direct = directLink(root, "scan-api");
        String page = next(root.sources().get("scan-api"));
        rig.issuing = false;

        SourceResult followed = only(rig.follow(direct));
        rig.requests.clear();

        assertThat(codes(followed.entity())).hasSize(12);
        assertThat(followed.truncated()).isEmpty();
        assertUndeclared(rig, page);
    }

    @Test
    void aPageLinkForANamespaceOnlyAnotherSourceStillDeclaresIsRefused() {
        Rig rig = new Rig().source("scan-api", delivery(12), "parcel-ref").source("origin-api", delivery(1));
        String link = chainedPageLink(rig);

        rig.redeclare("scan-api").source("other-api", new Depot("north"), "parcel-ref");

        assertUndeclared(rig, link);
    }

    @Test
    void aDirectFollowLinksOnlyTheRecordsItKeeps() {
        Rig rig = chained();

        SourceResult direct = only(rig.follow(directLink(rig.root(), "scan-api")));

        assertThat(direct.links()).extracting(IssuedLink::field)
                .containsExactlyElementsOf(depots(direct.entity(), ""));
    }
}
