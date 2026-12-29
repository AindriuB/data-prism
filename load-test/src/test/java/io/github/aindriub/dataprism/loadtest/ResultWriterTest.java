package io.github.aindriub.dataprism.loadtest;

import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.time.Instant;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ResultWriterTest {

    private static final Scenario SCENARIO = new Scenario("t", 2, new Scenario.Latency(1, 2),
            new Scenario.Load(1, 5, 0, 0, 0, 30, 0), Scenario.Limits.defaults(2), 1L, 0, null);

    private static LoadDriver.Run run(ResultAggregator aggregator) {
        return new LoadDriver.Run(aggregator.summary(Duration.ofSeconds(10)), Duration.ofSeconds(12), 0,
                Duration.ofSeconds(10), 3, 1, null);
    }

    @SuppressWarnings("unchecked")
    @Test
    void theResultStatesWhyEachCallFailedAndWhatWasRotated() {
        ResultAggregator aggregator = new ResultAggregator();
        aggregator.record(CallOutcome.completed(1000, Map.of("a", "ANSWERED", "b", "RESOLVER_FAILED")));
        aggregator.record(CallOutcome.transportFailure("ConnectException", FailureCause.CONNECTION_FAILED));
        aggregator.record(CallOutcome.timeout("TimeoutException", FailureCause.READ_TIMEOUT, 5_000_000));

        Map<String, Object> doc = ResultWriter.document(SCENARIO, Instant.EPOCH, "abc", false, run(aggregator));

        Map<String, Object> calls = (Map<String, Object>) doc.get("calls");
        assertThat((Map<String, Long>) calls.get("failureCauses")).containsEntry("CONNECTION_FAILED", 1L)
                .containsEntry("READ_TIMEOUT", 1L).containsEntry("CONNECT_TIMEOUT", 0L);
        assertThat(calls.get("transportFailures")).isEqualTo(2L);
        assertThat((Map<String, Object>) doc.get("credentials")).containsEntry("tokenReissues", 3L)
                .containsEntry("scopeRotations", 1L);
        assertThat(doc.get("measuredSeconds")).isEqualTo(10.0);
        assertThat(doc.get("elapsedSeconds")).isEqualTo(12.0);
        assertThat(doc.get("sourcesNotAnswered")).isEqualTo(1L);
        assertThat((Map<String, Object>) doc.get("server")).containsEntry("diedDuringRun", false);
    }

    @SuppressWarnings("unchecked")
    @Test
    void aServerThatDiedMidRunIsStatedWithItsExitCode() {
        LoadDriver.Run died = new LoadDriver.Run(new ResultAggregator().summary(Duration.ofSeconds(1)),
                Duration.ofSeconds(1), 0, Duration.ofSeconds(1), 0, 0, 137);

        Map<String, Object> doc = ResultWriter.document(SCENARIO, Instant.EPOCH, "abc", false, died);

        assertThat((Map<String, Object>) doc.get("server")).containsEntry("diedDuringRun", true)
                .containsEntry("exitCode", 137);
    }

    @Test
    void aSummaryWhoseCausesDoNotAddUpToTheFailedCallsIsNotWrittenAsIfItDid() {
        ResultAggregator.Summary good = new ResultAggregator().summary(Duration.ofSeconds(1));
        ResultAggregator.Summary broken = new ResultAggregator.Summary(2, 0, 2, Map.of(), 0, 0, 0, 0, 0, 0, Map.of(),
                good.totalStatus(), Map.of(), 0, Map.of("OTHER", 1L), 0, 0);

        assertThatThrownBy(() -> ResultWriter.document(SCENARIO, Instant.EPOCH, "abc", false,
                new LoadDriver.Run(broken, Duration.ofSeconds(1), 0, Duration.ofSeconds(1), 0, 0, null)))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("do not add up");
    }

    @SuppressWarnings("unchecked")
    @Test
    void aTargetResultSaysTargetHoldsNoLimitsAndHasTheSourceStatusesTheCallsReturned() {
        Scenario target = new Scenario("t", 0, null, new Scenario.Load(1, 5, 0, 0, 0, 30, 0), null, 1L, 0, null,
                null, new Scenario.Target("http://h:1", "http://h:2/t", null, null, 0, 0));

        ResultAggregator aggregator = new ResultAggregator();
        aggregator.record(CallOutcome.completed(1000, Map.of("a", "FAILED")));

        Map<String, Object> doc = ResultWriter.document(target, Instant.EPOCH, "abc", false, run(aggregator));

        assertThat(doc).containsEntry("mode", "target").containsEntry("sourcesNotAnswered", 1L)
                .containsKeys("sourceStatusTotals", "perSourceStatus").doesNotContainKey("effectiveLimits");
        assertThat(ResultWriter.document(SCENARIO, Instant.EPOCH, "abc", false, run(new ResultAggregator())))
                .containsEntry("mode", "harness-server").containsKey("effectiveLimits");
    }

    @Test
    void aTargetResultRecordsTheMemberBuildOrSaysUnknown() {
        Scenario target = new Scenario("t", 0, null, new Scenario.Load(1, 5, 0, 0, 0, 30, 0), null, 1L, 0, null,
                null, new Scenario.Target("http://h:1", "http://h:2/t", null, null, 0, 0));

        assertThat(ResultWriter.document(target, Instant.EPOCH, "abc", true, run(new ResultAggregator()), "feed source=ab commit=c dirty=no"))
                .containsEntry("memberBuild", "feed source=ab commit=c dirty=no").containsEntry("commit", "abc")
                .containsEntry("workingTreeDirty", true);
        assertThat(ResultWriter.document(target, Instant.EPOCH, "abc", false, run(new ResultAggregator())))
                .containsEntry("memberBuild", "unknown");
        assertThat(ResultWriter.document(target, Instant.EPOCH, "abc", false, run(new ResultAggregator()), " "))
                .containsEntry("memberBuild", "unknown");
        assertThat(ResultWriter.document(SCENARIO, Instant.EPOCH, "abc", false, run(new ResultAggregator()), "x"))
                .doesNotContainKey("memberBuild");
    }

    @Test
    void intervalRowsAreWrittenWhenTheRunHasThem() {
        ResultAggregator aggregator = new ResultAggregator();
        aggregator.record("listSources", CallOutcome.completed(5000, Map.of()), false, 1);
        aggregator.closeInterval(3600, new ServerJvmProbe.Reading(1024L, 40));
        LoadDriver.Run withRows = new LoadDriver.Run(aggregator.summary(Duration.ofSeconds(10)),
                Duration.ofSeconds(12), 0, Duration.ofSeconds(10), 0, 0, null, aggregator.intervals());

        assertThat(ResultWriter.document(SCENARIO, Instant.EPOCH, "abc", false, withRows)).containsKey("intervals");
        assertThat(ResultWriter.document(SCENARIO, Instant.EPOCH, "abc", false, run(new ResultAggregator())))
                .doesNotContainKey("intervals");
    }

    @SuppressWarnings("unchecked")
    @Test
    void aLogThatWasNotReadIsUnknownAndNeverZero() {
        LoadDriver.Run run = run(new ResultAggregator());

        assertThat((Map<String, Object>) ResultWriter.document(SCENARIO, Instant.EPOCH, "abc", false, run, null, null)
                .get("server")).containsEntry("resolvingClassRefusals", "unknown");
        assertThat((Map<String, Object>) ResultWriter.document(SCENARIO, Instant.EPOCH, "abc", false, run, null, 2)
                .get("server")).containsEntry("resolvingClassRefusals", 2);
    }

    @Test
    void theResultHasTheBudgetBlockTheRunJudged() {
        BudgetLedger.Report report = BudgetLedger.forScenario(SCENARIO).report();
        LoadDriver.Run judged = new LoadDriver.Run(new ResultAggregator().summary(Duration.ofSeconds(1)),
                Duration.ofSeconds(1), 0, Duration.ofSeconds(1), 0, 0, null, java.util.List.of(), report);

        assertThat(ResultWriter.document(SCENARIO, Instant.EPOCH, "abc", false, judged))
                .containsEntry("budget", report);
    }

    @Test
    void aLaterRunDoesNotOverwriteAResultOfTheSameSecond(@org.junit.jupiter.api.io.TempDir java.nio.file.Path dir)
            throws java.io.IOException {
        java.nio.file.Path first = ResultWriter.write(dir, SCENARIO, Instant.EPOCH, "first", false,
                run(new ResultAggregator()), null, null);
        java.nio.file.Path second = ResultWriter.write(dir, SCENARIO, Instant.EPOCH, "second", false,
                run(new ResultAggregator()), null, null);

        assertThat(second).isNotEqualTo(first);
        assertThat(java.nio.file.Files.readString(first)).contains("\"first\"");
    }
}
