package io.github.aindriub.dataprism.security;

import io.github.aindriub.dataprism.core.model.Capability;
import io.github.aindriub.dataprism.core.model.SourceGrant;
import io.github.aindriub.dataprism.core.model.StrictYaml;
import io.github.aindriub.dataprism.core.refusal.StartupRefusalException;

import java.io.InputStream;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * The allowed purposes, the role-to-capability map and the role-to-source-pattern
 * map (see {@link SourceGrant}), loaded once at startup.
 *
 * <p>Hand-parsed from a generic map, matching {@code core.policy.PrivacyProfiles}'s
 * house style: an unknown top-level key, an empty purpose list or a capability
 * outside {@link Capability#KNOWN} is a startup failure naming the offending
 * entry, never a policy that is silently narrower than the file claims.
 *
 * <p>Every role with a capability other than {@link Capability#EXPOSE_SOURCE_NAMES} names at least one source
 * pattern: a policy without them would start and answer nothing. A policy that breaks this is refused with a
 * {@link StartupRefusalException} ({@code MISSING_ROLE_SOURCES}, {@code INVALID_SOURCE_ROLE} or
 * {@code INVALID_SOURCE_PATTERN}).
 */
public record SecurityPolicy(Set<String> allowedPurposes, Map<String, Set<String>> roleCapabilities,
        Map<String, Set<String>> roleSources) {

    private static final String KIND = "security policy";
    private static final Set<String> TOP_LEVEL_KEYS = Set.of("purposes", "roles", "role-sources");

    public SecurityPolicy {
        Objects.requireNonNull(allowedPurposes, "allowedPurposes");
        Objects.requireNonNull(roleCapabilities, "roleCapabilities");
        allowedPurposes = Set.copyOf(allowedPurposes);
        Map<String, Set<String>> copy = new LinkedHashMap<>();
        roleCapabilities.forEach((role, capabilities) -> copy.put(role, Set.copyOf(capabilities)));
        roleCapabilities = Map.copyOf(copy);
        Objects.requireNonNull(roleSources, "roleSources");
        Map<String, Set<String>> sources = new LinkedHashMap<>();
        roleSources.forEach((role, patterns) -> sources.put(role, patternsOf(role, patterns)));
        roleSources = Map.copyOf(sources);
        requireSourcesForToolRoles(roleCapabilities, roleSources);
    }

    private static Set<String> patternsOf(String role, Set<String> patterns) {
        try {
            return SourceGrant.of(patterns == null ? Set.of() : patterns).patterns();
        } catch (IllegalArgumentException outsideGrammar) {
            // The grant's message states the grammar and never the pattern.
            throw refusal("INVALID_SOURCE_PATTERN", role,
                    "role-sources." + StrictYaml.shown(role) + ": " + outsideGrammar.getMessage());
        }
    }

    private static void requireSourcesForToolRoles(Map<String, Set<String>> roles,
                                                   Map<String, Set<String>> sources) {
        sources.keySet().stream().sorted()
                .filter(role -> !callsATool(roles.get(role)))
                .findFirst().ifPresent(role -> {
                    throw refusal("INVALID_SOURCE_ROLE", role, "role-sources names role '" + StrictYaml.shown(role)
                            + "', which roles does not give any capability that uses a source");
                });
        roles.keySet().stream().sorted()
                .filter(role -> callsATool(roles.get(role)) && sources.getOrDefault(role, Set.of()).isEmpty())
                .findFirst().ifPresent(role -> {
                    throw refusal("MISSING_ROLE_SOURCES", role, "role '" + StrictYaml.shown(role)
                            + "' has no source pattern in role-sources; a source that no pattern matches is denied, "
                            + "and \"*\" keeps the 0.8 behaviour of every source");
                });
    }

    private static boolean callsATool(Set<String> capabilities) {
        return capabilities != null && capabilities.stream()
                .anyMatch(capability -> !Capability.EXPOSE_SOURCE_NAMES.equals(capability));
    }

    private static StartupRefusalException refusal(String code, String role, String detail) {
        return new StartupRefusalException(code, "role-sources, role " + StrictYaml.shown(role), detail);
    }

    /**
     * Exactly the union of the mapped capabilities of the given roles. A role
     * with no entry in {@link #roleCapabilities()} contributes nothing rather
     * than failing the call.
     */
    public Set<String> capabilitiesFor(Set<String> roles) {
        Objects.requireNonNull(roles, "roles");
        Set<String> out = new LinkedHashSet<>();
        for (String role : roles) {
            out.addAll(roleCapabilities.getOrDefault(role, Set.of()));
        }
        return Set.copyOf(out);
    }

    public static SecurityPolicy fromYaml(InputStream in) {
        Map<String, Object> root = StrictYaml.readMapping(in, KIND);
        if (root == null) {
            throw new IllegalArgumentException("security policy file is empty");
        }
        StrictYaml.requireOnlyKeys(root.keySet(), TOP_LEVEL_KEYS, KIND);

        return new SecurityPolicy(purposes(root.get("purposes")),
                root.containsKey("roles") ? roles(root.get("roles")) : Map.of(),
                root.containsKey("role-sources") ? roleSources(root.get("role-sources")) : Map.of());
    }

    private static Set<String> purposes(Object node) {
        if (!(node instanceof List<?> list) || list.isEmpty()) {
            throw new IllegalArgumentException("security policy has no purposes");
        }
        Set<String> out = new LinkedHashSet<>();
        for (int i = 0; i < list.size(); i++) {
            String purpose = StrictYaml.text(list.get(i), KIND + " purposes[" + i + "]").trim();
            if (purpose.isBlank()) {
                throw new IllegalArgumentException("security policy has a blank purpose");
            }
            out.add(purpose);
        }
        return out;
    }

    private static Map<String, Set<String>> roles(Object node) {
        if (!(node instanceof Map<?, ?> map)) {
            throw new IllegalArgumentException(StrictYaml.INVALID_SHAPE + ": " + KIND + " roles must be a mapping");
        }
        Map<String, Set<String>> out = new LinkedHashMap<>();
        for (Map.Entry<?, ?> entry : map.entrySet()) {
            String role = String.valueOf(entry.getKey());
            if (!(entry.getValue() instanceof List<?> list)) {
                throw new IllegalArgumentException("role '" + role + "' capabilities must be a list");
            }
            Set<String> capabilities = new LinkedHashSet<>();
            for (int i = 0; i < list.size(); i++) {
                String capability = StrictYaml.text(list.get(i),
                        KIND + " roles." + StrictYaml.shown(role) + "[" + i + "]").trim();
                if (!Capability.KNOWN.contains(capability)) {
                    throw new IllegalArgumentException(
                            "role '" + role + "' names unknown capability '" + capability + "'");
                }
                capabilities.add(capability);
            }
            out.put(role, capabilities);
        }
        return out;
    }

    private static Map<String, Set<String>> roleSources(Object node) {
        if (!(node instanceof Map<?, ?> map)) {
            throw new IllegalArgumentException(
                    StrictYaml.INVALID_SHAPE + ": " + KIND + " role-sources must be a mapping");
        }
        Map<String, Set<String>> out = new LinkedHashMap<>();
        for (Map.Entry<?, ?> entry : map.entrySet()) {
            String role = String.valueOf(entry.getKey());
            if (!(entry.getValue() instanceof List<?> list)) {
                throw new IllegalArgumentException("role '" + role + "' sources must be a list");
            }
            Set<String> patterns = new LinkedHashSet<>();
            for (int i = 0; i < list.size(); i++) {
                patterns.add(StrictYaml.text(list.get(i),
                        KIND + " role-sources." + StrictYaml.shown(role) + "[" + i + "]"));
            }
            out.put(role, patterns);
        }
        return out;
    }
}
