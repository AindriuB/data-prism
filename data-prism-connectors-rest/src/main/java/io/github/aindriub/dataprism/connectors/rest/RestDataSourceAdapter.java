package io.github.aindriub.dataprism.connectors.rest;

import io.github.aindriub.dataprism.core.spi.DataRequest;
import io.github.aindriub.dataprism.core.spi.DataSourceAdapter;
import io.github.aindriub.dataprism.core.spi.SourceCallRefusedException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.RestClient;

import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.Objects;

/**
 * Fetches one entity from one HTTP source.
 *
 * <p>The URI is built from the configured base URL and path template with the
 * subject substituted as a URI variable, so Spring encodes it. A subject of
 * {@code ../../admin} becomes a single encoded path segment rather than a
 * traversal, and one containing {@code ?} or {@code #} cannot start a query or a
 * fragment. Spring leaves {@code .} alone, so a subject that is a whole segment
 * {@code .} or {@code ..} is refused before anything is sent, with
 * {@code SOURCE_PATH_NOT_ALLOWED}, and the source's circuit breaker gets no verdict.
 *
 * <p>The path of the base URL is sent as configured, and so is a {@code %XX} in the path template; only a
 * character a URI cannot carry is encoded.
 *
 * <p>A subject holding a lone surrogate would be sent as {@code ?}, so as a different subject. It is refused
 * the same way, with {@code SOURCE_SUBJECT_NOT_ALLOWED}.
 *
 * <p>A 404 is data, not a failure: it means this source holds nothing for this
 * subject, which is a legitimate and common answer when a person exists in some
 * systems and not others. Returning null lets the orchestrator record NO_DATA,
 * which does not count against the source's circuit breaker. Any other error is
 * allowed to propagate so the fan-out can time it, record it and open the breaker
 * if it keeps happening.
 */
public final class RestDataSourceAdapter<T> implements DataSourceAdapter<T> {

    private static final Logger LOG = LoggerFactory.getLogger(RestDataSourceAdapter.class);

    private final RestSource source;
    private final RestClient client;
    private final Class<T> responseType;
    private final SourceUriFactory uris;

    public RestDataSourceAdapter(RestSource source, RestClient client, Class<T> responseType) {
        this.source = Objects.requireNonNull(source, "source");
        Objects.requireNonNull(client, "client");
        // The adapter's own copy, so no caller changes: the interceptor is installed
        // here only when this source names a header.
        this.client = source.correlationHeader() == null
                ? client
                : client.mutate()
                        .requestInterceptor(new OutboundCorrelationInterceptor(source.correlationHeader()))
                        .build();
        this.responseType = Objects.requireNonNull(responseType, "responseType");
        this.uris = new SourceUriFactory(source.baseUrl());
    }

    /**
     * The URI this adapter would call for a subject.
     *
     * <p>Package-private so the encoding can be tested directly. The property
     * worth testing is not that a normal id works but that a hostile one cannot
     * escape: the subject is a single URI variable, so traversal, an injected
     * query string and a swapped host all become one encoded path segment. The
     * exception is a whole-segment {@code .} or {@code ..}: this method returns it,
     * and {@link #fetch} refuses it with {@code SOURCE_PATH_NOT_ALLOWED}.
     */
    URI uriFor(String subjectId) {
        return uris.expand(source.pathTemplate(), subjectId);
    }

    @Override
    public String sourceName() {
        return source.name();
    }

    @Override
    public Class<T> responseType() {
        return responseType;
    }

    @Override
    public T fetch(DataRequest request) {
        Objects.requireNonNull(request, "request");
        // Checked on the subject itself: once encoded, a replaced character looks like a real "?".
        if (!StandardCharsets.UTF_8.newEncoder().canEncode(request.subjectId())) {
            throw new SourceCallRefusedException("SOURCE_SUBJECT_NOT_ALLOWED",
                    "source " + source.name() + " cannot be asked about this subject; it is not well-formed text");
        }
        try {
            URI uri = uriFor(request.subjectId());
            if (SourcePathCheck.hasDotSegment(uri.getRawPath())) {
                // Names the source only: neither the subject nor the path is carried.
                throw new SourceCallRefusedException("SOURCE_PATH_NOT_ALLOWED",
                        "source " + source.name() + " refused a request path with a dot segment");
            }
            RestClient.RequestHeadersSpec<?> call = client.get().uri(uri);
            if (source.correlationHeader() != null) {
                // A per-request attribute, not ambient state: fetches run concurrently.
                request.context().externalCorrelationId()
                        .ifPresent(id -> call.attribute(OutboundCorrelationInterceptor.ATTRIBUTE, id));
            }
            return call.retrieve()
                    .body(responseType);
        } catch (HttpClientErrorException.NotFound absent) {
            // Names the source and never the subject: a subject id in a log line
            // is the operational metadata the specification asks us to protect.
            LOG.debug("source {} holds no record for the requested subject", source.name());
            return null;
        }
    }
}
