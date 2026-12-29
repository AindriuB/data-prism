package io.github.aindriub.dataprism.orchestration.bulk;

import io.github.aindriub.dataprism.orchestration.SourceOutcome;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Deque;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

/**
 * Counts how links ended, per target label and never across targets, and chooses which exceptions get a drill-in
 * link. Entries are added in ascending index, then item; the choice depends on nothing else.
 *
 * <p>Over the cap, the targets take turns in ascending label order; within a target its statuses take turns in
 * the order of {@link SourceOutcome.Status}, and within a status the lowest index goes first.
 */
public final class BulkTally {

    /** The two count keys that are no source status; neither is ever an exception. */
    public static final String SCOPE_READ_BUDGET = "SCOPE_READ_BUDGET";
    public static final String DEFERRED = "DEFERRED";

    private static final class Target {
        final Map<String, Integer> counts = new TreeMap<>();
        int truncated;
        final Map<SourceOutcome.Status, Deque<BulkFollowResponse.DrillIn>> wanted =
                new EnumMap<>(SourceOutcome.Status.class);

        /** This target's exceptions, its statuses taking turns. */
        Deque<BulkFollowResponse.DrillIn> inTurn() {
            Deque<BulkFollowResponse.DrillIn> ordered = new ArrayDeque<>();
            for (boolean more = true; more; ) {
                more = false;
                for (Deque<BulkFollowResponse.DrillIn> status : wanted.values()) {
                    if (!status.isEmpty()) {
                        ordered.add(status.poll());
                        more = true;
                    }
                }
            }
            return ordered;
        }
    }

    private final Set<String> asked;
    private final Map<String, Target> targets = new TreeMap<>();
    private int invalid;

    /** @param asked the statuses wanted as exceptions; empty means every status but {@code ANSWERED} */
    public BulkTally(Set<String> asked) {
        this.asked = Set.copyOf(asked);
    }

    public void invalid() {
        invalid++;
    }

    /** A link of this target had more keys than were read. */
    public void truncated(String target) {
        targets.computeIfAbsent(target, label -> new Target()).truncated++;
    }

    public void add(int index, Integer item, String status, String target, String link, String expiresAt) {
        Target counted = targets.computeIfAbsent(target, label -> new Target());
        counted.counts.merge(status, 1, Integer::sum);
        boolean wanted = asked.isEmpty() ? !SourceOutcome.Status.ANSWERED.name().equals(status)
                : asked.contains(status);
        if (wanted && !SCOPE_READ_BUDGET.equals(status) && !DEFERRED.equals(status)) {
            counted.wanted.computeIfAbsent(SourceOutcome.Status.valueOf(status), key -> new ArrayDeque<>())
                    .add(new BulkFollowResponse.DrillIn(index, item, status, target, link, expiresAt));
        }
    }

    public BulkFollowResponse answer(String correlationId, int requested, int maxExceptionLinks) {
        Map<String, Deque<BulkFollowResponse.DrillIn>> queues = new LinkedHashMap<>();
        targets.forEach((label, target) -> queues.put(label, target.inTurn()));
        List<BulkFollowResponse.DrillIn> chosen = new ArrayList<>();
        for (boolean more = true; more; ) {
            more = false;
            for (Deque<BulkFollowResponse.DrillIn> queue : queues.values()) {
                if (chosen.size() < maxExceptionLinks && !queue.isEmpty()) {
                    chosen.add(queue.poll());
                    more = true;
                }
            }
        }
        chosen.sort(Comparator.comparingInt(BulkFollowResponse.DrillIn::index)
                .thenComparing(BulkFollowResponse.DrillIn::item, Comparator.nullsFirst(Comparator.naturalOrder())));
        Map<String, BulkFollowResponse.TargetCounts> counts = new LinkedHashMap<>();
        boolean deferred = false;
        for (Map.Entry<String, Target> target : targets.entrySet()) {
            int omitted = queues.get(target.getKey()).size();
            deferred |= target.getValue().counts.containsKey(DEFERRED);
            counts.put(target.getKey(), new BulkFollowResponse.TargetCounts(target.getValue().counts,
                    omitted == 0 ? null : omitted,
                    target.getValue().truncated == 0 ? null : target.getValue().truncated));
        }
        return new BulkFollowResponse(correlationId, requested, counts, invalid == 0 ? null : invalid, chosen,
                deferred ? BulkFollowResponse.DeferredBy.DEADLINE : null);
    }
}
