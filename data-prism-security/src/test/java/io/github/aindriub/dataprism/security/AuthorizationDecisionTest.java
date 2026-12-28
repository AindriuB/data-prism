package io.github.aindriub.dataprism.security;

import io.github.aindriub.dataprism.core.model.PrivacyScopeType;
import io.github.aindriub.dataprism.core.model.SourceGrant;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class AuthorizationDecisionTest {

    @Test
    @DisplayName("a denied decision cannot carry capabilities")
    void deniedDecisionRejectsCapabilities() {
        assertThatThrownBy(() -> new AuthorizationDecision(
                false, "DEFAULT", PrivacyScopeType.CASE, Set.of("GET_ENTITY_CONTEXT"), "TOOL_NOT_PERMITTED",
                SourceGrant.none()))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    @DisplayName("an allowed decision cannot carry a denialCode")
    void allowedDecisionRejectsDenialCode() {
        assertThatThrownBy(() -> new AuthorizationDecision(
                true, "DEFAULT", PrivacyScopeType.CASE, Set.of("GET_ENTITY_CONTEXT"), "TOOL_NOT_PERMITTED",
                SourceGrant.none()))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    @DisplayName("a denied decision holds the empty grant and cannot be built with another")
    void deniedDecisionRejectsGrant() {
        assertThat(AuthorizationDecision.denied("TOOL_NOT_PERMITTED").sources()).isEqualTo(SourceGrant.none());
        assertThatThrownBy(() -> new AuthorizationDecision(
                false, null, null, Set.of(), "TOOL_NOT_PERMITTED", SourceGrant.of(Set.of("crm"))))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("source grant");
    }
}
