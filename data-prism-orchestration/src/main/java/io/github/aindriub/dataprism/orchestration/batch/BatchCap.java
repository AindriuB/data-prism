package io.github.aindriub.dataprism.orchestration.batch;

import java.util.List;
import java.util.OptionalInt;

/**
 * Where the batch response cap cuts a batch.
 *
 * <p>Invariants:
 * <ul>
 * <li>The body measured is the whole one: the envelope, every entry, deferred ones included, and the commas.</li>
 * <li>Items are decided in input order, each with every later item counted as deferred, so the body that
 *     results from a cut was itself checked, and so is every shorter prefix: a later cut of the same entries,
 *     as the final scan makes, stays within the cap. Everything from the cut on is deferred.</li>
 * <li>The first item is never deferred: if it does not fit, it is refused, and if the body with it refused
 *     still does not fit, the call is refused. Every batch that answers has an item that is not deferred.</li>
 * <li>Items that are deferred already (never started) stay as they are; they are a suffix.</li>
 * </ul>
 */
public final class BatchCap {

    /** One item's entry, as each of the things it can leave as. */
    public interface Entry {

        /** What the item is so far. */
        BatchResponse.Outcome outcome();

        /** The bytes of its entry as it is so far. */
        long bytes();

        /** The bytes of its entry if the cap, or for an item never started the deadline, defers it. */
        long deferredBytes();

        /** Refuses the item with {@code RESPONSE_TOO_LARGE}; {@link #bytes} then answers for that entry. */
        void refuseTooLarge();
    }

    /** The bytes of the body without its entries, for these counts. */
    @FunctionalInterface
    public interface Envelope {
        long bytes(BatchResponse.Summary summary);
    }

    private BatchCap() {
    }

    /**
     * @return the index from which every item is deferred by the cap (the number of items if none is), or empty
     *         if the body does not fit even with the first item refused
     */
    public static OptionalInt cut(List<? extends Entry> entries, Envelope envelope, long cap) {
        for (int i = 0; i < entries.size(); i++) {
            Entry entry = entries.get(i);
            if (entry.outcome() == BatchResponse.Outcome.DEFERRED) {
                // Never started, so the rest were not either, and the last check counted them.
                break;
            }
            if (bytes(entries, i, envelope) <= cap) {
                continue;
            }
            if (i > 0) {
                return OptionalInt.of(i);
            }
            if (entry.outcome() == BatchResponse.Outcome.DONE) {
                entry.refuseTooLarge();
            }
            if (bytes(entries, 0, envelope) > cap) {
                return OptionalInt.empty();
            }
        }
        return OptionalInt.of(entries.size());
    }

    /** The body with the entries up to {@code last} as they are and every later one deferred. */
    private static long bytes(List<? extends Entry> entries, int last, Envelope envelope) {
        int done = 0;
        int refused = 0;
        int deferred = 0;
        long bytes = entries.size() - 1L;
        for (int i = 0; i < entries.size(); i++) {
            Entry entry = entries.get(i);
            BatchResponse.Outcome outcome = i <= last ? entry.outcome() : BatchResponse.Outcome.DEFERRED;
            switch (outcome) {
                case DONE -> done++;
                case REFUSED -> refused++;
                case DEFERRED -> deferred++;
            }
            long size = i <= last ? entry.bytes() : entry.deferredBytes();
            bytes = Long.MAX_VALUE - bytes < size ? Long.MAX_VALUE : bytes + size;
        }
        long around = envelope.bytes(new BatchResponse.Summary(done, refused, deferred));
        return Long.MAX_VALUE - bytes < around ? Long.MAX_VALUE : bytes + around;
    }
}
