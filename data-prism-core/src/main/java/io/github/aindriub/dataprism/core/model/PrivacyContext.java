package io.github.aindriub.dataprism.core.model;

import java.time.Instant;
import java.util.Objects;

/**
 * The scope every transformation happens inside.
 *
 * <p>Nothing here comes from the caller. Scope, purpose and profile are derived
 * from the authenticated session; a tool argument claiming any of them is
 * ignored and audited. S0 hardcodes one context — deriving it from
 * authentication is S8.
 */
public record PrivacyContext(
        String scopeId,
        PrivacyScopeType scopeType,
        String redactionProfile,
        String purpose,
        Instant expiresAt,
        PseudonymisationVersion pseudonymisationVersion) {

    public PrivacyContext {
        Objects.requireNonNull(scopeId, "scopeId");
        Objects.requireNonNull(scopeType, "scopeType");
        Objects.requireNonNull(redactionProfile, "redactionProfile");
        Objects.requireNonNull(pseudonymisationVersion, "pseudonymisationVersion");
        if (scopeId.isBlank()) {
            throw new IllegalArgumentException("scopeId must not be blank");
        }
        // '|' separates the scope id from the rest of the pseudonym HMAC input.
        if (scopeId.indexOf('|') >= 0) {
            throw new IllegalArgumentException("scopeId must not contain '|'");
        }
    }

    public boolean expired(Instant now) {
        return expiresAt != null && !expiresAt.isAfter(now);
    }
}
