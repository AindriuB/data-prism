package io.github.aindriub.dataprism.loadtest;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;

/**
 * Judges the read budget by behaviour: the server exposes no counter. The reads of one subject in one scope must
 * never pass the budget, and a call may be refused only when it would pass it. Against the harness's server the
 * reads are what the synthetic sources served; against a target, what the answered calls reported.
 *
 * <p>With calls overlapping, a refusal is judged against the reads at the end of the run, which are never below
 * what the server had reserved at the time (reads given back for sources never called aside). So an early refusal
 * can go unreported under overlap, but a correct one is not reported as early.
 */
final class BudgetLedger {

    /** A call that reads every source it can. */
    static final int FULL = -1;

    /** The most subjects a list in the result names; the count is of all of them. */
    static final int MAX_LISTED = 100;

    private static final String REFUSAL = "SCOPE_READ_BUDGET";
    private static final String TRANSLATED = "followTranslated";

    /** The key the harness's resolver translates a subject into (HarnessKeyResolver). */
    private static final String TRANSLATED_PREFIX = "ref-";

    /** One dispatched call, told how it ended. */
    interface Call {
        void finished(CallOutcome outcome);
    }

    record Subjects(long count, List<String> subjects) { }

    /** The result's {@code budget} block; the two lists are null when the budget is not known. */
    record Report(String readsFrom, Integer scopeReadBudget, int scopeTotalReadBudget,
                  long mostReadsOneSubjectInOneScope, Subjects refusedTooEarly, Subjects refusedTooLate) { }

    private record Key(int scope, String subject) { }

    private static final class Tally {
        private long reads;
        /** Resolver calls charged to this subject, which no source serves. */
        private long resolver;
        /** Reads a target may have made for calls that never answered. */
        private long unanswered;
        private boolean unsettled;
        private final List<Refusal> refusals = new ArrayList<>();

        private long charged() {
            return reads + resolver + unanswered;
        }
    }

    /** {@code chargedThen} is null when another call overlapped, so only the end of the run can judge it. */
    private record Refusal(int reads, boolean translated, Long chargedThen) { }

    private final class Dispatched implements Call {
        private final Key key;
        private final String operation;
        private final int reads;
        private boolean overlapped;

        private Dispatched(Key key, String operation, int reads) {
            this.key = key;
            this.operation = operation;
            this.reads = reads;
        }

        private List<String> subjects() {
            return operation.equals(TRANSLATED) && fromSources
                    ? List.of(key.subject(), TRANSLATED_PREFIX + key.subject()) : List.of(key.subject());
        }

        @Override
        public void finished(CallOutcome outcome) {
            BudgetLedger.this.finished(this, outcome);
        }
    }

    private final boolean fromSources;
    private final Integer budget;
    private final int scopeTotal;
    private final int sources;
    private final Map<Key, Tally> tallies = new HashMap<>();
    private final Map<String, List<Dispatched>> inFlight = new HashMap<>();
    private int latestScope = 1;
    private int fullReads;

    private BudgetLedger(boolean fromSources, Integer budget, int scopeTotal, int sources) {
        this.fromSources = fromSources;
        this.budget = budget;
        this.scopeTotal = scopeTotal;
        this.sources = sources;
    }

    static BudgetLedger forScenario(Scenario scenario) {
        Scenario.Target target = scenario.target();
        if (target != null) {
            return new BudgetLedger(false, target.scopeReadBudget(), target.scopeTotalReadBudget(), 1);
        }
        Scenario.Limits limits = scenario.limits();
        return new BudgetLedger(true, limits.scopeReadBudget(), limits.scopeTotalReadBudget(),
                Math.min(scenario.sources(), limits.maxSources()));
    }

    synchronized Call started(int scope, String operation, String subject, int reads) {
        latestScope = Math.max(latestScope, scope);
        Dispatched call = new Dispatched(new Key(scope, subject), operation, reads);
        if (reads == 0) {
            return outcome -> { };
        }
        for (String name : call.subjects()) {
            List<Dispatched> others = inFlight.computeIfAbsent(name, ignored -> new ArrayList<>(1));
            for (Dispatched other : others) {
                other.overlapped = true;
                call.overlapped = true;
            }
            others.add(call);
        }
        return call;
    }

    /** A source received a request for {@code subject}; it counts in the scope of the oldest call asking for it. */
    synchronized void served(String subject) {
        List<Dispatched> calls = inFlight.get(subject);
        int scope = calls == null || calls.isEmpty() ? latestScope : calls.get(0).key.scope();
        tally(new Key(scope, subject)).reads++;
    }

    private synchronized void finished(Dispatched call, CallOutcome outcome) {
        for (String name : call.subjects()) {
            List<Dispatched> calls = inFlight.get(name);
            if (calls != null && calls.remove(call) && calls.isEmpty()) {
                inFlight.remove(name);
            }
        }
        Tally tally = tally(call.key);
        if (!outcome.completed()) {
            // The server may still be reading for it.
            tally.unsettled = true;
            if (!fromSources) {
                tally.unanswered += cost(call.reads);
            }
            return;
        }
        if (REFUSAL.equals(outcome.refusalCode())) {
            tally.refusals.add(new Refusal(call.reads, call.operation.equals(TRANSLATED),
                    call.overlapped || tally.unsettled ? null : tally.charged()));
            return;
        }
        if (outcome.refusalCode() != null) {
            return;
        }
        int read = readsOf(outcome);
        if (call.reads == FULL) {
            fullReads = Math.max(fullReads, read);
        }
        if (!fromSources) {
            tally.reads += read;
        }
        if (call.operation.equals(TRANSLATED)) {
            tally.resolver++;
        }
    }

    /** The sources a response says were called: not one behind an open circuit or a failed resolver. */
    private static int readsOf(CallOutcome outcome) {
        return (int) outcome.sourceStatuses().values().stream()
                .filter(status -> !status.equals("CIRCUIT_OPEN") && !status.equals("RESOLVER_FAILED"))
                .count();
    }

    private long cost(int reads) {
        return reads != FULL ? reads : fullReads > 0 ? fullReads : sources;
    }

    private Tally tally(Key key) {
        return tallies.computeIfAbsent(key, ignored -> new Tally());
    }

    synchronized Report report() {
        Map<Integer, Long> scopeCharged = new HashMap<>();
        tallies.forEach((key, tally) -> scopeCharged.merge(key.scope(), tally.charged(), Long::sum));
        long most = 0;
        TreeSet<String> early = new TreeSet<>();
        TreeSet<String> late = new TreeSet<>();
        for (Map.Entry<Key, Tally> entry : tallies.entrySet()) {
            Key key = entry.getKey();
            Tally tally = entry.getValue();
            most = Math.max(most, tally.reads);
            if (budget == null) {
                continue;
            }
            String name = "scope-" + key.scope() + "/" + key.subject();
            if (tally.reads > budget) {
                late.add(name);
            }
            for (Refusal refusal : tally.refusals) {
                // A translated follow charges the resolver to the subject and one read to the translated key.
                long cost = refusal.translated() ? 1 : cost(refusal.reads());
                long charged = refusal.chargedThen() != null ? refusal.chargedThen() : tally.charged();
                Tally translated = refusal.translated()
                        ? tallies.get(new Key(key.scope(), TRANSLATED_PREFIX + key.subject())) : null;
                if (charged + cost <= budget
                        && (translated == null || translated.charged() + cost <= budget)
                        && scopeCharged.get(key.scope()) + cost <= scopeTotal) {
                    early.add(name);
                }
            }
        }
        return new Report(fromSources ? "synthetic sources" : "answered calls", budget, scopeTotal, most,
                budget == null ? null : listed(early), budget == null ? null : listed(late));
    }

    private static Subjects listed(TreeSet<String> names) {
        return new Subjects(names.size(), names.stream().limit(MAX_LISTED).toList());
    }
}
