package io.github.aindriub.dataprism.loadtest;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The ledger against a model of the server's charging, with seeded random calls, overlaps and failures: a correct
 * server is never accused, and each broken one is.
 */
@Timeout(60)
class BudgetLedgerFuzzTest {

    private static final String REFUSAL = "SCOPE_READ_BUDGET";

    /** Which of the following a run has. */
    private static final int MISSES = 1;
    private static final int OTHER_ENDINGS = 2;
    private static final int ROTATION = 4;
    private static final int OVERLAP = 8;
    private static final int FOLLOWS = 16;
    private static final int UNSEEN_READS = 32;
    private static final int RESOLVER_FAILS = 64;
    private static final int TARGET = 128;

    private static final int[] FEATURES = {FOLLOWS, FOLLOWS | OVERLAP, FOLLOWS | OTHER_ENDINGS | OVERLAP,
        MISSES | RESOLVER_FAILS | FOLLOWS, MISSES | OTHER_ENDINGS | OVERLAP | ROTATION | FOLLOWS | UNSEEN_READS
        | RESOLVER_FAILS, TARGET, TARGET | MISSES | OVERLAP, TARGET | MISSES | OTHER_ENDINGS};

    private static final int RUNS = 1500;

    private enum Server { CORRECT, NO_SUBJECT_LIMIT, NO_SCOPE_TOTAL, FREE_RESOLVER }

    /** How many runs reported each figure. */
    private record Reported(int early, int late, int scopeLate) { }

    @Test
    void aCorrectServerIsNeverAccused() {
        assertThat(fuzz(Server.CORRECT)).isEqualTo(new Reported(0, 0, 0));
    }

    @Test
    void aServerWithoutTheSubjectLimitIsReported() {
        assertThat(fuzz(Server.NO_SUBJECT_LIMIT).late()).isPositive();
    }

    @Test
    void aServerWithoutTheScopeTotalIsReported() {
        assertThat(fuzz(Server.NO_SCOPE_TOTAL).scopeLate()).isPositive();
    }

    @Test
    void aServerThatDoesNotChargeTheResolverIsReported() {
        Reported reported = fuzz(Server.FREE_RESOLVER);

        assertThat(reported.late()).isPositive();
        assertThat(reported.scopeLate()).isPositive();
    }

    private static Reported fuzz(Server server) {
        int early = 0;
        int late = 0;
        int scopeLate = 0;
        for (int features : FEATURES) {
            for (long seed = 0; seed < RUNS; seed++) {
                BudgetLedger.Report report = new Run(seed, features, server).run();
                early += report.refusedTooEarly().count() > 0 ? 1 : 0;
                late += report.refusedTooLate().count() > 0 ? 1 : 0;
                scopeLate += report.scopesRefusedTooLate().count() > 0 ? 1 : 0;
            }
        }
        return new Reported(early, late, scopeLate);
    }

    private record Counter(int scope, String key) { }

    private static final class Call {
        private int scope;
        private String operation;
        private String subject;
        private String key;
        private int reads;
        private BudgetLedger.Call call;
        private int stage;
        private CallOutcome outcome;
        private final Deque<String> serving = new ArrayDeque<>();
        private int unstarted;
    }

    private static final class Run {
        private final Random random;
        private final int features;
        private final Server server;
        private final int sources;
        private final int budget;
        private final int total;
        private final BudgetLedger ledger;
        private final Map<Counter, Integer> bySubject = new HashMap<>();
        private final Map<Integer, Integer> byScope = new HashMap<>();
        private final Set<Integer> openCircuits = new HashSet<>();

        private Run(long seed, int features, Server server) {
            this.random = new Random(seed);
            this.features = features;
            this.server = server;
            this.sources = 1 + random.nextInt(5);
            this.budget = sources + random.nextInt(12);
            this.total = budget + random.nextInt(30);
            this.ledger = BudgetLedger.forScenario(has(TARGET)
                    ? new Scenario("t", 0, null, new Scenario.Load(1, 1, 0, 0, 0, 30, 0), null, 1, 0, null, null,
                            new Scenario.Target("http://127.0.0.1:1", "http://127.0.0.1:2/token", null, null, 0, 0,
                                    budget, total))
                    : new Scenario("t", sources, null, new Scenario.Load(1, 1, 0, 0, 0, 30, 0),
                            new Scenario.Limits(sources, null, null, null, null, budget, total), 1, 0, null));
        }

        private boolean has(int feature) {
            return (features & feature) != 0;
        }

        private boolean reserve(int scope, String key, int reads) {
            Counter counter = new Counter(scope, key);
            int subject = bySubject.getOrDefault(counter, 0) + reads;
            int all = byScope.getOrDefault(scope, 0) + reads;
            if (server != Server.NO_SUBJECT_LIMIT && subject > budget
                    || server != Server.NO_SCOPE_TOTAL && all > total) {
                return false;
            }
            bySubject.put(counter, subject);
            byScope.put(scope, all);
            return true;
        }

        private BudgetLedger.Report run() {
            List<Call> live = new ArrayList<>();
            int scope = 1;
            int made = 0;
            int calls = 5 + random.nextInt(40);
            int width = has(OVERLAP) ? 1 + random.nextInt(4) : 1;
            while (made < calls || !live.isEmpty()) {
                if (made < calls && live.size() < width && random.nextInt(3) > 0) {
                    if (has(ROTATION) && random.nextInt(12) == 0) {
                        scope++;
                    }
                    live.add(start(scope));
                    made++;
                } else if (!live.isEmpty()) {
                    Call call = live.get(random.nextInt(live.size()));
                    if (step(call)) {
                        live.remove(call);
                    }
                }
            }
            return ledger.report();
        }

        private Call start(int scope) {
            Call call = new Call();
            call.scope = scope;
            call.subject = "s" + random.nextInt(3);
            int kind = random.nextInt(has(FOLLOWS) ? 4 : 2);
            call.operation = new String[] {"entityContext", "targetedEntityContext", "follow", "followTranslated"}[kind];
            call.reads = kind == 0 ? BudgetLedger.FULL : kind == 1 ? 1 + random.nextInt(sources) : 1;
            call.key = kind == 3 ? "ref-" + call.subject : call.subject;
            call.call = ledger.started(scope, call.operation, call.subject, call.reads);
            return call;
        }

        /** One thing the server does for a call; true when it has answered. */
        private boolean step(Call call) {
            if (call.stage == 0) {
                call.stage = 1;
                if (has(MISSES) && random.nextInt(6) == 0) {
                    int source = random.nextInt(sources);
                    if (!openCircuits.remove(source)) {
                        openCircuits.add(source);
                    }
                }
                if (call.operation.equals("followTranslated")) {
                    resolve(call);
                    return false;
                }
            }
            if (call.stage == 1) {
                call.stage = 2;
                read(call);
                return false;
            }
            if (!call.serving.isEmpty()) {
                ledger.served(call.serving.poll());
                return false;
            }
            if (call.unstarted > 0) {
                Counter counter = new Counter(call.scope, call.key);
                bySubject.merge(counter, -call.unstarted, Integer::sum);
                byScope.merge(call.scope, -call.unstarted, Integer::sum);
                call.unstarted = 0;
                return false;
            }
            call.call.finished(call.outcome);
            return true;
        }

        private void resolve(Call call) {
            if (server != Server.FREE_RESOLVER && !reserve(call.scope, call.subject, 1)) {
                call.outcome = CallOutcome.refused(1, REFUSAL);
                call.stage = 2;
                return;
            }
            if (has(RESOLVER_FAILS) && random.nextInt(4) == 0) {
                // Charged, and then the resolver is either never called or too slow to be waited for.
                if (random.nextBoolean()) {
                    ledger.resolved(call.subject);
                }
                call.outcome = CallOutcome.completed(1, Map.of("x0", "RESOLVER_FAILED"));
                call.stage = 2;
                return;
            }
            ledger.resolved(call.subject);
        }

        /** Charges the sources the call will ask, and decides which of them receive it and how it ends. */
        private void read(Call call) {
            int wanted = call.reads == BudgetLedger.FULL ? sources : call.reads;
            int first = call.reads == BudgetLedger.FULL ? 0 : random.nextInt(sources);
            Map<String, String> statuses = new HashMap<>();
            int cost = 0;
            for (int i = 0; i < wanted; i++) {
                int source = (first + i) % sources;
                if (openCircuits.contains(source)) {
                    statuses.put("x" + source, "CIRCUIT_OPEN");
                    continue;
                }
                cost++;
                String status = !has(MISSES) ? "ANSWERED" : new String[] {"ANSWERED", "ANSWERED", "ANSWERED",
                    "NO_DATA", "REFUSED", "TIMED_OUT", "NOT_STARTED"}[random.nextInt(7)];
                if (status.equals("NOT_STARTED")) {
                    call.unstarted++;
                    statuses.put("x" + source, "TIMED_OUT");
                    continue;
                }
                statuses.put("x" + source, status);
                if (!status.equals("TIMED_OUT") || !has(UNSEEN_READS) || random.nextBoolean()) {
                    call.serving.add(call.key);
                }
            }
            if (cost > 0 && !reserve(call.scope, call.key, cost)) {
                call.outcome = CallOutcome.refused(1, REFUSAL);
                call.serving.clear();
                call.unstarted = 0;
                return;
            }
            call.outcome = CallOutcome.completed(1, statuses);
            if (has(OTHER_ENDINGS)) {
                int ending = random.nextInt(8);
                if (ending == 0) {
                    call.outcome = CallOutcome.refused(1, "TOO_MANY_RECORDS");
                } else if (ending == 1) {
                    call.outcome = CallOutcome.timeout("t", 1);
                } else if (!statuses.containsValue("ANSWERED")) {
                    call.outcome = CallOutcome.refused(1, "NO_SOURCE_DATA");
                }
            }
        }
    }
}
