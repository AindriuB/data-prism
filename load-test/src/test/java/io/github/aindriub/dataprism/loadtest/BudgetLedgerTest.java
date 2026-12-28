package io.github.aindriub.dataprism.loadtest;

import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class BudgetLedgerTest {

    private static final String REFUSAL = "SCOPE_READ_BUDGET";

    private static Scenario harness(int sources, int budget) {
        return new Scenario("t", sources, null, new Scenario.Load(1, 1, 0, 0, 0, 30, 0),
                new Scenario.Limits(sources, null, null, null, null, budget), 1, 0, null);
    }

    private static Scenario target(Integer budget) {
        return new Scenario("t", 0, null, new Scenario.Load(1, 1, 0, 0, 0, 30, 0), null, 1, 0, null, null,
                new Scenario.Target("http://127.0.0.1:1", "http://127.0.0.1:2/token", null, null, 0, 0, budget, null));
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
    }
}
