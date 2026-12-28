package io.github.aindriub.dataprism.spring.boot;

import org.springframework.boot.context.properties.bind.Bindable;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.core.env.Environment;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Refuses a setting that is present but empty or blank. The binder turns such a value into null and keeps the
 * default, so the check reads the {@code Environment}: the bound object cannot tell empty from absent.
 */
final class EmptySettings {
    static final String TRANSPORT_MODE = "dataprism.transport.mode";
    private static final String IDENTITY_CACHE_TTL = "dataprism.hazelcast.identity-cache-ttl";

    /** Property name to the code it already refuses with. */
    static final Map<String, String> CODES = codes();

    private EmptySettings() {
    }

    private static Map<String, String> codes() {
        Map<String, String> codes = new LinkedHashMap<>();
        codes.put("dataprism.privacy.scope-lifetime", "INVALID_SCOPE_LIFETIME");
        codes.put("dataprism.limits.max-response-size", LimitsProperties.CODE);
        codes.put("dataprism.limits.per-source-timeout", LimitsProperties.CODE);
        codes.put("dataprism.limits.request-timeout", LimitsProperties.CODE);
        codes.put("dataprism.oversight.approval-ttl", "INVALID_OVERSIGHT_LIMIT");
        codes.put("dataprism.oversight.caller-rate-limit.requests", "INVALID_OVERSIGHT_LIMIT");
        codes.put("dataprism.oversight.caller-rate-limit.window", "INVALID_OVERSIGHT_LIMIT");
        codes.put("dataprism.reidentification.approval-ttl", "INVALID_OVERSIGHT_LIMIT");
        codes.put("dataprism.audit.retention", "AUDIT_RETENTION_BELOW_MINIMUM");
        codes.put("dataprism.audit.checkpoint.interval", "INVALID_AUDIT_CHECKPOINT_INTERVAL");
        codes.put("dataprism.audit.segment-max-size", "INVALID_AUDIT_SEGMENT_SIZE");
        codes.put("dataprism.hazelcast.lock-timeout", "INVALID_LOCK_TIMEOUT");
        codes.put("dataprism.hazelcast.approval-sweep-interval", "INVALID_APPROVAL_SWEEP_INTERVAL");
        codes.put("dataprism.hazelcast.approval-minimum-members", "INVALID_APPROVAL_QUORUM");
        codes.put("dataprism.hazelcast.member.port", "INVALID_CLUSTER_PORT");
        codes.put(IDENTITY_CACHE_TTL, "INVALID_HAZELCAST_TTL");
        codes.put(TRANSPORT_MODE, "INVALID_TRANSPORT");
        return java.util.Collections.unmodifiableMap(codes);
    }

    /** Refuses the first key of the table that is set but empty. */
    static void refuse(Environment environment) {
        CODES.keySet().forEach(key -> refuse(environment, key));
    }

    /** Refuses {@code key}, which must be in the table, if it is set but empty. Never repeats the value. */
    static void refuse(Environment environment, String key) {
        boolean empty = Binder.get(environment).bind(key, Bindable.of(String.class))
                .map(String::isBlank).orElse(false);
        if (empty) {
            // Any value of the identity cache TTL refuses, so giving it one is no remedy.
            throw new DataPrismConfigurationException(CODES.get(key), key + " is set but empty: "
                    + (IDENTITY_CACHE_TTL.equals(key) ? "remove it" : "give it a value or remove it"));
        }
    }
}
