package io.github.aindriub.dataprism.core.model;

import java.util.Collection;
import java.util.Objects;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * The source names one tool call may use, as patterns: a source name, a name prefix ending in one {@code *},
 * or {@code *} for every source. Matching is case-sensitive and trims nothing.
 */
public final class SourceGrant {

    // The source-name grammar of orchestration's SourceNames, copied: core may not depend on it.
    private static final Pattern GRAMMAR = Pattern.compile("\\*|[a-z][a-z0-9-]{0,63}\\*?");
    private static final SourceGrant NONE = new SourceGrant(Set.of());

    private final Set<String> patterns;

    private SourceGrant(Set<String> patterns) {
        this.patterns = patterns;
    }

    /** @throws IllegalArgumentException when a pattern is null or outside the grammar */
    public static SourceGrant of(Collection<String> patterns) {
        Objects.requireNonNull(patterns, "patterns");
        for (String pattern : patterns) {
            if (pattern == null || !GRAMMAR.matcher(pattern).matches()) {
                throw new IllegalArgumentException("a source pattern must be a source name "
                        + "[a-z][a-z0-9-]{0,63}, such a name followed by one '*', or '*'");
            }
        }
        return new SourceGrant(Set.copyOf(patterns));
    }

    /** The grant that permits no source. */
    public static SourceGrant none() {
        return NONE;
    }

    public Set<String> patterns() {
        return patterns;
    }

    public boolean permits(String source) {
        return source != null && patterns.stream().anyMatch(pattern -> matches(pattern, source));
    }

    private static boolean matches(String pattern, String source) {
        return pattern.endsWith("*")
                ? source.startsWith(pattern.substring(0, pattern.length() - 1))
                : source.equals(pattern);
    }

    @Override
    public boolean equals(Object other) {
        return other instanceof SourceGrant grant && patterns.equals(grant.patterns);
    }

    @Override
    public int hashCode() {
        return patterns.hashCode();
    }

    @Override
    public String toString() {
        return "SourceGrant" + patterns;
    }
}
