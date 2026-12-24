package io.github.aindriub.dataprism.connectors.rest;

import org.springframework.web.util.DefaultUriBuilderFactory;
import org.springframework.web.util.UriComponentsBuilder;

import java.net.URI;

/**
 * The rules for a request path: which templates are a path under base-url, and the dot-segment rule, with the same
 * verdicts as the interface route's guard.
 */
final class SourcePathCheck {

    private SourcePathCheck() {
    }

    /**
     * True if every request for {@code path}, which holds {@code {subject}} once, is under {@code baseUrl} and has
     * the subject as its one variable.
     */
    static boolean isUnderBaseUrl(URI baseUrl, String path) {
        String basePath = baseUrl.getRawPath();
        // With no '/' between them, the start of the path would join the last segment of base-url.
        boolean glued = !basePath.isEmpty() && !basePath.endsWith("/")
                && !path.startsWith("/") && !path.startsWith("?");
        int fragment = path.indexOf('#');
        // A leading "//" names a host, and a fragment is never sent.
        if (glued || path.startsWith("//") || fragment >= 0 && fragment < path.indexOf("{subject}")) {
            return false;
        }
        // A lone % is left to fail on each call, so it is not what the parser is asked about.
        String asked = path.replace("%", "%25");
        try {
            if (UriComponentsBuilder.fromUriString(asked).build().getScheme() != null) {
                return false;
            }
            // A fixed base: a base-url Spring cannot parse is not the path's fault.
            DefaultUriBuilderFactory spring = new DefaultUriBuilderFactory("https://base.invalid");
            String value = "subjectvalue";
            // Equal only if {subject} is the one thing Spring reads as a variable.
            return spring.expand(asked, value).equals(spring.expand(asked.replace("{subject}", value)));
        } catch (IllegalArgumentException e) {
            return false;
        }
    }

    /** True if any segment is "." or "..", after decoding %2E (either case) for this test only. */
    static boolean hasDotSegment(String rawPath) {
        if (rawPath == null) {
            return false;
        }
        for (String segment : rawPath.split("/", -1)) {
            String decoded = segment.replaceAll("(?i)%2e", ".");
            if (decoded.equals(".") || decoded.equals("..")) {
                return true;
            }
        }
        return false;
    }
}
