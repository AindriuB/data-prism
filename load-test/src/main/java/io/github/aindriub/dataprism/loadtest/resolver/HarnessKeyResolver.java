package io.github.aindriub.dataprism.loadtest.resolver;

import io.github.aindriub.dataprism.core.spi.KeyNamespace;
import io.github.aindriub.dataprism.core.spi.KeyResolver;
import io.github.aindriub.dataprism.core.spi.ResolutionContext;

import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;

/**
 * The load-test harness's key resolver (task 263, D2): translates a {@code parcel-id} key into the one
 * {@code parcel-ref} key the synthetic sources of the second namespace answer, so the harness's own server issues
 * and follows translated links. It lives only in the harness's key-resolver jar, which the harness puts on its
 * server's {@code loader.path}; no packaged server or image carries it.
 */
public final class HarnessKeyResolver implements KeyResolver {

    public static final String FROM = "parcel-id";
    public static final String TO = "parcel-ref";
    static final String PREFIX = "ref-";

    /** The system property naming where each call is reported; unset, nothing is. */
    public static final String REPORT_PROPERTY = "dataprism.loadtest.resolver-report";

    private static final Duration REPORT_TIMEOUT = Duration.ofSeconds(1);

    private final String reportTo;
    private final HttpClient client;

    public HarnessKeyResolver() {
        this(System.getProperty(REPORT_PROPERTY),
                System.getProperty(REPORT_PROPERTY) == null ? null : HttpClient.newHttpClient());
    }

    public HarnessKeyResolver(String reportTo, HttpClient client) {
        this.reportTo = reportTo;
        this.client = client;
    }

    @Override
    public String name() {
        return "harness-parcel-ref";
    }

    @Override
    public KeyNamespace from() {
        return new KeyNamespace(FROM);
    }

    @Override
    public KeyNamespace to() {
        return new KeyNamespace(TO);
    }

    @Override
    public Resolution resolve(String key, ResolutionContext context, int maxResults) {
        report(key);
        return new Resolution(List.of(PREFIX + key), false);
    }

    /** Before the call returns, so the harness has the charge before the follow is answered. Never fails a call. */
    private void report(String key) {
        if (reportTo == null) {
            return;
        }
        try {
            client.send(HttpRequest.newBuilder(URI.create(reportTo + URLEncoder.encode(key, StandardCharsets.UTF_8)))
                    .timeout(REPORT_TIMEOUT).build(), HttpResponse.BodyHandlers.discarding());
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
        } catch (IOException | RuntimeException unreported) {
            // The result's resolverCalls then falls short of the translated follows answered.
        }
    }
}
