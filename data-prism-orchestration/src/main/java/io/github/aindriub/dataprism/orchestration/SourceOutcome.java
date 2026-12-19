package io.github.aindriub.dataprism.orchestration;

import java.time.Duration;

/**
 * What happened when one source was asked.
 *
 * <p>Every source produces one of these, including the ones that failed. A source
 * that timed out is data about the answer: the response is built from fewer
 * systems than intended, and a reader who cannot see that will read absence as
 * evidence rather than as a gap. Making the gap explicit is the same instinct as
 * the consistency findings — do not let the data look better than it is.
 *
 * @param detail a code or short reason, never a payload fragment. A downstream
 *               error message can carry the record that caused it
 */
public record SourceOutcome(String sourceName, Status status, Duration took, String detail) {

    public enum Status {
        /** The source answered with a record. */
        ANSWERED,
        /** The source answered, and has nothing for this subject. */
        NO_DATA,
        /** The source did not answer inside its timeout. */
        TIMED_OUT,
        /**
         * The source answered with an error. Also covers "not called: no call slot was free (detail
         * {@code UNAVAILABLE})".
         */
        FAILED,
        /** Not called: the source is failing and its breaker is open. */
        CIRCUIT_OPEN,
        /**
         * The source answered, and the answer was withheld: scrubbing or validating it refused. Nothing of
         * the record is returned. Also a call the adapter refused before sending, by throwing
         * {@code SourceCallRefusedException}: the detail is its code, and the breaker is told nothing. The
         * call itself is refused only when no source is left to answer.
         */
        REFUSED,
        /**
         * Only for a translated {@code follow}: the key resolver failed, so nothing was read. Never falls back
         * to a direct read or to the untranslated key.
         */
        RESOLVER_FAILED
    }

    public boolean answered() {
        return status == Status.ANSWERED;
    }

    /** Whether this counts against the source's failure streak. */
    public boolean failure() {
        return status == Status.TIMED_OUT || status == Status.FAILED;
    }

    /** This outcome, after its answer was refused by the privacy pipeline. */
    SourceOutcome refused() {
        return new SourceOutcome(sourceName, Status.REFUSED, took, detail);
    }

    public static SourceOutcome answered(String source, Duration took) {
        return new SourceOutcome(source, Status.ANSWERED, took, null);
    }

    public static SourceOutcome noData(String source, Duration took) {
        return new SourceOutcome(source, Status.NO_DATA, took, null);
    }
}
