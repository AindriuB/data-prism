package io.github.aindriub.dataprism.core.spi;

/**
 * One external system.
 *
 * <p>Declared in core so orchestration and MCP can depend on the contract while
 * the connector modules stay leaves that nothing imports. That is what keeps the
 * MCP layer unable to reach a source directly.
 */
public interface DataSourceAdapter<T> {

    String sourceName();

    Class<T> responseType();

    /**
     * Reads the record for one request, or returns {@code null} for none.
     *
     * <p>To refuse a call before anything is sent, throw {@link SourceCallRefusedException} with a code: the
     * source is reported {@code REFUSED} with that code and its circuit breaker is told nothing. Any other
     * exception is a failure of the source and counts toward its breaker.
     */
    T fetch(DataRequest request);

    /**
     * What this source holds, for the catalog. The default declares nothing, and the catalog
     * then generates a neutral description. Called once, at startup.
     */
    default SourceDescription description() {
        return SourceDescription.undeclared();
    }
}
