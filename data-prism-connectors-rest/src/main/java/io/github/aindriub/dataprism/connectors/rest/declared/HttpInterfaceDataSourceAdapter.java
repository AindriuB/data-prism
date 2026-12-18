package io.github.aindriub.dataprism.connectors.rest.declared;

import io.github.aindriub.dataprism.core.spi.DataRequest;
import io.github.aindriub.dataprism.core.spi.DataSourceAdapter;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.web.client.HttpClientErrorException;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import io.github.aindriub.dataprism.core.correlation.ExternalCorrelationId;

import java.util.function.Function;

/**
 * Calls the one exchange method of a Spring HTTP interface with the subject id. As for the configured REST
 * adapter, a 404 is "no data" (null, no breaker failure) and any other failure propagates to the fan-out.
 */
final class HttpInterfaceDataSourceAdapter<T> implements DataSourceAdapter<T> {

    private static final Logger LOG = LoggerFactory.getLogger(HttpInterfaceDataSourceAdapter.class);

    private final String name;
    private final Class<T> responseType;
    private final Function<ExternalCorrelationId, Object> proxies;
    private final Object proxy;
    private final Method exchange;
    private final Function<String, Object> argument;

    HttpInterfaceDataSourceAdapter(String name, Class<T> responseType, Object proxy, Method exchange,
            Function<String, Object> argument, Function<ExternalCorrelationId, Object> proxies) {
        this.name = name;
        this.responseType = responseType;
        this.proxy = proxy;
        this.exchange = exchange;
        this.argument = argument;
        this.proxies = proxies;
        exchange.setAccessible(true);
    }

    @Override
    public String sourceName() {
        return name;
    }

    @Override
    public Class<T> responseType() {
        return responseType;
    }

    @Override
    public T fetch(DataRequest request) {
        Object arg = argument.apply(request.subjectId());
        try {
            // With a correlation header and an id, a proxy built for this call alone; otherwise the shared one.
            Object target = proxies == null ? proxy
                    : request.context().externalCorrelationId().map(proxies).orElse(proxy);
            return responseType.cast(exchange.invoke(target, arg));
        } catch (InvocationTargetException failure) {
            if (failure.getCause() instanceof HttpClientErrorException.NotFound) {
                // Names the source, never the subject.
                LOG.debug("source {} holds no record for the requested subject", name);
                return null;
            }
            if (failure.getCause() instanceof RuntimeException runtime) {
                throw runtime;
            }
            if (failure.getCause() instanceof Error error) {
                throw error;
            }
            throw new IllegalStateException("source " + name + " failed", failure.getCause());
        } catch (IllegalAccessException e) {
            throw new IllegalStateException("source " + name + " exchange method is not callable", e);
        }
    }
}
