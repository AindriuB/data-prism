package io.github.aindriub.dataprism.orchestration.truncation;

/** Why an array was cut; {@code RECORD_CAP} when both caps apply. */
public enum TruncationReason {
    RECORD_CAP,
    SIZE_CAP
}
