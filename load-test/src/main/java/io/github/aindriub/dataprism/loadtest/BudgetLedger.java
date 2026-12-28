package io.github.aindriub.dataprism.loadtest;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

/**
 * Judges the read budget by behaviour: the server exposes no counter.
 *
 * <p>How the server charges (DefaultContextOrchestrator), each charge all or nothing against the subject and the
 * scope total, refused with SCOPE_READ_BUDGET when either would be passed:
 * <ul>
 * <li>a context call: one read for each source it will call (none behind an open circuit, or already at its
 * limit of calls, which is reported TIMED_OUT), before any is called; never started reads are given back, and a later refusal (no data, a limit) keeps the rest;
 * <li>a direct follow: one read;
 * <li>a translated follow: the resolver ({@code budget-cost}, assumed to be its default 1) on the link's subject,
 * then one read on the translated key; a refused read leaves the resolver charged.
 * </ul>
 *
 * <p>So the ledger holds bounds, not a count. The most a server may have charged: each call's full cost from the
 * moment it is sent, cut to what its answer shows once it has one; nothing for a budget refusal but the resolver
 * of a translated follow. The least: what answered calls and the synthetic sources show. A refusal is too early
 * when the most charged when it arrived still left room for it, justified when the least charged when it was sent
 * already did not, and otherwise not judged. The least a call can charge leaves out as many sources as have ever
 * missed an answer. A subject is too late when the reads seen pass the budget, a scope when they pass the total,
 * and either is not judged when what was not seen (an unanswered call, a read two scopes could have made) could
 * take it past.
 * A target's follow draws on keys the driver cannot know: its charge may be any subject's, its refusal is not
 * judged. A target's scope must be used by this run alone.
 */
final class BudgetLedger {

    /** A call that reads every source it can. */
    static final int FULL = -1;

    /** The most subjects a list in the result names; the count is of all of them. */
    static final int MAX_LISTED = 100;

    private static final String REFUSAL = "SCOPE_READ_BUDGET";
    private static final String TRANSLATED = "followTranslated";
    private static final String FOLLOW = "follow";

    /** The key the harness's resolver translates a subject into (HarnessKeyResolver). */
    private static final String TRANSLATED_PREFIX = "ref-";

    /** A target's charges whose subject is not known; no subject can have this name. */
    private static final String UNKNOWN_SUBJECT = "\0";

    /** A cost nobody knows: more than any budget, and no sum with it overflows. */
    private static final long UNBOUNDED = 1L << 40;

    /** One dispatched call, told how it ended. */
    interface Call {
        void finished(CallOutcome outcome);
    }

    record Subjects(long count, List<String> subjects) { }

    /**
     * The result's {@code budget} block. The lists are null when the budget is not known. A count of 0 in a list
     * of refusals too early or too late holds only for what the "not judged" figures leave out. The lists named
     * {@code scopes...} are of the scope total and name scopes; {@code refused...} of the subject budget.
     */
    record Report(String readsFrom, Integer scopeReadBudget, int scopeTotalReadBudget,
                  long mostReadsOneSubjectInOneScope, long mostReadsOneScope, Subjects refusedTooEarly,
                  Subjects refusedTooLate, Subjects scopesRefusedTooLate, long budgetRefusals,
                  long budgetRefusalsNotJudged, Subjects tooLateNotJudged, Subjects scopesTooLateNotJudged) { }

    private record Key(int scope, String subject) { }

    /** What one subject, or one whole scope, may and must have been charged. */
    private static final class Tally {
        /** The most charged: this many reads, and {@code full} calls of however many sources there are. */
        private long most;
        private long full;
        /** Reads the answered calls show. */
        private long answered;
        /** Reads the synthetic sources served that only this scope could have asked for. */
        private long served;
        /** Reads served that this scope or another could have asked for. */
        private long ambiguous;
        /** Resolver charges certainly made, and those that may have been made. */
        private long resolver;
        private long resolverMost;
        /** Fewest and most sources an answered call that read every source showed; 0 before the first. */
        private int fewestSources;
        private int mostSources;
        /** The least charged, for a scope: the sum over its subjects. */
        private long least;

        private long least() {
            return Math.max(answered + resolver, served + resolver);
        }
    }

    /** One charge a call makes: on a subject's counter, {@code most} reads or (FULL) every source. */
    private record Charge(Key key, int most, boolean resolver) { }

    private final class Dispatched implements Call {
        private final int scope;
        private final String operation;
        private final List<Charge> charges;
        /** The least charged on each charge's counter, and on the scope, when the call was sent. */
        private final long[] leastThen;
        private final long scopeLeastThen;

        private Dispatched(int scope, String operation, List<Charge> charges) {
            this.scope = scope;
            this.operation = operation;
            this.charges = charges;
            this.leastThen = charges.stream().mapToLong(charge -> tally(charge.key()).least()).toArray();
            this.scopeLeastThen = scopeTally(scope).least;
        }

        @Override
        public void finished(CallOutcome outcome) {
            BudgetLedger.this.finished(this, outcome);
        }
    }

    private final boolean fromSources;
    private final Integer budget;
    private final int scopeTotal;
    /** The harness's sources; a target's are learnt from its answers. */
    private final int sources;
    private final Map<Key, Tally> tallies = new HashMap<>();
    private final Map<Integer, Tally> scopes = new HashMap<>();
    /** By the subject a source is asked for: the scopes of the calls that may still be reading it. */
    private final Map<String, List<Integer>> reading = new HashMap<>();
    private final TreeSet<String> early = new TreeSet<>();
    private long refusals;
    private long refusalsNotJudged;
    private int latestScope = 1;
    private int mostSourcesSeen;
    /** Every source, by scope and name, that ever missed an answer: any may be left out of a later charge. */
    private final Set<String> missed = new HashSet<>();

    private BudgetLedger(boolean fromSources, Integer budget, int scopeTotal, int sources) {
        this.fromSources = fromSources;
        this.budget = budget;
        this.scopeTotal = scopeTotal;
        this.sources = sources;
    }

    static BudgetLedger forScenario(Scenario scenario) {
        Scenario.Target target = scenario.target();
        if (target != null) {
            return new BudgetLedger(false, target.scopeReadBudget(), target.scopeTotalReadBudget(), 0);
        }
        Scenario.Limits limits = scenario.limits();
        return new BudgetLedger(true, limits.scopeReadBudget(), limits.scopeTotalReadBudget(),
                Math.min(scenario.sources(), limits.maxSources()));
    }

    synchronized Call started(int scope, String operation, String subject, int reads) {
        latestScope = Math.max(latestScope, scope);
        if (reads == 0) {
            return outcome -> { };
        }
        Dispatched call = new Dispatched(scope, operation, charges(scope, operation, subject, reads));
        for (Charge charge : call.charges) {
            add(charge.key(), charge.most(), 1);
            if (fromSources && !charge.resolver()) {
                reading.computeIfAbsent(charge.key().subject(), ignored -> new ArrayList<>(1)).add(scope);
            }
        }
        return call;
    }

    private List<Charge> charges(int scope, String operation, String subject, int reads) {
        boolean translated = operation.equals(TRANSLATED);
        if (!fromSources && (translated || operation.equals(FOLLOW))) {
            return List.of(new Charge(new Key(scope, UNKNOWN_SUBJECT), translated ? 2 : 1, false));
        }
        Key own = new Key(scope, subject);
        return translated
                ? List.of(new Charge(own, 1, true),
                        new Charge(new Key(scope, TRANSLATED_PREFIX + subject), reads, false))
                : List.of(new Charge(own, reads, false));
    }

    /** A source received a request for {@code subject}. */
    synchronized void served(String subject) {
        List<Integer> asking = reading.get(subject);
        Set<Integer> candidates = asking == null ? Set.of() : new HashSet<>(asking);
        if (candidates.size() == 1) {
            Key key = new Key(candidates.iterator().next(), subject);
            change(key, tally -> tally.served++);
            return;
        }
        // Two scopes could have asked, or no call did: it may be either's, and is certainly neither's.
        for (int scope : candidates.isEmpty() ? Set.of(latestScope) : candidates) {
            tally(new Key(scope, subject)).ambiguous++;
        }
    }

    private synchronized void finished(Dispatched call, CallOutcome outcome) {
        if (!outcome.completed()) {
            // The server may still be reading and charging: the full cost stays.
            for (Charge charge : call.charges) {
                if (charge.resolver()) {
                    tally(charge.key()).resolverMost++;
                }
            }
            return;
        }
        for (Charge charge : call.charges) {
            if (fromSources && !charge.resolver()) {
                List<Integer> asking = reading.get(charge.key().subject());
                asking.remove(Integer.valueOf(call.scope));
                if (asking.isEmpty()) {
                    reading.remove(charge.key().subject());
                }
            }
        }
        if (REFUSAL.equals(outcome.refusalCode())) {
            refused(call);
        } else if (outcome.refusalCode() == null) {
            answered(call, outcome);
        }
        // Any other refusal may have come before or after the charge: from nothing to the full cost.
    }

    private void refused(Dispatched call) {
        for (Charge charge : call.charges) {
            add(charge.key(), charge.most(), -1);
        }
        refusals++;
        boolean unknownSubject = call.charges.get(0).key().subject().equals(UNKNOWN_SUBJECT);
        if (budget == null || unknownSubject) {
            refusalsNotJudged++;
        } else if (roomFor(call)) {
            early.add(name(call.charges.get(0).key()));
        } else if (!noRoomFor(call)) {
            refusalsNotJudged++;
        }
        if (call.operation.equals(TRANSLATED) && !unknownSubject) {
            // The read may have been what was refused, after the resolver was charged.
            add(call.charges.get(0).key(), 1, 1);
            tally(call.charges.get(0).key()).resolverMost++;
        }
    }

    /** Whether the most that can have been charged still left room for every charge of the call. */
    private boolean roomFor(Dispatched call) {
        Tally unknown = tallies.get(new Key(call.scope, UNKNOWN_SUBJECT));
        long needed = 0;
        for (Charge charge : call.charges) {
            Tally tally = tally(charge.key());
            long cost = charge.most() != FULL ? charge.most() : mostCost(tally);
            needed += cost;
            if (upper(tally) + upper(unknown) + cost > budget) {
                return false;
            }
        }
        return upper(scopeTally(call.scope)) + needed <= scopeTotal;
    }

    /** Whether the least charged when the call was sent already left no room for one of its charges. */
    private boolean noRoomFor(Dispatched call) {
        long needed = 0;
        for (int i = 0; i < call.charges.size(); i++) {
            Charge charge = call.charges.get(i);
            // A source that misses may not be charged, so only the resolver is sure to have been asked for.
            if (!missed.isEmpty() && call.operation.equals(TRANSLATED) && !charge.resolver()) {
                continue;
            }
            long cost = leastCost(charge);
            needed += cost;
            if (call.leastThen[i] + cost > budget) {
                return true;
            }
        }
        return call.scopeLeastThen + needed > scopeTotal;
    }

    /** The fewest reads a refused charge can have asked for: at least one, or there was nothing to refuse. */
    private long leastCost(Charge charge) {
        if (charge.most() == 1) {
            return 1;
        }
        long able;
        if (charge.most() != FULL) {
            able = charge.most() - missed.size();
        } else if (fromSources) {
            able = sources - missed.size();
        } else {
            able = Math.min(tally(charge.key()).fewestSources, mostSourcesSeen - missed.size());
        }
        return Math.max(1, able);
    }

    private void answered(Dispatched call, CallOutcome outcome) {
        // A source behind an open circuit or a failed resolver was not called; one that timed out or failed may
        // not have been.
        int mayHaveRead = count(outcome, status -> !status.equals("CIRCUIT_OPEN") && !status.equals("RESOLVER_FAILED"));
        boolean translated = call.operation.equals(TRANSLATED);
        int read = count(outcome, status -> status.equals("ANSWERED") || status.equals("REFUSED")
                || status.equals("NO_DATA") && !translated);
        outcome.sourceStatuses().forEach((source, status) -> {
            if (status.equals("TIMED_OUT") || status.equals("FAILED") || status.equals("CIRCUIT_OPEN")) {
                missed.add(call.scope + "/" + source);
            }
        });
        for (Charge charge : call.charges) {
            add(charge.key(), charge.most(), -1);
            if (charge.resolver()) {
                add(charge.key(), 1, 1);
                tally(charge.key()).resolverMost++;
                change(charge.key(), tally -> tally.resolver++);
                continue;
            }
            boolean unknown = charge.key().subject().equals(UNKNOWN_SUBJECT);
            // A target's translated follow is one charge here: its resolver and the reads behind it.
            int resolver = unknown && translated ? 1 : 0;
            add(charge.key(), mayHaveRead + resolver, 1);
            change(charge.key(), tally -> {
                tally.answered += read;
                tally.resolver += resolver;
                tally.resolverMost += resolver;
            });
            if (charge.most() == FULL) {
                Tally tally = tally(charge.key());
                int all = outcome.sourceStatuses().size();
                mostSourcesSeen = Math.max(mostSourcesSeen, all);
                tally.mostSources = Math.max(tally.mostSources, all);
                tally.fewestSources = tally.fewestSources == 0 ? read : Math.min(tally.fewestSources, read);
            }
        }
    }

    private static int count(CallOutcome outcome, java.util.function.Predicate<String> status) {
        return (int) outcome.sourceStatuses().values().stream().filter(status).count();
    }

    private long mostCost(Tally tally) {
        if (fromSources) {
            return sources;
        }
        int seen = tally != null && tally.mostSources > 0 ? tally.mostSources : mostSourcesSeen;
        return seen > 0 ? seen : UNBOUNDED;
    }

    /** The most charged to a subject, or a scope; 0 for none. */
    private long upper(Tally tally) {
        if (tally == null) {
            return 0;
        }
        long cost = mostCost(tally);
        return tally.full == 0 ? tally.most : cost == UNBOUNDED ? UNBOUNDED : tally.most + tally.full * cost;
    }

    /** Adds to, or with {@code sign} -1 takes from, the most the subject and its scope may have been charged. */
    private void add(Key key, int reads, int sign) {
        for (Tally tally : List.of(tally(key), scopeTally(key.scope()))) {
            if (reads == FULL) {
                tally.full += sign;
            } else {
                tally.most += (long) sign * reads;
            }
        }
    }

    /** Changes what a subject is known to have been charged, and keeps its scope's sum. */
    private void change(Key key, java.util.function.Consumer<Tally> change) {
        Tally tally = tally(key);
        long before = tally.least();
        change.accept(tally);
        scopeTally(key.scope()).least += tally.least() - before;
    }

    private Tally tally(Key key) {
        return tallies.computeIfAbsent(key, ignored -> new Tally());
    }

    private Tally scopeTally(int scope) {
        return scopes.computeIfAbsent(scope, ignored -> new Tally());
    }

    private static String name(Key key) {
        return "scope-" + key.scope() + "/" + key.subject();
    }

    /** A whole scope's reads: those seen, and the most it may have been charged. */
    private static final class ScopeReads {
        private long seen;
        private long mayBe;
    }

    synchronized Report report() {
        long most = 0;
        TreeSet<String> late = new TreeSet<>();
        TreeSet<String> lateNotJudged = new TreeSet<>();
        Map<Integer, ScopeReads> byScope = new HashMap<>();
        for (Map.Entry<Key, Tally> entry : tallies.entrySet()) {
            Key key = entry.getKey();
            Tally tally = entry.getValue();
            long reads = fromSources ? tally.served : tally.answered;
            ScopeReads scope = byScope.computeIfAbsent(key.scope(), ignored -> new ScopeReads());
            scope.seen += reads;
            scope.mayBe += tally.served + tally.ambiguous + tally.resolverMost;
            if (key.subject().equals(UNKNOWN_SUBJECT)) {
                continue;
            }
            Tally unknown = tallies.get(new Key(key.scope(), UNKNOWN_SUBJECT));
            most = Math.max(most, reads);
            if (budget == null) {
                continue;
            }
            long mayBe = fromSources ? tally.served + tally.ambiguous + tally.resolverMost
                    : upper(tally) + upper(unknown);
            if (reads + tally.resolver > budget) {
                late.add(name(key));
            } else if (mayBe > budget) {
                lateNotJudged.add(name(key));
            }
        }
        long mostInScope = 0;
        TreeSet<String> lateScopes = new TreeSet<>();
        TreeSet<String> lateScopesNotJudged = new TreeSet<>();
        for (Map.Entry<Integer, ScopeReads> entry : byScope.entrySet()) {
            Tally tally = scopeTally(entry.getKey());
            mostInScope = Math.max(mostInScope, entry.getValue().seen);
            long mayBe = fromSources ? entry.getValue().mayBe : upper(tally);
            if (tally.least > scopeTotal) {
                lateScopes.add("scope-" + entry.getKey());
            } else if (mayBe > scopeTotal) {
                lateScopesNotJudged.add("scope-" + entry.getKey());
            }
        }
        return new Report(fromSources ? "synthetic sources" : "answered calls", budget, scopeTotal, most, mostInScope,
                listed(early), listed(late), listed(lateScopes), refusals, refusalsNotJudged, listed(lateNotJudged),
                listed(lateScopesNotJudged));
    }

    private Subjects listed(TreeSet<String> names) {
        return budget == null ? null : new Subjects(names.size(), names.stream().limit(MAX_LISTED).toList());
    }
}
