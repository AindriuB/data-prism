package io.github.aindriub.dataprism.security;

import io.github.aindriub.dataprism.core.model.PrivacyScopeType;
import io.github.aindriub.dataprism.core.model.SourceGrant;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

class AuthorizationServiceTest {

    private static final ToolInvocation GET_ENTITY_CONTEXT =
            new ToolInvocation("get_entity_context", "GET_ENTITY_CONTEXT");

    private static SecurityPolicy policy(Map<String, Set<String>> roleCapabilities) {
        return new SecurityPolicy(Set.of("fraud_investigation"), roleCapabilities);
    }

    private static AuthenticatedCaller caller(Set<String> roles) {
        return new AuthenticatedCaller(
                "principal-1", "client-1", roles, "fraud_investigation", "case-1",
                Instant.parse("2030-01-01T00:00:00Z"));
    }

    @Test
    @DisplayName("capabilities are exactly the union of the caller's mapped roles")
    void capabilitiesAreUnionOfMappedRoles() {
        AuthorizationService service = new AuthorizationService(
                policy(Map.of(
                        "investigator", Set.of("GET_ENTITY_CONTEXT"),
                        "reviewer", Set.of("COMPARE_ENTITY_SOURCES"))),
                "DEFAULT", PrivacyScopeType.CASE, ClientAllowlist.unrestricted());

        AuthorizationDecision decision =
                service.authorize(caller(Set.of("investigator", "reviewer")), GET_ENTITY_CONTEXT);

        assertThat(decision.allowed()).isTrue();
        assertThat(decision.capabilities()).containsExactlyInAnyOrder("GET_ENTITY_CONTEXT", "COMPARE_ENTITY_SOURCES");
    }

    @Test
    @DisplayName("an unmapped role contributes nothing and does not fail the call")
    void unmappedRoleDoesNotFail() {
        AuthorizationService service = new AuthorizationService(
                policy(Map.of("investigator", Set.of("GET_ENTITY_CONTEXT"))),
                "DEFAULT", PrivacyScopeType.CASE, ClientAllowlist.unrestricted());

        AuthorizationDecision decision =
                service.authorize(caller(Set.of("investigator", "unmapped-role")), GET_ENTITY_CONTEXT);

        assertThat(decision.allowed()).isTrue();
        assertThat(decision.capabilities()).containsExactly("GET_ENTITY_CONTEXT");
    }

    @Test
    @DisplayName("a caller with no mapped role is denied with NO_CAPABILITIES")
    void noMappedRoleDeniesWithNoCapabilities() {
        AuthorizationService service = new AuthorizationService(
                policy(Map.of("investigator", Set.of("GET_ENTITY_CONTEXT"))),
                "DEFAULT", PrivacyScopeType.CASE, ClientAllowlist.unrestricted());

        AuthorizationDecision decision = service.authorize(caller(Set.of("stranger")), GET_ENTITY_CONTEXT);

        assertThat(decision.allowed()).isFalse();
        assertThat(decision.denialCode()).isEqualTo("NO_CAPABILITIES");
        assertThat(decision.capabilities()).isEmpty();
    }

    @Test
    @DisplayName("a caller lacking the invoked tool's capability is denied with TOOL_NOT_PERMITTED")
    void lackingToolCapabilityDeniesWithToolNotPermitted() {
        AuthorizationService service = new AuthorizationService(
                policy(Map.of("investigator", Set.of("COMPARE_ENTITY_SOURCES"))),
                "DEFAULT", PrivacyScopeType.CASE, ClientAllowlist.unrestricted());

        AuthorizationDecision decision = service.authorize(caller(Set.of("investigator")), GET_ENTITY_CONTEXT);

        assertThat(decision.allowed()).isFalse();
        assertThat(decision.denialCode()).isEqualTo("TOOL_NOT_PERMITTED");
        // There is no path back to a decision a denied caller could act on: capabilities is empty
        // even though the caller does hold COMPARE_ENTITY_SOURCES.
        assertThat(decision.capabilities()).isEmpty();
    }

    @Test
    @DisplayName("an allowed decision carries the configured privacy profile and scope type")
    void allowedDecisionCarriesProfileAndScopeType() {
        AuthorizationService service = new AuthorizationService(
                policy(Map.of("investigator", Set.of("GET_ENTITY_CONTEXT"))),
                "STRICT", PrivacyScopeType.CASE, ClientAllowlist.unrestricted());

        AuthorizationDecision decision = service.authorize(caller(Set.of("investigator")), GET_ENTITY_CONTEXT);

        assertThat(decision.privacyProfile()).isEqualTo("STRICT");
        assertThat(decision.scopeType()).isEqualTo(PrivacyScopeType.CASE);
        assertThat(decision.denialCode()).isNull();
    }

    @Test
    @DisplayName("a client outside the allowlist is denied CLIENT_NOT_ALLOWED even though its roles would be allowed")
    void clientOutsideAllowlistIsDenied() {
        AuthorizationService service = new AuthorizationService(
                policy(Map.of("investigator", Set.of("GET_ENTITY_CONTEXT"))), "DEFAULT", PrivacyScopeType.CASE,
                ClientAllowlist.of(Set.of("Client-1")));

        AuthorizationDecision decision = service.authorize(caller(Set.of("investigator")), GET_ENTITY_CONTEXT);

        assertThat(decision.allowed()).isFalse();
        assertThat(decision.denialCode()).isEqualTo("CLIENT_NOT_ALLOWED");
    }

    @Test
    @DisplayName("a client on the allowlist proceeds to the capability check")
    void clientOnAllowlistProceeds() {
        AuthorizationService service = new AuthorizationService(
                policy(Map.of("investigator", Set.of("GET_ENTITY_CONTEXT"))), "DEFAULT", PrivacyScopeType.CASE,
                ClientAllowlist.of(Set.of("client-1")));

        assertThat(service.authorize(caller(Set.of("investigator")), GET_ENTITY_CONTEXT).allowed()).isTrue();
    }

    @Test
    @DisplayName("usesClientAllowlist is true for an allowlist equal by value to the one the service was built with")
    void usesClientAllowlistIsByValue() {
        ClientAllowlist mine = ClientAllowlist.of(Set.of("client-1"));
        AuthorizationService service = new AuthorizationService(policy(Map.of()), "DEFAULT",
                PrivacyScopeType.CASE, mine);
        assertThat(service.usesClientAllowlist(mine)).isTrue();
        assertThat(service.usesClientAllowlist(ClientAllowlist.of(Set.of("client-1")))).isTrue();
        assertThat(service.usesClientAllowlist(ClientAllowlist.of(Set.of("client-2")))).isFalse();
        assertThat(service.usesClientAllowlist(ClientAllowlist.unrestricted())).isFalse();
        assertThat(service.usesClientAllowlist(null)).isFalse();
    }

    private static AuthorizationDecision decide(Set<String> roles) {
        SecurityPolicy policy = new SecurityPolicy(Set.of("fraud_investigation"),
                Map.of(
                        "investigator", Set.of("GET_ENTITY_CONTEXT"),
                        "senior", Set.of("GET_ENTITY_CONTEXT", "LIST_SOURCES"),
                        "auditor", Set.of("LIST_SOURCES")),
                Map.of(
                        "investigator", Set.of("public-*"),
                        "senior", Set.of("crm"),
                        "auditor", Set.of("hr-*"),
                        "unheld", Set.of("*")));
        return new AuthorizationService(policy, "DEFAULT", PrivacyScopeType.CASE, ClientAllowlist.unrestricted())
                .authorize(caller(roles), GET_ENTITY_CONTEXT);
    }

    @Test
    @DisplayName("the grant holds the patterns of a held role that grants the required capability")
    void grantComesFromTheGrantingRole() {
        assertThat(decide(Set.of("investigator")).sources().patterns()).containsExactly("public-*");
    }

    @Test
    @DisplayName("a held role without the required capability adds no pattern")
    void roleWithoutTheCapabilityAddsNothing() {
        AuthorizationDecision decision = decide(Set.of("investigator", "auditor"));

        assertThat(decision.sources().patterns()).containsExactly("public-*");
        assertThat(decision.capabilities()).containsExactlyInAnyOrder("GET_ENTITY_CONTEXT", "LIST_SOURCES");
    }

    @Test
    @DisplayName("the patterns of every granting role are joined")
    void grantingRolesAreJoined() {
        assertThat(decide(Set.of("investigator", "senior")).sources().patterns())
                .containsExactlyInAnyOrder("public-*", "crm");
    }

    @Test
    @DisplayName("a granting role with no role-sources entry gives the empty grant")
    void noEntryGivesNothing() {
        AuthorizationService service = new AuthorizationService(
                policy(Map.of("investigator", Set.of("GET_ENTITY_CONTEXT"))),
                "DEFAULT", PrivacyScopeType.CASE, ClientAllowlist.unrestricted());

        AuthorizationDecision decision = service.authorize(caller(Set.of("investigator")), GET_ENTITY_CONTEXT);

        assertThat(decision.allowed()).isTrue();
        assertThat(decision.sources()).isEqualTo(SourceGrant.none());
    }

    @Test
    @DisplayName("a denied decision holds the empty grant")
    void deniedHoldsNoGrant() {
        assertThat(decide(Set.of("auditor")).sources()).isEqualTo(SourceGrant.none());
    }
}
