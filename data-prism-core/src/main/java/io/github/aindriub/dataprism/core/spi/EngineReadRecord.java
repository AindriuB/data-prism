package io.github.aindriub.dataprism.core.spi;

/**
 * A record whose class does not say which values are sensitive: only the {@link ScrubbingEngine} that reads it
 * knows, through {@link ScrubbingEngine#prohibitedValues}. An engine that does not answer for such a record
 * gets the whole call refused.
 */
public interface EngineReadRecord {
}
