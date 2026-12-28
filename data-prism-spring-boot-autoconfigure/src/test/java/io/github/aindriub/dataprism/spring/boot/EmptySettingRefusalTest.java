package io.github.aindriub.dataprism.spring.boot;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.env.YamlPropertySourceLoader;
import org.springframework.boot.test.context.runner.WebApplicationContextRunner;
import org.springframework.core.env.MapPropertySource;
import org.springframework.core.env.PropertySource;
import org.springframework.core.env.SystemEnvironmentPropertySource;
import org.springframework.core.io.ByteArrayResource;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.lang.reflect.Method;
import java.lang.reflect.ParameterizedType;
import java.lang.reflect.Type;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Period;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

import org.springframework.util.unit.DataSize;

import static io.github.aindriub.dataprism.spring.boot.DefaultedSettingsConfigurationTest.required;
import static io.github.aindriub.dataprism.spring.boot.DefaultedSettingsConfigurationTest.root;
import static io.github.aindriub.dataprism.spring.boot.DefaultedSettingsConfigurationTest.runner;
import static org.assertj.core.api.Assertions.assertThat;

/** A setting that is present but empty or blank refuses startup, whichever source it comes from. */
class EmptySettingRefusalTest {

    private static final String LIFETIME = "dataprism.privacy.scope-lifetime";

    @ParameterizedTest(name = "an empty {0} refuses {1}")
    @CsvSource({
            "dataprism.privacy.scope-lifetime, INVALID_SCOPE_LIFETIME",
            "dataprism.limits.max-response-size, INVALID_REQUEST_LIMITS",
            "dataprism.limits.per-source-timeout, INVALID_REQUEST_LIMITS",
            "dataprism.limits.request-timeout, INVALID_REQUEST_LIMITS",
            "dataprism.oversight.approval-ttl, INVALID_OVERSIGHT_LIMIT",
            "dataprism.oversight.caller-rate-limit.requests, INVALID_OVERSIGHT_LIMIT",
            "dataprism.oversight.caller-rate-limit.window, INVALID_OVERSIGHT_LIMIT",
            "dataprism.reidentification.approval-ttl, INVALID_OVERSIGHT_LIMIT",
            "dataprism.audit.retention, AUDIT_RETENTION_BELOW_MINIMUM",
            "dataprism.audit.checkpoint.interval, INVALID_AUDIT_CHECKPOINT_INTERVAL",
            "dataprism.audit.segment-max-size, INVALID_AUDIT_SEGMENT_SIZE",
            "dataprism.hazelcast.lock-timeout, INVALID_LOCK_TIMEOUT",
            "dataprism.hazelcast.approval-sweep-interval, INVALID_APPROVAL_SWEEP_INTERVAL",
            "dataprism.hazelcast.approval-minimum-members, INVALID_APPROVAL_QUORUM",
            "dataprism.hazelcast.member.port, INVALID_CLUSTER_PORT",
            "dataprism.hazelcast.identity-cache-ttl, INVALID_HAZELCAST_TTL",
            "dataprism.transport.mode, INVALID_TRANSPORT",
            "DATAPRISM_OVERSIGHT_CALLERRATELIMIT_REQUESTS, INVALID_OVERSIGHT_LIMIT"})
    void an_empty_value_refuses(String key, String code) {
        if (key.startsWith("DATAPRISM_")) {
            assertRefused(fromEnvironment(key, ""), code, "dataprism.oversight.caller-rate-limit.requests");
        } else {
            assertRefused(runner(required()).withPropertyValues(key + "="), code, key);
        }
    }

    static Set<String> tableKeys() {
        return EmptySettings.CODES.keySet();
    }

    // Environment variables are where Boot's unbound-element check is off, so nothing else would refuse.
    @ParameterizedTest(name = "{0} from an environment variable, empty or only spaces")
    @MethodSource("tableKeys")
    void an_empty_or_blank_environment_variable_refuses(String key) {
        String variable = key.replace('.', '_').replace("-", "").toUpperCase(Locale.ROOT);
        assertRefused(fromEnvironment(variable, ""), EmptySettings.CODES.get(key), key);
        assertRefused(fromEnvironment(variable, "   "), EmptySettings.CODES.get(key), key);
    }

    @ParameterizedTest
    @ValueSource(strings = {LIFETIME + ": ", LIFETIME + ": '  '", LIFETIME + ": []", LIFETIME + ": {}",
            LIFETIME + ": ${NOT_SET_ANYWHERE:}"})
    void an_empty_yaml_value_refuses(String yaml) {
        PropertySource<?> source = yaml(yaml);
        assertRefused(runner(required()).withInitializer(
                context -> context.getEnvironment().getPropertySources().addFirst(source)),
                "INVALID_SCOPE_LIFETIME", LIFETIME);
    }

    @Test
    void an_empty_system_property_over_a_set_value_refuses() {
        // Replaces the source: the runner's withSystemProperties clears a property that has no value.
        assertRefused(runner(required()).withInitializer(context -> {
            var sources = context.getEnvironment().getPropertySources();
            sources.replace("systemProperties", new MapPropertySource("systemProperties", Map.of(LIFETIME, "")));
            sources.addLast(yaml(LIFETIME + ": PT1H"));
        }), "INVALID_SCOPE_LIFETIME", LIFETIME);
    }

    // ---- every bound key of an affected type is placed -------------------------------------------------------

    /** Keys of an affected type that are deliberately not in the table. */
    private static final Map<String, String> EXCEPTIONS = Map.of(
            "dataprism.sources.<name>.timeout", "an empty source timeout already refuses",
            "dataprism.operator.port", "an enabled operator surface already refuses an empty port",
            "dataprism.reidentification.roles.<name>", "an empty permission set grants nothing");

    @Test
    void every_bound_key_of_an_affected_type_is_in_the_table_or_an_exception() {
        Set<String> found = new TreeSet<>();
        walk(DataPrismProperties.class, "dataprism", found);
        Set<String> placed = new TreeSet<>(EmptySettings.CODES.keySet());
        placed.addAll(EXCEPTIONS.keySet());
        assertThat(found).containsExactlyElementsOf(placed);
    }

    private static void walk(Class<?> type, String prefix, Set<String> found) {
        for (Method method : type.getMethods()) {
            String name = method.getName();
            if (method.getParameterCount() != 0 || method.getDeclaringClass() == Object.class
                    || !(name.startsWith("get") || name.startsWith("is"))) {
                continue;
            }
            String property = name.substring(name.startsWith("is") ? 2 : 3)
                    .replaceAll("(?<=[a-z0-9])(?=[A-Z])", "-").toLowerCase(Locale.ROOT);
            visit(method.getGenericReturnType(), prefix + "." + property, found);
        }
    }

    private static void visit(Type type, String key, Set<String> found) {
        if (type instanceof ParameterizedType generic) {
            boolean map = Map.class.isAssignableFrom((Class<?>) generic.getRawType());
            visit(generic.getActualTypeArguments()[map ? 1 : 0], map ? key + ".<name>" : key, found);
        } else if (type instanceof Class<?> c) {
            // The types for which the binder turns "" into null, and so keeps the default.
            if (c.isEnum() || c == Duration.class || c == DataSize.class || c == Period.class
                    || c == Integer.class || c == Long.class || c == Boolean.class || c == Double.class) {
                found.add(key);
            } else if (c.getPackageName().startsWith("io.github.aindriub.")) {
                walk(c, key, found);
            }
        }
    }

    // ---- helpers ---------------------------------------------------------------------------------------------

    private static WebApplicationContextRunner fromEnvironment(String variable, String value) {
        return runner(required()).withInitializer(context -> context.getEnvironment().getPropertySources()
                .addFirst(new SystemEnvironmentPropertySource("test-systemEnvironment", Map.of(variable, value))));
    }

    private static PropertySource<?> yaml(String text) {
        try {
            return new YamlPropertySourceLoader()
                    .load("test-yaml", new ByteArrayResource(text.getBytes(StandardCharsets.UTF_8))).getFirst();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static void assertRefused(WebApplicationContextRunner runner, String code, String key) {
        String remedy = key.equals("dataprism.hazelcast.identity-cache-ttl")
                ? "remove it" : "give it a value or remove it";
        runner.run(result -> {
            assertThat(result).hasFailed();
            assertThat(root(result.getStartupFailure()))
                    .isInstanceOf(DataPrismConfigurationException.class)
                    .hasMessage(code + ": " + key + " is set but empty: " + remedy);
        });
    }
}
