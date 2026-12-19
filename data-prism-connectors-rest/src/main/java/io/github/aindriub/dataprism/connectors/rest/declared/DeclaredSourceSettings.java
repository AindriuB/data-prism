package io.github.aindriub.dataprism.connectors.rest.declared;

import org.springframework.boot.context.properties.bind.BindException;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.core.env.Environment;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.web.client.RestClient;

import java.net.URI;
import java.net.http.HttpClient;
import java.time.Duration;
import java.util.Locale;

import static io.github.aindriub.dataprism.connectors.rest.declared.DeclaredSourceRefusal.INVALID_SOURCE_TIMEOUT;
import static io.github.aindriub.dataprism.connectors.rest.declared.DeclaredSourceRefusal.INVALID_SOURCE_URL;
import static io.github.aindriub.dataprism.connectors.rest.declared.DeclaredSourceRefusal.UNSUPPORTED_SOURCE_SETTING;

/**
 * The {@code dataprism.sources.<name>} settings of one declared source. {@code base-url} and {@code timeout}
 * take effect on the generated adapter. {@code mtls} and {@code service-credential-reference} name key material
 * that no reviewed resolver exists to read, so a declared source that sets one refuses startup rather than
 * dialling without it. No configured value appears in a message.
 */
record DeclaredSourceSettings(URI baseUrl, Duration timeout) {

    private static final String FIXTURE_DEVELOPMENT = "dataprism.transport.fixture-development";

    static DeclaredSourceSettings bind(Environment environment, String name) {
        String prefix = "dataprism.sources." + name;
        Binder binder = Binder.get(environment);

        String rawUrl = string(binder, prefix + ".base-url", INVALID_SOURCE_URL);
        if (rawUrl == null || rawUrl.isBlank()) {
            throw DeclaredSourceRefusal.of(INVALID_SOURCE_URL, prefix + ".base-url must be set");
        }
        boolean fixture = binder.bind(FIXTURE_DEVELOPMENT, Boolean.class).orElse(false);
        URI baseUrl = baseUrl(rawUrl, prefix, fixture);

        Duration timeout;
        try {
            timeout = binder.bind(prefix + ".timeout", Duration.class).orElse(null);
        } catch (BindException e) {
            throw DeclaredSourceRefusal.of(INVALID_SOURCE_TIMEOUT, prefix + ".timeout is not a duration");
        }
        if (timeout == null || timeout.isZero() || timeout.isNegative()) {
            throw DeclaredSourceRefusal.of(INVALID_SOURCE_TIMEOUT, prefix + ".timeout must be set and positive");
        }

        for (String unsupported : new String[] {".service-credential-reference", ".mtls.key-reference",
                ".mtls.trust-reference"}) {
            String value = string(binder, prefix + unsupported, UNSUPPORTED_SOURCE_SETTING);
            if (value != null && !value.isBlank()) {
                throw DeclaredSourceRefusal.of(UNSUPPORTED_SOURCE_SETTING, prefix + unsupported
                        + " is not supported on a declared source: no reviewed resolver reads it");
            }
        }
        return new DeclaredSourceSettings(baseUrl, timeout);
    }

    private static String string(Binder binder, String property, String code) {
        try {
            return binder.bind(property, String.class).orElse(null);
        } catch (BindException e) {
            throw DeclaredSourceRefusal.of(code, property + " could not be read");
        }
    }

    /** The same rule as the starter's {@code trustedUri}: HTTPS, or loopback HTTP in fixture development. */
    private static URI baseUrl(String raw, String prefix, boolean fixture) {
        URI uri;
        try {
            uri = URI.create(raw);
        } catch (IllegalArgumentException e) {
            throw DeclaredSourceRefusal.of(INVALID_SOURCE_URL, prefix + ".base-url must be a URI");
        }
        String host = uri.getHost();
        boolean local = "localhost".equalsIgnoreCase(host) || "127.0.0.1".equals(host);
        String scheme = uri.getScheme() == null ? "" : uri.getScheme().toLowerCase(Locale.ROOT);
        if (host == null || uri.getUserInfo() != null || uri.getQuery() != null || uri.getFragment() != null
                || !(scheme.equals("https") || (fixture && local && scheme.equals("http")))) {
            throw DeclaredSourceRefusal.of(INVALID_SOURCE_URL, prefix + ".base-url must be an approved HTTPS base URI");
        }
        return uri;
    }

    /**
     * A client whose connect and read both stop at the timeout, and which follows no redirect. Its request
     * factory is wrapped in the {@link OutboundHeaderGuard}, the one check of what the source sends.
     */
    RestClient.Builder clientBuilder(String owner, String subjectHeader, String correlationHeader) {
        return RestClient.builder().requestFactory(guard(owner, subjectHeader, correlationHeader));
    }

    OutboundHeaderGuard guard(String owner, String subjectHeader, String correlationHeader) {
        HttpClient http = HttpClient.newBuilder().connectTimeout(timeout)
                .followRedirects(HttpClient.Redirect.NEVER).build();
        JdkClientHttpRequestFactory factory = new JdkClientHttpRequestFactory(http);
        factory.setReadTimeout(timeout);
        return new OutboundHeaderGuard(owner, factory, subjectHeader, correlationHeader, null, null);
    }
}
