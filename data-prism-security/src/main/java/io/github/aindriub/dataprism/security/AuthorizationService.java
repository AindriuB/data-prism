package io.github.aindriub.dataprism.security;

import io.github.aindriub.dataprism.core.model.PrivacyScopeType;
import io.github.aindriub.dataprism.core.model.SourceGrant;

import java.util.LinkedHashSet;
import java.util.Objects;
import java.util.Set;

/**
 * Decides what an authenticated caller may do, from capabilities configured
 * per role in a {@link SecurityPolicy}.
 *
 * <p>{@code privacyProfile} and {@code scopeType} are fixed for one service
 * instance rather than selected per role: this slice does not vary the
 * redaction profile by who is asking, only by what they may do. See
 * docs/pack.md §50.
 */
public final class AuthorizationService {

    private final SecurityPolicy policy;
    private final String privacyProfile;
    private final PrivacyScopeType scopeType;
    private final ClientAllowlist clientAllowlist;

    public AuthorizationService(
            SecurityPolicy policy, String privacyProfile, PrivacyScopeType scopeType, ClientAllowlist clientAllowlist) {
        this.policy = Objects.requireNonNull(policy, "policy");
        this.privacyProfile = Objects.requireNonNull(privacyProfile, "privacyProfile");
        this.scopeType = Objects.requireNonNull(scopeType, "scopeType");
        this.clientAllowlist = Objects.requireNonNull(clientAllowlist, "clientAllowlist");
    }

    /**
     * True only when the allowlist this service applies equals {@code allowlist} by value (see
     * {@link ClientAllowlist}). Lets a wiring check tell a custom service built with the deployer's allowlist
     * from one that bypasses it.
     */
    public boolean usesClientAllowlist(ClientAllowlist allowlist) {
        return allowlist != null && clientAllowlist.equals(allowlist);
    }

    public AuthorizationDecision authorize(AuthenticatedCaller caller, ToolInvocation invocation) {
        Objects.requireNonNull(caller, "caller");
        Objects.requireNonNull(invocation, "invocation");

        if (!clientAllowlist.permits(caller.clientId())) {
            return AuthorizationDecision.denied("CLIENT_NOT_ALLOWED");
        }

        Set<String> capabilities = policy.capabilitiesFor(caller.roles());
        if (capabilities.isEmpty()) {
            return AuthorizationDecision.denied("NO_CAPABILITIES");
        }
        if (!capabilities.contains(invocation.requiredCapability())) {
            return AuthorizationDecision.denied("TOOL_NOT_PERMITTED");
        }
        return new AuthorizationDecision(true, privacyProfile, scopeType, capabilities, null,
                grantFor(caller.roles(), invocation.requiredCapability()));
    }

    // One role must grant both the tool's capability and the source, so other roles' patterns stay out.
    private SourceGrant grantFor(Set<String> roles, String requiredCapability) {
        Set<String> patterns = new LinkedHashSet<>();
        for (String role : roles) {
            if (policy.roleCapabilities().getOrDefault(role, Set.of()).contains(requiredCapability)) {
                patterns.addAll(policy.roleSources().getOrDefault(role, Set.of()));
            }
        }
        return SourceGrant.of(patterns);
    }
}
