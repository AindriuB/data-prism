package io.github.aindriub.dataprism.security;

import io.github.aindriub.dataprism.core.model.Capability;
import io.github.aindriub.dataprism.core.refusal.StartupRefusalException;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.catchThrowableOfType;

class SecurityPolicyTest {

    private static InputStream yaml(String body) {
        return new ByteArrayInputStream(body.getBytes(StandardCharsets.UTF_8));
    }

    @Test
    @DisplayName("a valid policy loads purposes and role capabilities")
    void loadsValidPolicy() {
        SecurityPolicy policy = SecurityPolicy.fromYaml(yaml("""
                purposes:
                  - fraud_investigation
                  - customer_support
                roles:
                  investigator:
                    - GET_ENTITY_CONTEXT
                    - COMPARE_ENTITY_SOURCES
                  admin:
                    - EXPOSE_SOURCE_NAMES
                role-sources:
                  investigator: ["*"]
                """));

        assertThat(policy.allowedPurposes()).containsExactlyInAnyOrder("fraud_investigation", "customer_support");
        assertThat(policy.roleCapabilities().get("investigator"))
                .containsExactlyInAnyOrder("GET_ENTITY_CONTEXT", "COMPARE_ENTITY_SOURCES");
        assertThat(policy.roleCapabilities().get("admin")).containsExactly("EXPOSE_SOURCE_NAMES");
    }

    @Test
    @DisplayName("an unknown top-level key fails at load, naming the key")
    void unknownTopLevelKeyFails() {
        assertThatThrownBy(() -> SecurityPolicy.fromYaml(yaml("""
                purposes: [fraud_investigation]
                rolez:
                  investigator: [GET_ENTITY_CONTEXT]
                """)))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("rolez");
    }

    @Test
    @DisplayName("an empty purpose list fails at load")
    void emptyPurposeListFails() {
        assertThatThrownBy(() -> SecurityPolicy.fromYaml(yaml("""
                purposes: []
                roles: {}
                """)))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("purposes");
    }

    @Test
    @DisplayName("a capability outside Capability.KNOWN fails at load, naming the entry")
    void unknownCapabilityFails() {
        assertThatThrownBy(() -> SecurityPolicy.fromYaml(yaml("""
                purposes: [fraud_investigation]
                roles:
                  investigator:
                    - GET_ENTITY_CONTEXT
                    - DELETE_EVERYTHING
                """)))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("DELETE_EVERYTHING")
                .hasMessageContaining("investigator");
    }

    @Test
    @DisplayName("capabilitiesFor is the union of the given roles' mapped capabilities")
    void capabilitiesForIsUnion() {
        SecurityPolicy policy = SecurityPolicy.fromYaml(yaml("""
                purposes: [fraud_investigation]
                roles:
                  investigator: [GET_ENTITY_CONTEXT]
                  reviewer: [COMPARE_ENTITY_SOURCES]
                role-sources:
                  investigator: ["*"]
                  reviewer: ["*"]
                """));

        assertThat(policy.capabilitiesFor(Set.of("investigator", "reviewer")))
                .containsExactlyInAnyOrder("GET_ENTITY_CONTEXT", "COMPARE_ENTITY_SOURCES");
    }

    @Test
    @DisplayName("an unmapped role contributes nothing and does not fail the call")
    void unmappedRoleContributesNothing() {
        SecurityPolicy policy = SecurityPolicy.fromYaml(yaml("""
                purposes: [fraud_investigation]
                roles:
                  investigator: [GET_ENTITY_CONTEXT]
                role-sources:
                  investigator: ["*"]
                """));

        assertThat(policy.capabilitiesFor(Set.of("investigator", "unknown-role")))
                .containsExactly("GET_ENTITY_CONTEXT");
    }

    private static void assertRefused(String yaml, String message) {
        assertThatThrownBy(() -> SecurityPolicy.fromYaml(yaml(yaml)))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage(message);
    }

    @Test
    @DisplayName("an unknown top-level key is refused with UNKNOWN_CONFIG_KEY")
    void unknownTopLevelKeyCode() {
        assertRefused("purposes: [p]\nextra: 1\n", "UNKNOWN_CONFIG_KEY: security policy has an unknown key 'extra'");
    }

    @Test
    @DisplayName("an unknown key longer than 64 characters is named cut to 64")
    void longUnknownKeyIsTruncated() {
        assertRefused("purposes: [p]\n" + "k".repeat(100) + ": 1\n",
                "UNKNOWN_CONFIG_KEY: security policy has an unknown key '" + "k".repeat(64) + "'");
    }

    @Test
    @DisplayName("a duplicate top-level key is refused with DUPLICATE_CONFIG_KEY")
    void duplicateTopLevelKey() {
        assertRefused("purposes: [first]\npurposes: [second]\n",
                "DUPLICATE_CONFIG_KEY: security policy has a duplicate key 'purposes'");
    }

    @Test
    @DisplayName("a duplicate role is refused with DUPLICATE_CONFIG_KEY, naming the path")
    void duplicateRole() {
        assertRefused("purposes: [p]\nroles:\n  r: [GET_ENTITY_CONTEXT]\n  r: [EXPOSE_SOURCE_NAMES]\n",
                "DUPLICATE_CONFIG_KEY: security policy has a duplicate key 'r' in roles");
    }

    @Test
    @DisplayName("a second YAML document is refused with TRAILING_CONFIG_CONTENT")
    void secondDocument() {
        assertThatThrownBy(() -> SecurityPolicy.fromYaml(yaml("purposes: [p]\n---\npurposes: [q]\n")))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageStartingWith("TRAILING_CONFIG_CONTENT: security policy ");
    }

    @Test
    @DisplayName("a purpose written as a number or boolean is refused with NON_STRING_CONFIG_SCALAR, without the value")
    void purposeMustBeAString() {
        assertRefused("purposes: [p, 12345]\n",
                "NON_STRING_CONFIG_SCALAR: security policy purposes[1] must be a quoted string");
        assertRefused("purposes: [true]\n",
                "NON_STRING_CONFIG_SCALAR: security policy purposes[0] must be a quoted string");
        assertThat(SecurityPolicy.fromYaml(yaml("purposes: [\"12345\", 010]\n")).allowedPurposes())
                .containsExactlyInAnyOrder("12345", "010");
    }

    @Test
    @DisplayName("a capability written as a number is refused with NON_STRING_CONFIG_SCALAR")
    void capabilityMustBeAString() {
        assertRefused("purposes: [p]\nroles:\n  r: [1]\n",
                "NON_STRING_CONFIG_SCALAR: security policy roles.r[0] must be a quoted string");
    }

    @Test
    @DisplayName("roles that are not a mapping, including an empty value, are refused with INVALID_CONFIG_SHAPE")
    void wrongShapedRoles() {
        assertRefused("purposes: [p]\nroles: [r]\n", "INVALID_CONFIG_SHAPE: security policy roles must be a mapping");
        assertRefused("purposes: [p]\nroles:\n", "INVALID_CONFIG_SHAPE: security policy roles must be a mapping");
    }

    @Test
    @DisplayName("a null-like purpose is refused with NULL_LIKE_CONFIG_SCALAR")
    void nullLikePurpose() {
        assertThatThrownBy(() -> SecurityPolicy.fromYaml(yaml("purposes: [Null]\n")))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageStartingWith("NULL_LIKE_CONFIG_SCALAR: security policy purposes[0] ");
    }

    @Test
    @DisplayName("an alias is refused with UNSUPPORTED_CONFIG_YAML")
    void aliasRefused() {
        assertThatThrownBy(() -> SecurityPolicy.fromYaml(yaml("purposes: &p [a]\nroles:\n  r: *p\n")))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageStartingWith("UNSUPPORTED_CONFIG_YAML: ");
    }

    @Test
    @DisplayName("an anchor on a scalar value is refused with UNSUPPORTED_CONFIG_YAML")
    void scalarAnchorRefused() {
        assertThatThrownBy(() -> SecurityPolicy.fromYaml(yaml("purposes: [&p a]\nroles: {}\n")))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageStartingWith("UNSUPPORTED_CONFIG_YAML: security policy uses an anchor at purposes[0];");
    }

    @Test
    @DisplayName("role-sources loads each role's patterns as written")
    void loadsRoleSources() {
        SecurityPolicy policy = SecurityPolicy.fromYaml(yaml("""
                purposes: [p]
                roles:
                  investigator: [GET_ENTITY_CONTEXT]
                role-sources:
                  investigator: ["orders", "crm-*"]
                """));

        assertThat(policy.roleSources()).containsOnlyKeys("investigator");
        assertThat(policy.roleSources().get("investigator")).containsExactlyInAnyOrder("orders", "crm-*");
    }

    @Test
    @DisplayName("a policy with no role needing a source loads without role-sources, with an empty map")
    void roleSourcesAreOptional() {
        assertThat(SecurityPolicy.fromYaml(yaml("purposes: [p]\n")).roleSources()).isEmpty();
    }

    @Test
    @DisplayName("role-sources that are not a mapping are refused with INVALID_CONFIG_SHAPE")
    void wrongShapedRoleSources() {
        String message = "INVALID_CONFIG_SHAPE: security policy role-sources must be a mapping";
        assertRefused("purposes: [p]\nrole-sources: [r]\n", message);
        assertRefused("purposes: [p]\nrole-sources:\n", message);
    }

    @Test
    @DisplayName("a role-sources entry that is not a list of texts is refused")
    void roleSourcesEntryMustBeAListOfTexts() {
        assertRefused("purposes: [p]\nrole-sources:\n  r: crm\n", "role 'r' sources must be a list");
        assertRefused("purposes: [p]\nrole-sources:\n  r: [1]\n",
                "NON_STRING_CONFIG_SCALAR: security policy role-sources.r[0] must be a quoted string");
    }

    private static StartupRefusalException refusal(Runnable build) {
        return catchThrowableOfType(StartupRefusalException.class, build::run);
    }

    private static StartupRefusalException refusalOfYaml(String body) {
        return refusal(() -> SecurityPolicy.fromYaml(yaml(body)));
    }

    private static StartupRefusalException refusalOf(Map<String, Set<String>> roles,
                                                     Map<String, Set<String>> roleSources) {
        return refusal(() -> new SecurityPolicy(Set.of("p"), roles, roleSources));
    }

    @Test
    @DisplayName("a 0.8 policy taken over unchanged is refused, naming the role and how to keep the 0.8 behaviour")
    void aPolicyOfVersion08IsRefused() {
        StartupRefusalException refused = refusalOfYaml("""
                purposes: [fraud_investigation]
                roles:
                  investigator: [GET_ENTITY_CONTEXT, COMPARE_ENTITY_SOURCES]
                  admin: [EXPOSE_SOURCE_NAMES]
                """);

        assertThat(refused.code()).isEqualTo("MISSING_ROLE_SOURCES");
        assertThat(refused).hasMessageContaining("investigator").hasMessageContaining("\"*\"")
                .hasMessageContaining("0.8");
    }

    @Test
    @DisplayName("an empty pattern list is refused as MISSING_ROLE_SOURCES, from a file and from Java")
    void anEmptyPatternListIsRefused() {
        assertThat(refusalOfYaml("purposes: [p]\nroles:\n  r: [FOLLOW]\nrole-sources:\n  r: []\n").code())
                .isEqualTo("MISSING_ROLE_SOURCES");
        assertThat(refusalOf(Map.of("r", Set.of("FOLLOW")), Map.of("r", Set.of())).code())
                .isEqualTo("MISSING_ROLE_SOURCES");
    }

    @Test
    @DisplayName("every capability other than EXPOSE_SOURCE_NAMES needs a pattern")
    void everyToolCapabilityNeedsAPattern() {
        for (String capability : Capability.KNOWN) {
            if (capability.equals(Capability.EXPOSE_SOURCE_NAMES)) {
                continue;
            }
            StartupRefusalException refused = refusalOf(
                    Map.of("r", Set.of(capability, Capability.EXPOSE_SOURCE_NAMES)), Map.of());

            assertThat(refused).as(capability).isNotNull();
            assertThat(refused.code()).as(capability).isEqualTo("MISSING_ROLE_SOURCES");
        }
    }

    @Test
    @DisplayName("one role with a pattern does not excuse another without one")
    void oneRoleWithoutAPatternIsNamed() {
        StartupRefusalException refused = refusalOf(
                Map.of("granted", Set.of("FOLLOW"), "forgotten", Set.of("FOLLOW")),
                Map.of("granted", Set.of("*")));

        assertThat(refused.code()).isEqualTo("MISSING_ROLE_SOURCES");
        assertThat(refused).hasMessageContaining("forgotten");
        assertThat(refused.where()).contains("forgotten");
    }

    @Test
    @DisplayName("role-sources naming a role that roles lacks is refused as INVALID_SOURCE_ROLE")
    void sourcesForAnUnknownRole() {
        assertThat(refusalOfYaml("purposes: [p]\nrole-sources:\n  ghost: [\"*\"]\n").code())
                .isEqualTo("INVALID_SOURCE_ROLE");
        StartupRefusalException refused = refusalOf(Map.of("r", Set.of("FOLLOW")),
                Map.of("r", Set.of("*"), "ghost", Set.of("*")));
        assertThat(refused.code()).isEqualTo("INVALID_SOURCE_ROLE");
        assertThat(refused).hasMessageContaining("ghost");
    }

    @Test
    @DisplayName("role-sources for a role with no tool capability is refused as INVALID_SOURCE_ROLE")
    void sourcesForARoleThatCallsNoTool() {
        assertThat(refusalOf(Map.of("r", Set.of(Capability.EXPOSE_SOURCE_NAMES)), Map.of("r", Set.of("*"))).code())
                .isEqualTo("INVALID_SOURCE_ROLE");
        assertThat(refusalOf(Map.of("r", Set.of()), Map.of("r", Set.of("*"))).code())
                .isEqualTo("INVALID_SOURCE_ROLE");
        assertThat(refusalOfYaml("purposes: [p]\nroles:\n  r: [EXPOSE_SOURCE_NAMES]\nrole-sources:\n  r: []\n")
                .code()).isEqualTo("INVALID_SOURCE_ROLE");
    }

    @Test
    @DisplayName("a role that only exposes source names needs no pattern")
    void exposingNamesNeedsNoPattern() {
        SecurityPolicy policy = new SecurityPolicy(Set.of("p"),
                Map.of("admin", Set.of(Capability.EXPOSE_SOURCE_NAMES)), Map.of());

        assertThat(policy.roleSources()).isEmpty();
    }

    @Test
    @DisplayName("a pattern outside the grammar is refused as INVALID_SOURCE_PATTERN, untrimmed and never shown, "
            + "from a file and from Java")
    void patternOutsideGrammarRefused() {
        for (String bad : List.of(" crm-zz", "crm-zz ", "*crm-zz", "crm-zz**", "Crm-zz", "crm-zz?", "")) {
            StartupRefusalException fromFile = refusalOfYaml(
                    "purposes: [p]\nroles:\n  r: [FOLLOW]\nrole-sources:\n  r: [\"" + bad + "\"]\n");
            StartupRefusalException fromJava = refusalOf(Map.of("r", Set.of("FOLLOW")),
                    Map.of("r", Set.of("*", bad)));

            for (StartupRefusalException refused : List.of(fromFile, fromJava)) {
                assertThat(refused.code()).as(bad).isEqualTo("INVALID_SOURCE_PATTERN");
                if (!bad.isEmpty()) {
                    assertThat(refused.getMessage() + refused.where()).doesNotContain(bad);
                }
                assertThat(refused).hasNoCause();
            }
        }
    }
}
