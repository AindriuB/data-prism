package io.github.aindriub.dataprism.spring.boot;

import io.github.aindriub.dataprism.core.model.StrictYaml;
import org.springframework.boot.context.properties.bind.Bindable;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.boot.context.properties.source.ConfigurationPropertyName;
import org.springframework.boot.context.properties.source.ConfigurationPropertySource;
import org.springframework.boot.context.properties.source.ConfigurationPropertySources;
import org.springframework.boot.context.properties.source.ConfigurationPropertyState;
import org.springframework.boot.context.properties.source.IterableConfigurationPropertySource;
import org.springframework.core.env.Environment;

import java.lang.reflect.Method;
import java.lang.reflect.ParameterizedType;
import java.lang.reflect.RecordComponent;
import java.lang.reflect.Type;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Refuses a setting that is present but empty or blank, and a section that is empty above a setting. The binder
 * turns such a value into null and keeps the default, so the check reads the {@code Environment}: the bound
 * object cannot tell empty from absent.
 */
final class EmptySettings {
    static final String TRANSPORT_MODE = "dataprism.transport.mode";
    private static final String IDENTITY_CACHE_TTL = "dataprism.hazelcast.identity-cache-ttl";

    /** Property name to the code it already refuses with. */
    static final Map<String, String> CODES = codes();

    private static final ConfigurationPropertyName ROOT = ConfigurationPropertyName.of("dataprism");

    /** The sections bound to one object each, those of map entries aside. */
    private static final Set<ConfigurationPropertyName> OBJECT_SECTIONS = objectSections();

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

    /** Refuses the first section that hides a setting, then the first key of the table that is set but empty. */
    static void refuse(Environment environment) {
        refuseHidingSections(environment);
        CODES.keySet().forEach(key -> refuse(environment, key));
    }

    /** Refuses {@code key}, which must be in the table, if it is set but empty. Never repeats the value. */
    static void refuse(Environment environment, String key) {
        if (blank(Binder.get(environment), ConfigurationPropertyName.of(key))) {
            // Any value of the identity cache TTL refuses, so giving it one is no remedy.
            throw new DataPrismConfigurationException(CODES.get(key), key + " is set but empty: "
                    + (IDENTITY_CACHE_TTL.equals(key) ? "remove it" : "give it a value or remove it"));
        }
    }

    /**
     * Whether {@code name} is an empty object section, which is to be bound as if absent: the binder fails on
     * one that has no setter. Ask only after {@link #refuse(Environment)}, so nothing is below it.
     */
    static boolean emptyObjectSection(Environment environment, ConfigurationPropertyName name) {
        return OBJECT_SECTIONS.contains(name) && blank(Binder.get(environment), name);
    }

    private static boolean blank(Binder binder, ConfigurationPropertyName name) {
        // As Object, so that a typed value is not converted: only text or an empty collection is empty.
        return binder.bind(name, Bindable.of(Object.class))
                .map(value -> value instanceof CharSequence text && text.toString().isBlank()
                        || value instanceof Collection<?> items && items.isEmpty())
                .orElse(false);
    }

    /** The binder binds nothing below an empty section, whichever source the values below it come from. */
    private static void refuseHidingSections(Environment environment) {
        List<ConfigurationPropertySource> sources = new ArrayList<>();
        ConfigurationPropertySources.get(environment).forEach(sources::add);
        Set<ConfigurationPropertyName> sections = new LinkedHashSet<>();
        Set<ConfigurationPropertyName> settings = new LinkedHashSet<>();
        collect(DataPrismProperties.class, ROOT, sources, sections, settings);
        Binder binder = Binder.get(environment);
        for (ConfigurationPropertyName section : sections) {
            if (blank(binder, section) && hasBelow(section, settings, sources)) {
                throw new DataPrismConfigurationException(StrictYaml.INVALID_SHAPE, section
                        + " is set but empty, which hides the settings below it: remove it, or write them under it");
            }
        }
    }

    private static boolean hasBelow(ConfigurationPropertyName section, Set<ConfigurationPropertyName> settings,
            List<ConfigurationPropertySource> sources) {
        return sources.stream()
                .anyMatch(source -> source.containsDescendantOf(section) == ConfigurationPropertyState.PRESENT)
                // A source that cannot be listed answers UNKNOWN above, so it is asked for each known setting.
                || settings.stream().filter(section::isAncestorOf).anyMatch(
                        name -> sources.stream().anyMatch(source -> source.getConfigurationProperty(name) != null));
    }

    /**
     * Walks what {@code type} binds at {@code name}: every object, map and list of objects is a section, and
     * everything else a setting. The names of map entries and list elements are those the sources set.
     */
    private static void collect(Type type, ConfigurationPropertyName name, List<ConfigurationPropertySource> sources,
            Set<ConfigurationPropertyName> sections, Set<ConfigurationPropertyName> settings) {
        if (type instanceof ParameterizedType generic) {
            boolean map = Map.class.isAssignableFrom((Class<?>) generic.getRawType());
            Type element = generic.getActualTypeArguments()[map ? 1 : 0];
            // A list of plain values is one setting: an empty one overrides by source precedence, as any value does.
            if (map || isObject(element)) {
                sections.add(name);
            }
            if (!map) {
                settings.add(name);
                settings.add(name.append("[0]"));
            }
            if (element instanceof ParameterizedType || isObject(element)) {
                children(name, sources).forEach(
                        child -> collect(element, child, sources, sections, settings));
            }
        } else if (isObject(type)) {
            sections.add(name);
            properties((Class<?>) type).forEach(
                    (property, bound) -> collect(bound, name.append(property), sources, sections, settings));
        } else {
            settings.add(name);
        }
    }

    private static Set<ConfigurationPropertyName> children(ConfigurationPropertyName name,
            List<ConfigurationPropertySource> sources) {
        Set<ConfigurationPropertyName> children = new LinkedHashSet<>();
        for (ConfigurationPropertySource source : sources) {
            if (source instanceof IterableConfigurationPropertySource listed) {
                listed.stream().filter(name::isAncestorOf)
                        .forEach(below -> children.add(below.chop(name.getNumberOfElements() + 1)));
            }
        }
        return children;
    }

    private static boolean isObject(Type type) {
        return type instanceof Class<?> c && !c.isEnum() && c.getPackageName().startsWith("io.github.aindriub.");
    }

    /** Dashed property name to declared type, for a record or a JavaBean. */
    private static Map<String, Type> properties(Class<?> type) {
        Map<String, Type> properties = new LinkedHashMap<>();
        if (type.isRecord()) {
            for (RecordComponent component : type.getRecordComponents()) {
                properties.put(dashed(component.getName()), component.getGenericType());
            }
            return properties;
        }
        for (Method method : type.getMethods()) {
            String name = method.getName();
            if (method.getDeclaringClass() == Object.class) {
                continue;
            }
            if (method.getParameterCount() == 0 && (name.startsWith("get") || name.startsWith("is"))) {
                properties.put(dashed(name.substring(name.startsWith("is") ? 2 : 3)), method.getGenericReturnType());
            } else if (method.getParameterCount() == 1 && name.startsWith("set")) {
                properties.putIfAbsent(dashed(name.substring(3)), method.getGenericParameterTypes()[0]);
            }
        }
        return properties;
    }

    private static String dashed(String name) {
        return name.replaceAll("(?<=[a-z0-9])(?=[A-Z])", "-").toLowerCase(Locale.ROOT);
    }

    private static Set<ConfigurationPropertyName> objectSections() {
        Set<ConfigurationPropertyName> sections = new LinkedHashSet<>();
        // With no sources there are no map entries, so only the fixed sections are walked.
        collect(DataPrismProperties.class, ROOT, List.of(), sections, new LinkedHashSet<>());
        sections.removeIf(name -> !isObjectAt(name));
        return Set.copyOf(sections);
    }

    private static boolean isObjectAt(ConfigurationPropertyName name) {
        Type type = DataPrismProperties.class;
        for (int i = ROOT.getNumberOfElements(); i < name.getNumberOfElements(); i++) {
            type = properties((Class<?>) type).get(name.getElement(i, ConfigurationPropertyName.Form.DASHED));
        }
        return isObject(type);
    }
}
