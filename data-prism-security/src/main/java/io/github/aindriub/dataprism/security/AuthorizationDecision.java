package io.github.aindriub.dataprism.security;

import io.github.aindriub.dataprism.core.model.PrivacyScopeType;
import io.github.aindriub.dataprism.core.model.SourceGrant;

import java.util.Objects;
import java.util.Set;

/**
 * What one caller may do about one tool call. See docs/pack.md §50.
 *
 * <p>Deliberately cannot represent "denied but here are some capabilities
 * anyway": the compact constructor rejects a denied instance that carries
 * capabilities or a source grant, so there is no path back to a decision a caller could use
 * despite being refused.
 */
public record AuthorizationDecision(
        boolean allowed,
        String privacyProfile,
        PrivacyScopeType scopeType,
        Set<String> capabilities,
        String denialCode,
        SourceGrant sources) {

    public AuthorizationDecision {
        Objects.requireNonNull(capabilities, "capabilities");
        capabilities = Set.copyOf(capabilities);
        if (allowed && denialCode != null) {
            throw new IllegalArgumentException("an allowed decision must not carry a denialCode");
        }
        if (!allowed && !capabilities.isEmpty()) {
            throw new IllegalArgumentException("a denied decision must not carry capabilities");
        }
        Objects.requireNonNull(sources, "sources");
        if (!allowed && !sources.patterns().isEmpty()) {
            throw new IllegalArgumentException("a denied decision must not carry a source grant");
        }
    }

    /** A decision that permits no source. */
    public AuthorizationDecision(boolean allowed, String privacyProfile, PrivacyScopeType scopeType,
            Set<String> capabilities, String denialCode) {
        this(allowed, privacyProfile, scopeType, capabilities, denialCode, SourceGrant.none());
    }

    public static AuthorizationDecision denied(String denialCode) {
        Objects.requireNonNull(denialCode, "denialCode");
        return new AuthorizationDecision(false, null, null, Set.of(), denialCode, SourceGrant.none());
    }
}
