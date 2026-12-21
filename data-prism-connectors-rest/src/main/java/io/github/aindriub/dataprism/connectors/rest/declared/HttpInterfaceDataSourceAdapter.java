package io.github.aindriub.dataprism.connectors.rest.declared;

import io.github.aindriub.dataprism.core.correlation.ExternalCorrelationId;
import io.github.aindriub.dataprism.core.spi.DataRequest;
import io.github.aindriub.dataprism.core.spi.DataSourceAdapter;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.converter.HttpMessageNotWritableException;
import org.springframework.web.client.HttpClientErrorException;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.util.function.BiFunction;
import java.util.function.BooleanSupplier;
import java.util.function.Function;

/**
 * Calls the one exchange method of a Spring HTTP interface with the subject id. As for the configured REST
 * adapter, a 404 is "no data" (null, no breaker failure) and any other failure propagates to the fan-out.
 */
final class HttpInterfaceDataSourceAdapter<T> implements DataSourceAdapter<T> {

    private static final Logger LOG = LoggerFactory.getLogger(HttpInterfaceDataSourceAdapter.class);

    private final String name;
    private final Class<T> responseType;
    private final BiFunction<String, ExternalCorrelationId, Object> proxies;
    private final Method exchange;
    private final Function<String, Object> argument;
    private final BooleanSupplier stillWorks;

    HttpInterfaceDataSourceAdapter(String name, Class<T> responseType, Method exchange,
            Function<String, Object> argument, BiFunction<String, ExternalCorrelationId, Object> proxies,
            BooleanSupplier stillWorks) {
        this.name = name;
        this.responseType = responseType;
        this.exchange = exchange;
        this.argument = argument;
        this.proxies = proxies;
        this.stillWorks = stillWorks;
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
        Object arg = argumentFor(request.subjectId());
        try {
            // A client built for this call alone, whose guard watches this call's subject and correlation values.
            Object target = proxies.apply(request.subjectId(), request.context().externalCorrelationId().orElse(null));
            return responseType.cast(exchange.invoke(target, arg));
        } catch (InvocationTargetException failure) {
            if (failure.getCause() instanceof HttpClientErrorException.NotFound) {
                // Names the source, never the subject.
                LOG.debug("source {} holds no record for the requested subject", name);
                return null;
            }
            // Writing the application's record as the body is the last step before sending.
            if (failure.getCause() instanceof HttpMessageNotWritableException && recordBody()
                    && stillWorks.getAsBoolean()) {
                throw subjectRefused();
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

    /** A request record whose constructor rejects this subject is a refusal; any other Error stays a failure. */
    private Object argumentFor(String subject) {
        try {
            return argument.apply(subject);
        } catch (IllegalStateException failure) {
            if (failure.getCause() instanceof InvocationTargetException thrown
                    && (thrown.getCause() instanceof Exception || thrown.getCause() instanceof StackOverflowError)
                    && stillWorks.getAsBoolean()) {
                throw subjectRefused();
            }
            throw failure;
        }
    }

    private boolean recordBody() {
        return exchange.getParameterTypes()[0].isRecord();
    }

    /** No cause and a fixed sentence: the application's message may carry the subject. */
    private RuntimeException subjectRefused() {
        return DeclaredSourceRefusal.atCall(DeclaredSourceRefusal.SOURCE_SUBJECT_NOT_ALLOWED,
                "source " + name + " cannot be asked about this subject; its request record rejected it");
    }
}
