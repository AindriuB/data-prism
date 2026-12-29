package io.github.aindriub.dataprism.spring.boot;

import io.github.aindriub.dataprism.core.model.StrictYaml;
import org.springframework.boot.context.properties.bind.Bindable;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.boot.context.properties.bind.PropertySourcesPlaceholdersResolver;
import org.springframework.boot.context.properties.source.ConfigurationProperty;
import org.springframework.boot.context.properties.source.ConfigurationPropertyName;
import org.springframework.boot.context.properties.source.ConfigurationPropertySource;
import org.springframework.boot.context.properties.source.ConfigurationPropertySources;
import org.springframework.boot.context.properties.source.ConfigurationPropertyState;
import org.springframework.boot.context.properties.source.IterableConfigurationPropertySource;
import org.springframework.boot.env.PropertySourceInfo;
import org.springframework.core.env.CompositePropertySource;
import org.springframework.core.env.EnumerablePropertySource;
import org.springframework.core.env.Environment;
import org.springframework.core.env.MapPropertySource;
import org.springframework.core.env.PropertySource;
import org.springframework.core.env.SystemEnvironmentPropertySource;
import org.springframework.util.ObjectUtils;

import java.lang.reflect.Method;
import java.lang.reflect.ParameterizedType;
import java.lang.reflect.Type;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Refuses a setting that is present but empty or blank, a section that is empty above a setting, an empty list
 * of tools that another value names, and a list entry in an environment variable that the binder leaves out.
 * The binder keeps the default for an empty value, so the check reads the {@code Environment}: the bound object
 * cannot tell empty from absent.
 */
final class EmptySettings {
    static final String TRANSPORT_MODE = "dataprism.transport.mode";
    private static final String IDENTITY_CACHE_TTL = "dataprism.hazelcast.identity-cache-ttl";

    /** Property name to the code it already refuses with. */
    static final Map<String, String> CODES = codes();

    private static final ConfigurationPropertyName ROOT = ConfigurationPropertyName.of("dataprism");
    private static final ConfigurationPropertyName TOOLS =
            ROOT.append("oversight").append("approval-required-tools");
    /** The index in a property name, however it is written: {@code [1]}, {@code _1}. */
    private static final Pattern LAST_NUMBER = Pattern.compile("\\d+(?=\\D*$)");
    /** The lists of plain values that are bound at a fixed name. */
    private static final Set<ConfigurationPropertyName> LISTS = lists();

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
        return Collections.unmodifiableMap(codes);
    }

    private static Set<ConfigurationPropertyName> lists() {
        Sections found = new Sections();
        // With no sources the walk enters no map or list entry, so every name it finds is fixed.
        collect(DataPrismProperties.class, ROOT, List.of(), found);
        return found.lists;
    }

    /**
     * Refuses the first empty section, empty tool list or dropped list entry, then the first key of the table that
     * is set but empty.
     */
    static void refuse(Environment environment) {
        List<ConfigurationPropertySource> sources = new ArrayList<>();
        ConfigurationPropertySources.get(environment).forEach(sources::add);
        refuseSections(sources);
        refuseEmptyToolList(environment, sources);
        refuseDroppedEntries(environment, sources);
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

    private static boolean blank(Binder binder, ConfigurationPropertyName name) {
        // As Object, so that a typed value is not converted: only text or an empty collection is empty.
        return binder.bind(name, Bindable.of(Object.class))
                .map(value -> value instanceof CharSequence text && text.toString().isBlank()
                        || value instanceof Collection<?> items && items.isEmpty())
                .orElse(false);
    }

    private static void refuseSections(List<ConfigurationPropertySource> sources) {
        Sections found = new Sections();
        collect(DataPrismProperties.class, ROOT, sources, found);
        List<ConfigurationPropertyName> empty =
                found.sections.stream().filter(section -> isEmpty(section, sources)).toList();
        for (ConfigurationPropertyName section : empty) {
            if (found.below(section, sources)) {
                throw new DataPrismConfigurationException(StrictYaml.INVALID_SHAPE, section
                        + " is set but empty, which hides the settings below it: remove it, or write them under it");
            }
            // With no setter it failed before, with no code. Below an empty section the binder never gets to it.
            if (found.unsettable.contains(section)
                    && empty.stream().noneMatch(above -> above.isAncestorOf(section))) {
                throw new DataPrismConfigurationException(StrictYaml.INVALID_SHAPE,
                        section + " is set but empty: remove it, or write its settings under it");
            }
        }
    }

    /**
     * Whether the binder drops what is below: the highest value of the section is "", {} or [] as it stands. It
     * still binds below spaces or a placeholder.
     */
    private static boolean isEmpty(ConfigurationPropertyName section, List<ConfigurationPropertySource> sources) {
        return sources.stream().map(source -> source.getConfigurationProperty(section)).filter(Objects::nonNull)
                .findFirst().map(property -> ObjectUtils.isEmpty(property.getValue())).orElse(false);
    }

    /** An empty list of tools switches approval off, so it refuses where any source also names a tool. */
    private static void refuseEmptyToolList(Environment environment, List<ConfigurationPropertySource> sources) {
        boolean empty = Binder.get(environment).bind(TOOLS, Bindable.listOf(String.class))
                .map(List::isEmpty).orElse(false);
        if (empty && sources.stream().anyMatch(source -> namesATool(source, environment))) {
            throw new DataPrismConfigurationException(StrictYaml.INVALID_SHAPE, TOOLS + " is set but empty, and a "
                    + "tool is named for it too: remove the empty value, or name the tools in it");
        }
    }

    private static boolean namesATool(ConfigurationPropertySource source, Environment environment) {
        Object underlying = source.getUnderlyingSource();
        // Each inner source by itself: a composite returns only the first value of a name.
        if (underlying instanceof CompositePropertySource composite) {
            for (ConfigurationPropertySource inner : ConfigurationPropertySources.from(composite.getPropertySources())) {
                if (namesATool(inner, environment)) {
                    return true;
                }
            }
            return false;
        }
        String[] names = underlying instanceof EnumerablePropertySource<?> listed ? names(listed) : null;
        if (names == null) {
            // A source that cannot be listed is read by one spelling only, as a value or its first element.
            return namesATool(source, TOOLS, environment) || namesATool(source, TOOLS.append("[0]"), environment);
        }
        PropertySource<?> listed = (PropertySource<?>) underlying;
        // One name at a time: of two spellings in one source the binder reads one, and the empty one may win.
        for (String name : names) {
            Matcher index = LAST_NUMBER.matcher(name);
            ConfigurationPropertyName element = index.find() ? TOOLS.append("[" + index.group() + "]") : TOOLS;
            // Which property it is, without its value: a source may fail for one that is not the list.
            ConfigurationPropertySource probe = alone(listed, name, "");
            if (probe.getConfigurationProperty(TOOLS) == null && probe.getConfigurationProperty(element) == null) {
                continue;
            }
            ConfigurationPropertySource alone = alone(listed, name, listed.getProperty(name));
            if (namesATool(alone, TOOLS, environment) || namesATool(alone, element, environment)) {
                return true;
            }
        }
        return false;
    }

    /** The names {@code source} lists, or null where listing fails: Boot then reads it by name, as this does. */
    private static String[] names(EnumerablePropertySource<?> source) {
        try {
            return source.getPropertyNames();
        } catch (RuntimeException e) {
            return null;
        }
    }

    /** {@code source} with {@code name} as its only property, read by the same rules. */
    private static ConfigurationPropertySource alone(PropertySource<?> source, String name, Object value) {
        Map<String, Object> only = Collections.singletonMap(name, value);
        PropertySource<?> narrowed = source instanceof SystemEnvironmentPropertySource
                ? new SystemEnvironmentPropertySource(source.getName(), only)
                : new MapPropertySource(source.getName(), only);
        ConfigurationPropertySource adapted = ConfigurationPropertySources.from(narrowed).iterator().next();
        return source instanceof PropertySourceInfo info ? adapted.withPrefix(info.getPrefix()) : adapted;
    }

    /**
     * Refuses a list entry in an environment variable that is not blank and that the binder does not read. It reads
     * a list from the first source that has it as one value or has its first element, so no lower one counts.
     */
    private static void refuseDroppedEntries(Environment environment, List<ConfigurationPropertySource> sources) {
        PropertySourcesPlaceholdersResolver placeholders = new PropertySourcesPlaceholdersResolver(environment);
        for (ConfigurationPropertyName list : LISTS) {
            for (ConfigurationPropertySource source : sources) {
                if (source.getUnderlyingSource() instanceof SystemEnvironmentPropertySource variables) {
                    refuseDroppedEntries(list, source, variables, placeholders);
                }
                if (source.getConfigurationProperty(list) != null
                        || source.getConfigurationProperty(list.append("[0]")) != null) {
                    break;
                }
            }
        }
    }

    private static void refuseDroppedEntries(ConfigurationPropertyName list, ConfigurationPropertySource source,
            SystemEnvironmentPropertySource variables, PropertySourcesPlaceholdersResolver placeholders) {
        String[] names = names(variables);
        // A source that cannot be listed shows no entry that the binder did not ask for.
        for (String variable : names == null ? new String[0] : names) {
            // The list as one value first: a digit in an environment prefix is no index.
            if (alone(variables, variable, "").getConfigurationProperty(list) != null) {
                refuseOtherSpelling(list, source, variables.getProperty(variable), placeholders);
                continue;
            }
            Matcher number = LAST_NUMBER.matcher(variable);
            if (!number.find()) {
                continue;
            }
            String index = number.group().replaceFirst("^0+(?=.)", "");
            String canonical = variable.substring(0, number.start()) + index + variable.substring(number.end());
            ConfigurationPropertyName entry = list.append("[" + index + "]");
            if (alone(variables, canonical, "").getConfigurationProperty(entry) == null) {
                continue;
            }
            // A leading zero, the list as one value in the same source, or a lower index that is missing.
            boolean unread = !canonical.equals(variable) || source.getConfigurationProperty(list) != null
                    || !hasAllBelow(source, list, index);
            if (!unread) {
                refuseOtherSpelling(entry, source, variables.getProperty(variable), placeholders);
            } else if (lost(variables.getProperty(variable), null, placeholders)) {
                throw new DataPrismConfigurationException(StrictYaml.INVALID_SHAPE, entry + " is not read: number "
                        + "the entries from 0 without a gap, or write the list as one value");
            }
        }
    }

    /** Of two spellings of {@code name} in one source the binder reads one, so the other must not differ. */
    private static void refuseOtherSpelling(ConfigurationPropertyName name, ConfigurationPropertySource source,
            Object value, PropertySourcesPlaceholdersResolver placeholders) {
        ConfigurationProperty read = source.getConfigurationProperty(name);
        if (lost(value, read == null ? null : read.getValue(), placeholders)) {
            throw new DataPrismConfigurationException(StrictYaml.INVALID_SHAPE, name + " is not read from every "
                    + "variable that spells it, and their values differ: keep one spelling");
        }
    }

    /** Whether {@code value} is not blank and differs from {@code read}, what the binder reads, or null. */
    private static boolean lost(Object value, Object read, PropertySourcesPlaceholdersResolver placeholders) {
        if (value.equals(read)) {
            return false;
        }
        try {
            Object resolved = placeholders.resolvePlaceholders(value);
            return !blankValue(resolved)
                    && (read == null || !resolved.equals(placeholders.resolvePlaceholders(read)));
        } catch (RuntimeException e) {
            // Not blank. The exception repeats the value, so it is not kept as a cause.
            return true;
        }
    }

    private static boolean hasAllBelow(ConfigurationPropertySource source, ConfigurationPropertyName list,
            String index) {
        // Compared as text, so that no number is too large; it ends at the first one that is missing.
        for (int lower = 0; !index.equals(Integer.toString(lower)); lower++) {
            if (source.getConfigurationProperty(list.append("[" + lower + "]")) == null) {
                return false;
            }
        }
        return true;
    }

    private static boolean blankValue(Object value) {
        return value == null || value.toString().isBlank();
    }

    private static boolean namesATool(ConfigurationPropertySource source, ConfigurationPropertyName name,
            Environment environment) {
        // Asked first: binding a list from a source that only has a later element of it fails.
        if (source.getConfigurationProperty(name) == null) {
            return false;
        }
        try {
            return new Binder(List.of(source), new PropertySourcesPlaceholdersResolver(environment))
                    .bind(name, Bindable.listOf(String.class)).orElse(List.of()).stream()
                    .anyMatch(tool -> !tool.isBlank());
        } catch (RuntimeException e) {
            // A value that cannot be resolved is not blank. The exception repeats it.
            return true;
        }
    }

    /** What {@code DataPrismProperties} binds: its sections, its settings, and its maps and lists. */
    private static final class Sections {
        private final Set<ConfigurationPropertyName> sections = new LinkedHashSet<>();
        private final Set<ConfigurationPropertyName> settings = new LinkedHashSet<>();
        private final Set<ConfigurationPropertyName> containers = new LinkedHashSet<>();
        private final Set<ConfigurationPropertyName> unsettable = new LinkedHashSet<>();
        private final Set<ConfigurationPropertyName> lists = new LinkedHashSet<>();

        private boolean below(ConfigurationPropertyName section, List<ConfigurationPropertySource> sources) {
            // A setting is asked for by name, which finds every form the binder reads it in.
            return settings.stream().filter(section::isAncestorOf).anyMatch(
                    name -> sources.stream().anyMatch(source -> source.getConfigurationProperty(name) != null))
                    || containers.stream().filter(section::isAncestorOf)
                            .anyMatch(name -> sources.stream().anyMatch(source ->
                                    source.containsDescendantOf(name) == ConfigurationPropertyState.PRESENT));
        }
    }

    /**
     * Walks what {@code type}, a class of {@code DataPrismProperties}, binds at {@code name}: every object is a
     * section. The names of map entries are those the sources set.
     */
    private static void collect(Type type, ConfigurationPropertyName name, List<ConfigurationPropertySource> sources,
            Sections found) {
        if (type instanceof ParameterizedType generic) {
            boolean map = Map.class.isAssignableFrom((Class<?>) generic.getRawType());
            Type element = generic.getActualTypeArguments()[map ? 1 : 0];
            found.containers.add(name);
            // A map is no section: the binder keeps its entries below an empty value. Nor is a list of plain values.
            if (!map) {
                found.settings.add(name);
                // Asked for by name: a source that cannot be listed shows no descendants.
                found.settings.add(name.append("[0]"));
                if (!isObject(element)) {
                    found.lists.add(name);
                }
            }
            if (isObject(element)) {
                children(name, sources).forEach(child -> collect(element, child, sources, found));
            }
        } else if (isObject(type)) {
            found.sections.add(name);
            properties((Class<?>) type).forEach((property, bound) -> {
                if (!settable((Class<?>) type, property)) {
                    found.unsettable.add(name.append(property));
                }
                collect(bound, name.append(property), sources, found);
            });
        } else {
            found.settings.add(name);
        }
    }

    private static boolean settable(Class<?> owner, String property) {
        return Arrays.stream(owner.getMethods()).anyMatch(method -> method.getName().startsWith("set")
                && dashed(method.getName().substring(3)).equals(property));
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

    /** Dashed property name to declared type. */
    private static Map<String, Type> properties(Class<?> type) {
        Map<String, Type> properties = new LinkedHashMap<>();
        for (Method method : type.getMethods()) {
            String name = method.getName();
            if (method.getDeclaringClass() != Object.class && (name.startsWith("get") || name.startsWith("is"))) {
                properties.put(dashed(name.substring(name.startsWith("is") ? 2 : 3)), method.getGenericReturnType());
            }
        }
        return properties;
    }

    private static String dashed(String name) {
        return name.replaceAll("(?<=[a-z0-9])(?=[A-Z])", "-").toLowerCase(Locale.ROOT);
    }
}
