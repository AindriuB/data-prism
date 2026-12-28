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
 * limit of calls, which is reported TIMED_OUT), before any is called; never started reads are given back, and a
 * later refusal (no data, a limit) keeps the rest;
 * <li>a direct follow: one read;
 * <li>a translated follow: the resolver ({@code budget-cost}, assumed to be its default 1) on the link's subject,
 * then one read on the translated key; a refused read leaves the resolver charged.
 * </ul>
 *
 * <p>The resolver's charge is measured: the harness's resolver reports each call it gets ({@link #resolved}).
 * Checked against {@code chargeResolver}: no refused charge is followed by a call, but a charge is not always
 * followed by one. A full resolver pool or a passed deadline leaves it charged and uncalled, and the follow
 * answers RESOLVER_FAILED. Such a charge counts only against calling a later refusal early, so a server that let
 * it pass a limit is not reported.
 *
 * <p>For the reads the ledger holds bounds. The most a server may have charged: each call's full cost from the
 * moment it is sent, cut to what its answer shows once it has one. The least: what answered calls, the synthetic
 * sources and the resolver show. A refusal is too early when the most charged when it arrived still left room for
 * it, justified when the least charged when it was sent already did not, and otherwise not judged. The least a
 * call can charge leaves out as many sources as have ever missed an answer, and is one read after any call that
 * did not say which sources missed. A subject is too late when what was seen passes the budget, a scope when it
 * passes the total, and either is not judged when what was not seen (a read two scopes could have made) could
 * take it past. A target whose mix follows links is not judged: the driver cannot know what a follow charges.
 * A target's scope must be used by this run alone.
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
     * {@code scopes...} are of the scope total and name scopes; {@code refused...} of the subject budget. They are
     * also null when {@code notJudged} says why no verdict was made.
     */
    record Report(String readsFrom, Integer scopeReadBudget, int scopeTotalReadBudget,
                  long mostReadsOneSubjectInOneScope, long mostReadsOneScope, Subjects refusedTooEarly,
                  Subjects refusedTooLate, Subjects scopesRefusedTooLate, long budgetRefusals,
                  long budgetRefusalsNotJudged, Subjects tooLateNotJudged, Subjects scopesTooLateNotJudged,
                  String notJudged, long resolverCalls) { }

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
        /** Resolver calls reported that only this scope could have made. */
        private long resolved;
        /** Reads served and resolver calls that this scope or another could have asked for. */
        private long ambiguous;
        /** Fewest and most sources an answered call that read every source showed; 0 before the first. */
        private int fewestSources;
        private int mostSources;
        /** The least charged, for a scope: the sum over its subjects. */
        private long least;

        private long least() {
            return Math.max(answered, served) + resolved;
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
    /** Why no verdict is made, or null. */
    private final String notJudged;
    private final int scopeTotal;
    /** The harness's sources; a target's are learnt from its answers. */
    private final int sources;
    private final Map<Key, Tally> tallies = new HashMap<>();
    private final Map<Integer, Tally> scopes = new HashMap<>();
    /** By the key a source is asked for: the scopes of the calls that may still be reading it. */
    private final Map<String, List<Integer>> reading = new HashMap<>();
    /** By the key the resolver is asked for: the scopes of the calls that may still be asking it. */
    private final Map<String, List<Integer>> resolving = new HashMap<>();
    private final TreeSet<String> early = new TreeSet<>();
    private long refusals;
    private long refusalsNotJudged;
    private long resolverCalls;
    /** A call ended without saying which sources missed, so any number of circuits may be open. */
    private boolean missesUnknown;
    private int latestScope = 1;
    private int mostSourcesSeen;
    /** Every source, by scope and name, that ever missed an answer: any may be left out of a later charge. */
    private final Set<String> missed = new HashSet<>();

    private BudgetLedger(boolean fromSources, Integer budget, String notJudged, int scopeTotal, int sources) {
        this.fromSources = fromSources;
        this.budget = budget;
        this.notJudged = notJudged;
        this.scopeTotal = scopeTotal;
        this.sources = sources;
    }

    static BudgetLedger forScenario(Scenario scenario) {
        Scenario.Target target = scenario.target();
        if (target != null) {
            Scenario.Mix mix = scenario.mix();
            String why = mix != null && (mix.follow() > 0 || mix.followTranslated() > 0)
                    ? "the mix follows links, and what a target charges for a follow cannot be known"
                    : target.scopeReadBudget() == null ? "the scenario states no budget" : null;
            return new BudgetLedger(false, target.scopeReadBudget(), why, target.scopeTotalReadBudget(), 0);
        }
        Scenario.Limits limits = scenario.limits();
        return new BudgetLedger(true, limits.scopeReadBudget(),
                limits.scopeReadBudget() == null ? "the scenario states no budget" : null,
                limits.scopeTotalReadBudget(), Math.min(scenario.sources(), limits.maxSources()));
    }

    synchronized Call started(int scope, String operation, String subject, int reads) {
        latestScope = Math.max(latestScope, scope);
        if (reads == 0) {
            return outcome -> { };
        }
        Dispatched call = new Dispatched(scope, operation, charges(scope, operation, subject, reads));
        for (Charge charge : call.charges) {
            add(charge.key(), charge.most(), 1);
            if (fromSources) {
                inFlight(charge).computeIfAbsent(charge.key().subject(), ignored -> new ArrayList<>(1)).add(scope);
            }
        }
        return call;
    }

    private Map<String, List<Integer>> inFlight(Charge charge) {
        return charge.resolver() ? resolving : reading;
    }

    private List<Charge> charges(int scope, String operation, String subject, int reads) {
        Key own = new Key(scope, subject);
        return fromSources && operation.equals(TRANSLATED)
                ? List.of(new Charge(own, 1, true),
                        new Charge(new Key(scope, TRANSLATED_PREFIX + subject), reads, false))
                : List.of(new Charge(own, reads, false));
    }

    /** A source received a request for {@code subject}. */
    synchronized void served(String subject) {
        for (Key key : askedBy(reading, subject, tally -> tally.served++)) {
            tally(key).ambiguous++;
        }
    }

    /** The resolver was called for {@code subject}: one charge, whatever the follow comes to. */
    synchronized void resolved(String subject) {
        resolverCalls++;
        List<Key> unsure = askedBy(resolving, subject, tally -> tally.resolved++);
        for (Key key : unsure) {
            tally(key).ambiguous++;
        }
        if (unsure.isEmpty()) {
            add(new Key(askers(resolving, subject).iterator().next(), subject), 1, 1);
        } else {
            unsure.forEach(key -> add(key, 1, 1));
        }
    }

    private Set<Integer> askers(Map<String, List<Integer>> inFlight, String subject) {
        List<Integer> asking = inFlight.get(subject);
        return asking == null ? Set.of(latestScope) : new HashSet<>(asking);
    }

    /**
     * Counts a request for {@code subject} in the one scope that can have made it. Otherwise returns every key
     * that may have: two scopes could have asked, or no call did, so it is certainly neither's.
     */
    private List<Key> askedBy(Map<String, List<Integer>> inFlight, String subject,
                              java.util.function.Consumer<Tally> count) {
        Set<Integer> scopesAsking = askers(inFlight, subject);
        if (inFlight.containsKey(subject) && scopesAsking.size() == 1) {
            change(new Key(scopesAsking.iterator().next(), subject), count);
            return List.of();
        }
        return scopesAsking.stream().map(scope -> new Key(scope, subject)).toList();
    }

    private synchronized void finished(Dispatched call, CallOutcome outcome) {
        if (!outcome.completed()) {
            // The server may still be reading and charging: the full cost stays.
            missesUnknown = true;
            return;
        }
        if (fromSources) {
            for (Charge charge : call.charges) {
                Map<String, List<Integer>> inFlight = inFlight(charge);
                List<Integer> asking = inFlight.get(charge.key().subject());
                asking.remove(Integer.valueOf(call.scope));
                if (asking.isEmpty()) {
                    inFlight.remove(charge.key().subject());
                }
            }
        }
        if (REFUSAL.equals(outcome.refusalCode())) {
            refused(call);
        } else if (outcome.refusalCode() == null) {
            answered(call, outcome);
        } else {
            // It may have come before or after the charge: from nothing to the full cost.
            missesUnknown = true;
        }
    }

    private void refused(Dispatched call) {
        for (Charge charge : call.charges) {
            add(charge.key(), charge.most(), -1);
        }
        refusals++;
        if (notJudged != null) {
            refusalsNotJudged++;
        } else if (roomFor(call)) {
            early.add(name(call.charges.get(0).key()));
        } else if (!noRoomFor(call)) {
            refusalsNotJudged++;
        }
    }

    /** Whether the most that can have been charged still left room for every charge of the call. */
    private boolean roomFor(Dispatched call) {
        long needed = 0;
        for (Charge charge : call.charges) {
            Tally tally = tally(charge.key());
            long cost = charge.most() != FULL ? charge.most() : mostCost(tally);
            needed += cost;
            if (upper(tally) + cost > budget) {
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
        if (missesUnknown) {
            return 1;
        }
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
                // A call that was made has been reported; one that was not may still have been charged.
                if (outcome.sourceStatuses().containsValue("RESOLVER_FAILED")) {
                    add(charge.key(), 1, 1);
                }
                continue;
            }
            add(charge.key(), mayHaveRead, 1);
            change(charge.key(), tally -> tally.answered += read);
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
            scope.mayBe += tally.served + tally.resolved + tally.ambiguous;
            most = Math.max(most, reads);
            if (notJudged != null) {
                continue;
            }
            long mayBe = fromSources ? tally.served + tally.resolved + tally.ambiguous : upper(tally);
            if (reads + tally.resolved > budget) {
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
                listed(lateScopesNotJudged), notJudged, resolverCalls);
    }

    private Subjects listed(TreeSet<String> names) {
        return notJudged != null ? null : new Subjects(names.size(), names.stream().limit(MAX_LISTED).toList());
    }
}
