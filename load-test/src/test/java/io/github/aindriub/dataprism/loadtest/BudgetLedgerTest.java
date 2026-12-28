package io.github.aindriub.dataprism.loadtest;

import org.junit.jupiter.api.DynamicTest;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestFactory;

import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;

class BudgetLedgerTest {

    private static final String REFUSAL = "SCOPE_READ_BUDGET";

    private static Scenario harness(int sources, int budget) {
        return new Scenario("t", sources, null, new Scenario.Load(1, 1, 0, 0, 0, 30, 0),
                new Scenario.Limits(sources, null, null, null, null, budget), 1, 0, null);
    }

    private static Scenario target(Integer budget) {
        return target(budget, null);
    }

    private static Scenario target(Integer budget, Integer total) {
        return new Scenario("t", 0, null, new Scenario.Load(1, 1, 0, 0, 0, 30, 0), null, 1, 0, null, null,
                new Scenario.Target("http://127.0.0.1:1", "http://127.0.0.1:2/token", null, null, 0, 0, budget,
                        total));
    }

    private static CallOutcome answered(int sources) {
        Map<String, String> statuses = new java.util.HashMap<>();
        for (int i = 0; i < sources; i++) {
            statuses.put("s" + i, "ANSWERED");
        }
        return CallOutcome.completed(1, statuses);
    }

    /** One call that the sources serve, then answered. */
    private static void read(BudgetLedger ledger, int scope, String subject, int sources) {
        BudgetLedger.Call call = ledger.started(scope, "entityContext", subject, BudgetLedger.FULL);
        for (int i = 0; i < sources; i++) {
            ledger.served(subject);
        }
        call.finished(answered(sources));
    }

    private static void refused(BudgetLedger ledger, int scope, String subject) {
        ledger.started(scope, "entityContext", subject, BudgetLedger.FULL)
                .finished(CallOutcome.refused(1, REFUSAL));
    }

    @Test
    void aRefusalExactlyWhenTheNextCallWouldPassTheBudgetIsNeitherEarlyNorLate() {
        BudgetLedger ledger = BudgetLedger.forScenario(harness(4, 10));
        read(ledger, 1, "a", 4);
        read(ledger, 1, "a", 4);
        refused(ledger, 1, "a");

        BudgetLedger.Report report = ledger.report();

        assertThat(report.readsFrom()).isEqualTo("synthetic sources");
        assertThat(report.scopeReadBudget()).isEqualTo(10);
        assertThat(report.mostReadsOneSubjectInOneScope()).isEqualTo(8);
        assertThat(report.refusedTooEarly().subjects()).isEmpty();
        assertThat(report.refusedTooLate().subjects()).isEmpty();
    }

    @Test
    void aRefusalWithRoomForTheCallIsEarlyEvenWhenLaterSmallerCallsFillTheBudget() {
        BudgetLedger ledger = BudgetLedger.forScenario(harness(4, 12));
        read(ledger, 1, "a", 4);
        refused(ledger, 1, "a");
        read(ledger, 1, "a", 4);
        read(ledger, 1, "a", 3);

        assertThat(ledger.report().refusedTooEarly().subjects()).containsExactly("scope-1/a");
    }

    @Test
    void readsPastTheBudgetAreLate() {
        BudgetLedger ledger = BudgetLedger.forScenario(harness(4, 6));
        read(ledger, 1, "a", 4);
        read(ledger, 1, "a", 4);

        assertThat(ledger.report().refusedTooLate().subjects()).containsExactly("scope-1/a");
    }

    @Test
    void eachScopeHasItsOwnCount() {
        BudgetLedger ledger = BudgetLedger.forScenario(harness(4, 6));
        read(ledger, 1, "a", 4);
        read(ledger, 2, "a", 4);

        BudgetLedger.Report report = ledger.report();

        assertThat(report.mostReadsOneSubjectInOneScope()).isEqualTo(4);
        assertThat(report.refusedTooLate().subjects()).isEmpty();
    }

    @Test
    void aRefusalTheScopeTotalExplainsIsNotEarly() {
        Scenario scenario = new Scenario("t", 4, null, new Scenario.Load(1, 1, 0, 0, 0, 30, 0),
                new Scenario.Limits(4, null, null, null, null, 100, 6), 1, 0, null);
        BudgetLedger ledger = BudgetLedger.forScenario(scenario);
        read(ledger, 1, "a", 4);
        refused(ledger, 1, "b");

        assertThat(ledger.report().refusedTooEarly().subjects()).isEmpty();
    }

    @Test
    void aRefusalWhileAnotherCallForTheSubjectIsInFlightIsJudgedOnWhatWasReadInTheEnd() {
        BudgetLedger ledger = BudgetLedger.forScenario(harness(4, 6));
        BudgetLedger.Call first = ledger.started(1, "entityContext", "a", BudgetLedger.FULL);
        refused(ledger, 1, "a");
        for (int i = 0; i < 4; i++) {
            ledger.served("a");
        }
        first.finished(answered(4));

        assertThat(ledger.report().refusedTooEarly().subjects()).isEmpty();
    }

    @Test
    void aReadServedAfterARotationCountsInTheScopeOfItsCall() {
        BudgetLedger ledger = BudgetLedger.forScenario(harness(1, 1));
        BudgetLedger.Call old = ledger.started(1, "entityContext", "a", BudgetLedger.FULL);
        ledger.started(2, "entityContext", "b", BudgetLedger.FULL);
        ledger.served("a");
        old.finished(answered(1));
        read(ledger, 2, "a", 1);

        assertThat(ledger.report().refusedTooLate().subjects()).isEmpty();
    }

    @Test
    void aTargetsReadsComeFromTheAnsweredCalls() {
        BudgetLedger ledger = BudgetLedger.forScenario(target(3));
        ledger.started(1, "entityContext", "1001", BudgetLedger.FULL).finished(answered(2));
        ledger.started(1, "entityContext", "1001", BudgetLedger.FULL).finished(answered(2));

        BudgetLedger.Report report = ledger.report();

        assertThat(report.readsFrom()).isEqualTo("answered calls");
        assertThat(report.mostReadsOneSubjectInOneScope()).isEqualTo(4);
        assertThat(report.refusedTooLate().subjects()).containsExactly("scope-1/1001");
    }

    @Test
    void aTargetWithNoStatedBudgetJudgesNobody() {
        BudgetLedger ledger = BudgetLedger.forScenario(target(null));
        refused(ledger, 1, "1001");

        BudgetLedger.Report report = ledger.report();

        assertThat(report.scopeReadBudget()).isNull();
        assertThat(report.refusedTooEarly()).isNull();
        assertThat(report.refusedTooLate()).isNull();
        assertThat(report.tooLateNotJudged()).isNull();
        assertThat(report.scopesRefusedTooLate()).isNull();
        assertThat(report.scopesTooLateNotJudged()).isNull();
        assertThat(report.budgetRefusalsNotJudged()).isEqualTo(1);
    }

    @Test
    void readsPastTheScopeTotalAreLateEvenWhenEverySubjectHasRoom() {
        BudgetLedger ledger = of(100, 8);
        for (String subject : List.of("a", "b", "c", "d", "e")) {
            read(ledger, 1, subject, 4);
        }

        BudgetLedger.Report report = ledger.report();

        assertThat(report.mostReadsOneScope()).isEqualTo(20);
        assertThat(report.scopesRefusedTooLate().subjects()).containsExactly("scope-1");
        assertThat(report.scopesTooLateNotJudged().subjects()).isEmpty();
        assertThat(report.refusedTooLate().subjects()).isEmpty();
    }

    @Test
    void eachScopeHasItsOwnTotalAndReachingItIsNotLate() {
        BudgetLedger ledger = of(100, 8);
        read(ledger, 1, "a", 4);
        read(ledger, 1, "b", 4);
        read(ledger, 2, "a", 4);
        refused(ledger, 1, "c");

        BudgetLedger.Report report = ledger.report();

        assertThat(report.mostReadsOneScope()).isEqualTo(8);
        assertThat(report.scopesRefusedTooLate().subjects()).isEmpty();
        assertThat(report.scopesTooLateNotJudged().subjects()).isEmpty();
        assertThat(report.refusedTooEarly().subjects()).isEmpty();
        assertThat(report.budgetRefusalsNotJudged()).isZero();
    }

    @Test
    void aTotalThatReadsOfAnotherScopeCouldHavePassedIsNotJudged() {
        BudgetLedger ledger = of(100, 4);
        read(ledger, 1, "a", 4);
        BudgetLedger.Call old = start(ledger, 1, "entityContext", "b");
        BudgetLedger.Call fresh = start(ledger, 2, "entityContext", "b");
        served(ledger, "b", 4);
        old.finished(CallOutcome.refused(1, "OVERSIGHT_UNAVAILABLE"));
        fresh.finished(answered(4));

        BudgetLedger.Report report = ledger.report();

        assertThat(report.scopesRefusedTooLate().subjects()).isEmpty();
        assertThat(report.scopesTooLateNotJudged().subjects()).containsExactly("scope-1");
    }

    @Test
    void aTargetWhoseMixFollowsIsNotJudgedAndSaysWhy() {
        for (Scenario.Mix mix : List.of(new Scenario.Mix(1, 0, 0, 0, 1, 0), new Scenario.Mix(1, 0, 0, 0, 0, 0, 1))) {
            BudgetLedger ledger = BudgetLedger.forScenario(new Scenario("t", 0, null,
                    new Scenario.Load(1, 1, 0, 0, 0, 30, 0), null, 1, 0, null, mix,
                    new Scenario.Target("http://127.0.0.1:1", "http://127.0.0.1:2/token", null, null, 0, 0, 3, 4)));
            targetRead(ledger, 3);
            start(ledger, 1, "follow", "1001").finished(answered(1));
            refused(ledger, 1, "1001");

            BudgetLedger.Report report = ledger.report();

            assertThat(report.notJudged()).contains("follow");
            assertThat(report.refusedTooEarly()).isNull();
            assertThat(report.refusedTooLate()).isNull();
            assertThat(report.scopesRefusedTooLate()).isNull();
            assertThat(report.tooLateNotJudged()).isNull();
            assertThat(report.scopesTooLateNotJudged()).isNull();
            assertThat(report.budgetRefusalsNotJudged()).isEqualTo(1);
            assertThat(report.mostReadsOneScope()).isEqualTo(4);
        }
    }

    @Test
    void aReportedResolverCallIsAChargeHoweverTheFollowEnds() {
        BudgetLedger ledger = of(4, 4);
        read(ledger, 1, "a", 4);
        BudgetLedger.Call call = start(ledger, 1, "followTranslated", "a");
        ledger.resolved("a");
        call.finished(CallOutcome.refused(1, "TOO_MANY_RECORDS"));

        BudgetLedger.Report report = ledger.report();

        assertThat(report.refusedTooLate().subjects()).containsExactly("scope-1/a");
        assertThat(report.scopesRefusedTooLate().subjects()).containsExactly("scope-1");
        assertThat(report.resolverCalls()).isEqualTo(1);
        assertThat(report.mostReadsOneScope()).isEqualTo(4);
    }

    @Test
    void aFullScopeWithARefusedTranslatedFollowIsJudged() {
        BudgetLedger ledger = of(100, 8);
        read(ledger, 1, "a", 4);
        read(ledger, 1, "b", 4);
        refusedAs(ledger, "followTranslated", "a");

        BudgetLedger.Report report = ledger.report();

        assertThat(report.scopesRefusedTooLate().subjects()).isEmpty();
        assertThat(report.scopesTooLateNotJudged().subjects()).isEmpty();
        assertThat(report.budgetRefusalsNotJudged()).isZero();
    }

    @Test
    void aTargetsUnansweredCallMayHavePassedTheScopeTotal() {
        BudgetLedger ledger = BudgetLedger.forScenario(target(100, 2));
        targetRead(ledger, 1);
        targetRead(ledger, 1);
        start(ledger, 1, "entityContext", "1002").finished(CallOutcome.timeout("t", 1));

        BudgetLedger.Report report = ledger.report();

        assertThat(report.scopesRefusedTooLate().subjects()).isEmpty();
        assertThat(report.scopesTooLateNotJudged().subjects()).containsExactly("scope-1");
    }

    @Test
    void aSourceThatMayHaveBeenBusyIsNotCountedOnToCharge() {
        BudgetLedger ledger = of(6);
        BudgetLedger.Call call = start(ledger, 1, "entityContext", "a");
        served(ledger, "a", 4);
        call.finished(CallOutcome.completed(1, Map.of("s0", "ANSWERED", "s1", "ANSWERED",
                "s2", "TIMED_OUT", "s3", "TIMED_OUT")));
        refused(ledger, 1, "a");

        BudgetLedger.Report report = ledger.report();

        assertThat(report.refusedTooEarly().subjects()).isEmpty();
        assertThat(report.budgetRefusalsNotJudged()).isEqualTo(1);
    }

    @Test
    void theSourcesNeverSeenToMissAreStillCountedOnAfterACircuitOpened() {
        BudgetLedger ledger = of(5);
        BudgetLedger.Call call = start(ledger, 1, "entityContext", "a");
        served(ledger, "a", 3);
        call.finished(CallOutcome.completed(1, Map.of("s0", "ANSWERED", "s1", "ANSWERED",
                "s2", "ANSWERED", "s3", "CIRCUIT_OPEN")));
        refused(ledger, 1, "a");

        assertThat(ledger.report().budgetRefusalsNotJudged()).isZero();
    }

    @Test
    void aTargetsBusySourceIsNotCountedOnEither() {
        BudgetLedger ledger = BudgetLedger.forScenario(target(6));
        targetRead(ledger, 4);
        start(ledger, 1, "entityContext", "1002").finished(CallOutcome.completed(1,
                Map.of("s0", "ANSWERED", "s1", "ANSWERED", "s2", "TIMED_OUT", "s3", "FAILED")));
        refused(ledger, 1, "1001");

        assertThat(ledger.report().budgetRefusalsNotJudged()).isEqualTo(1);
    }

    /** One row of the table: what happens to a ledger, and the verdicts that must come out. */
    private record Row(String name, BudgetLedger ledger, Consumer<BudgetLedger> steps, List<String> early,
                       List<String> late, long refusalsNotJudged, List<String> lateNotJudged) { }

    private static final List<String> NONE = List.of();
    private static final List<String> A = List.of("scope-1/a");

    private static BudgetLedger of(int budget) {
        return BudgetLedger.forScenario(harness(4, budget));
    }

    private static BudgetLedger of(int budget, int total) {
        return BudgetLedger.forScenario(new Scenario("t", 4, null, new Scenario.Load(1, 1, 0, 0, 0, 30, 0),
                new Scenario.Limits(4, null, null, null, null, budget, total), 1, 0, null));
    }

    private static BudgetLedger.Call start(BudgetLedger ledger, int scope, String operation, String subject) {
        int reads = operation.startsWith("follow") ? 1 : BudgetLedger.FULL;
        return ledger.started(scope, operation, subject, reads);
    }

    private static void served(BudgetLedger ledger, String subject, int reads) {
        for (int i = 0; i < reads; i++) {
            ledger.served(subject);
        }
    }

    private static void refusedAs(BudgetLedger ledger, String operation, String subject) {
        start(ledger, 1, operation, subject).finished(CallOutcome.refused(1, REFUSAL));
    }

    private static void targetRead(BudgetLedger ledger, int sources) {
        start(ledger, 1, "entityContext", "1001").finished(answered(sources));
    }

    private static List<Row> rows() {
        return List.of(
                new Row("refused exactly at the budget", of(10), l -> {
                    read(l, 1, "a", 4);
                    read(l, 1, "a", 4);
                    refused(l, 1, "a");
                }, NONE, NONE, 0, NONE),
                new Row("the scope total is judged as it stood at the refusal", of(100, 8), l -> {
                    read(l, 1, "a", 4);
                    refused(l, 1, "b");
                    read(l, 1, "c", 4);
                }, List.of("scope-1/b"), NONE, 0, NONE),
                new Row("a refused translated follow leaves the resolver charge it reported", of(100, 5), l -> {
                    read(l, 1, "a", 4);
                    BudgetLedger.Call call = start(l, 1, "followTranslated", "a");
                    l.resolved("a");
                    call.finished(CallOutcome.refused(1, REFUSAL));
                    refusedAs(l, "follow", "a");
                }, NONE, NONE, 0, NONE),
                new Row("a translated follow with room for both charges is early", of(100), l -> {
                    refusedAs(l, "followTranslated", "a");
                }, A, NONE, 0, NONE),
                new Row("a direct follow at the budget", of(4), l -> {
                    read(l, 1, "a", 4);
                    refusedAs(l, "follow", "a");
                }, NONE, NONE, 0, NONE),
                new Row("a direct follow with room", of(10), l -> {
                    read(l, 1, "a", 4);
                    refusedAs(l, "follow", "a");
                }, A, NONE, 0, NONE),
                new Row("an answered resolver call passes the budget", of(4), l -> {
                    read(l, 1, "a", 4);
                    BudgetLedger.Call call = start(l, 1, "followTranslated", "a");
                    l.resolved("a");
                    served(l, "ref-a", 1);
                    call.finished(answered(1));
                }, NONE, A, 0, NONE),
                new Row("reads at a rotation that two scopes could have made are judged in neither", of(4), l -> {
                    read(l, 1, "a", 4);
                    BudgetLedger.Call old = start(l, 1, "entityContext", "a");
                    BudgetLedger.Call fresh = start(l, 2, "entityContext", "a");
                    served(l, "a", 4);
                    old.finished(CallOutcome.refused(1, REFUSAL));
                    fresh.finished(answered(4));
                }, NONE, NONE, 0, A),
                new Row("reads past the budget behind an overlap are not passed as fine", of(4), l -> {
                    BudgetLedger.Call old = start(l, 1, "entityContext", "a");
                    BudgetLedger.Call fresh = start(l, 2, "entityContext", "a");
                    served(l, "a", 4);
                    old.finished(CallOutcome.refused(1, "OVERSIGHT_UNAVAILABLE"));
                    fresh.finished(answered(4));
                    read(l, 2, "a", 4);
                }, NONE, NONE, 0, List.of("scope-2/a")),
                new Row("a call in flight could have filled the budget", of(6), l -> {
                    BudgetLedger.Call first = start(l, 1, "entityContext", "a");
                    refused(l, 1, "a");
                    served(l, "a", 4);
                    first.finished(answered(4));
                }, NONE, NONE, 1, NONE),
                new Row("a call in flight could not have filled the budget", of(100), l -> {
                    start(l, 1, "entityContext", "a");
                    refused(l, 1, "a");
                }, A, NONE, 0, NONE),
                new Row("an unanswered call may have been charged", of(6), l -> {
                    start(l, 1, "entityContext", "a").finished(CallOutcome.timeout("t", 1));
                    refused(l, 1, "a");
                }, NONE, NONE, 1, NONE),
                new Row("a later refusal for no data was still charged", of(6), l -> {
                    BudgetLedger.Call call = start(l, 1, "entityContext", "a");
                    served(l, "a", 4);
                    call.finished(CallOutcome.refused(1, "NO_SOURCE_DATA"));
                    refused(l, 1, "a");
                }, NONE, NONE, 1, NONE),
                new Row("a call that returned no data may have opened circuits", of(6), l -> {
                    read(l, 1, "a", 4);
                    refusedWith(l, "NO_SOURCE_DATA");
                    refused(l, 1, "a");
                }, NONE, NONE, 1, NONE),
                new Row("a call never answered may have opened circuits", of(6), l -> {
                    read(l, 1, "a", 4);
                    start(l, 1, "entityContext", "b").finished(CallOutcome.timeout("t", 1));
                    refused(l, 1, "a");
                }, NONE, NONE, 1, NONE),
                new Row("a resolver charge whose call was not made still counts", of(5), l -> {
                    read(l, 1, "a", 4);
                    start(l, 1, "followTranslated", "a")
                            .finished(CallOutcome.completed(1, Map.of("s0", "RESOLVER_FAILED")));
                    refusedAs(l, "follow", "a");
                }, NONE, NONE, 1, NONE),
                new Row("an open circuit makes the cost of a call unknown", of(5), l -> {
                    BudgetLedger.Call call = start(l, 1, "entityContext", "a");
                    served(l, "a", 2);
                    call.finished(CallOutcome.completed(1, Map.of("s0", "ANSWERED", "s1", "ANSWERED",
                            "s2", "CIRCUIT_OPEN", "s3", "CIRCUIT_OPEN")));
                    refused(l, 1, "a");
                }, NONE, NONE, 1, NONE),
                new Row("a target's refusal after a call that returned no data", BudgetLedger.forScenario(target(3)),
                        l -> {
                            refusedWith(l, "NO_SOURCE_DATA");
                            targetRead(l, 1);
                            targetRead(l, 1);
                            refused(l, 1, "1001");
                        }, NONE, NONE, 1, NONE),
                new Row("a target's refusal at the budget", BudgetLedger.forScenario(target(3)), l -> {
                    targetRead(l, 1);
                    targetRead(l, 1);
                    targetRead(l, 1);
                    refused(l, 1, "1001");
                }, NONE, NONE, 0, NONE),
                new Row("a target's refusal with room", BudgetLedger.forScenario(target(10)), l -> {
                    targetRead(l, 1);
                    refused(l, 1, "1001");
                }, List.of("scope-1/1001"), NONE, 0, NONE),
                new Row("a target whose source count was never seen", BudgetLedger.forScenario(target(10)),
                        l -> refused(l, 1, "1001"), NONE, NONE, 1, NONE),
                new Row("a target's unanswered call may be past the budget", BudgetLedger.forScenario(target(2)), l -> {
                    targetRead(l, 1);
                    targetRead(l, 1);
                    start(l, 1, "entityContext", "1001").finished(CallOutcome.timeout("t", 1));
                }, NONE, NONE, 0, List.of("scope-1/1001")));
    }

    private static void refusedWith(BudgetLedger ledger, String code) {
        start(ledger, 1, "entityContext", "1001").finished(CallOutcome.refused(1, code));
    }

    @TestFactory
    Stream<DynamicTest> outcomesAndOverlaps() {
        return rows().stream().map(row -> DynamicTest.dynamicTest(row.name(), () -> {
            row.steps().accept(row.ledger());

            BudgetLedger.Report report = row.ledger().report();

            assertThat(report.refusedTooEarly().subjects()).as("early").isEqualTo(row.early());
            assertThat(report.refusedTooLate().subjects()).as("late").isEqualTo(row.late());
            assertThat(report.budgetRefusalsNotJudged()).as("refusals not judged").isEqualTo(row.refusalsNotJudged());
            assertThat(report.tooLateNotJudged().subjects()).as("late not judged").isEqualTo(row.lateNotJudged());
        }));
    }
}
