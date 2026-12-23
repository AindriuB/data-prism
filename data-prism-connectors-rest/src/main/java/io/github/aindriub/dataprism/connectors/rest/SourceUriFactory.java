package io.github.aindriub.dataprism.connectors.rest;

import org.springframework.http.client.ClientHttpRequestFactory;
import org.springframework.web.util.DefaultUriBuilderFactory;
import org.springframework.web.util.UriUtils;

import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The URIs of one source. Spring builds them, and encodes the path of {@code base-url} a second time, so each
 * {@code %} there arrives as {@code %25}; that prefix is put back. Public only for the {@code declared} package.
 */
public final class SourceUriFactory {

    private static final Pattern ENCODED = Pattern.compile("%[0-9a-fA-F]{2}");

    private final DefaultUriBuilderFactory spring;
    private final URI base;
    /** The path of base-url as Spring writes it, and as it is to be sent. */
    private final String springPath;
    private final String sentPath;

    public SourceUriFactory(URI baseUrl) {
        Objects.requireNonNull(baseUrl, "baseUrl");
        this.spring = new DefaultUriBuilderFactory(baseUrl.toString());
        URI built = spring.builder().build();
        this.springPath = Objects.requireNonNullElse(built.getRawPath(), "");
        // Spring's own encoding of a non-ASCII character is never %25, so this undoes only the second encoding.
        this.sentPath = springPath.replace("%25", "%");
        this.base = withPath(built, sentPath);
    }

    /** base-url with its path as it is sent, which is what a request is to be compared with. */
    public URI base() {
        return base;
    }

    /**
     * The URI for a path template and a subject. A {@code %XX} of the template is sent as written; the subject is
     * always encoded whole, as one value.
     */
    public URI expand(String template, String subject) {
        Matcher encoded = ENCODED.matcher(template);
        if (!encoded.find()) {
            return asSent(spring.expand(template, subject));
        }
        // The subject is left out until the template's own %XX are back, so none of them can be taken from it.
        String mark = "xpMark";
        while (template.contains(mark) || base.toString().contains(mark)) {
            mark += "q";
        }
        // Each %XX stays, and is marked after: without its % Spring could read the text before a ':' as a scheme.
        List<String> kept = new ArrayList<>();
        StringBuilder marked = new StringBuilder();
        do {
            encoded.appendReplacement(marked, "$0" + mark + kept.size() + "z");
            kept.add(encoded.group().substring(1));
        } while (encoded.find());
        encoded.appendTail(marked);
        String uri = asSent(spring.expand(marked.toString(), mark + "s")).toString();
        for (int i = 0; i < kept.size(); i++) {
            uri = uri.replace("%25" + kept.get(i) + mark + i + "z", "%" + kept.get(i));
        }
        // The encoding Spring gives a URI variable: everything but the unreserved characters.
        return URI.create(uri.replace(mark + "s", UriUtils.encode(subject, StandardCharsets.UTF_8)));
    }

    /** For a client that lets Spring build its URIs: {@code next} is handed each one as it is to be sent. */
    public ClientHttpRequestFactory sending(ClientHttpRequestFactory next) {
        return (uri, method) -> next.createRequest(asSent(uri), method);
    }

    /** Only a URI on base-url's own host and port carries its path. */
    private URI asSent(URI uri) {
        String path = uri.getRawPath();
        if (springPath.equals(sentPath) || path == null || !path.startsWith(springPath)
                || uri.getHost() == null || !uri.getHost().equalsIgnoreCase(base.getHost())
                || uri.getPort() != base.getPort()) {
            return uri;
        }
        return withPath(uri, sentPath + path.substring(springPath.length()));
    }

    private static URI withPath(URI uri, String rawPath) {
        String query = uri.getRawQuery() == null ? "" : "?" + uri.getRawQuery();
        String fragment = uri.getRawFragment() == null ? "" : "#" + uri.getRawFragment();
        return URI.create(uri.getScheme() + "://" + uri.getRawAuthority() + rawPath + query + fragment);
    }
}
