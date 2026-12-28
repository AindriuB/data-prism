package io.github.aindriub.dataprism.spring.boot;

import org.assertj.core.api.Assertions;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.env.YamlPropertySourceLoader;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.test.context.runner.WebApplicationContextRunner;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.core.env.MapPropertySource;
import org.springframework.core.env.PropertySource;
import org.springframework.core.env.SystemEnvironmentPropertySource;
import org.springframework.core.io.ByteArrayResource;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.lang.reflect.Method;
import java.lang.reflect.ParameterizedType;
import java.lang.reflect.RecordComponent;
import java.lang.reflect.Type;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Period;
import java.util.LinkedHashMap;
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
@ExtendWith(OutputCaptureExtension.class)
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
            assertRefused(fromEnvironment(Map.of(key, "")), code, "dataprism.oversight.caller-rate-limit.requests");
        } else {
            assertRefused(runner(required()).withPropertyValues(key + "="), code, key);
        }
    }

    static Set<String> tableKeys() {
        return EmptySettings.CODES.keySet();
    }

    // Boot's unbound-element check is off for the source named systemEnvironment, so nothing else would refuse.
    @ParameterizedTest(name = "{0} from an environment variable, empty or only spaces")
    @MethodSource("tableKeys")
    void an_empty_or_blank_environment_variable_refuses(String key) {
        String variable = key.replace('.', '_').replace("-", "").toUpperCase(Locale.ROOT);
        assertRefused(fromEnvironment(Map.of(variable, "")), EmptySettings.CODES.get(key), key);
        assertRefused(fromEnvironment(Map.of(variable, "   ")), EmptySettings.CODES.get(key), key);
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

    @Test
    void a_typed_value_from_a_property_source_is_not_read_as_text() {
        typed("dataprism.limits.max-response-size").run(result -> {
            assertThat(result).hasNotFailed();
            assertThat(result.getBean(DataPrismProperties.class).getLimits().getMaxResponseSize())
                    .isEqualTo(DataSize.ofMegabytes(2));
        });
        typed("dataprism.audit.segment-max-size").run(result -> assertThat(root(result.getStartupFailure()))
                .hasMessageStartingWith("AUDIT_SEGMENT_SIZE_REQUIRES_DIRECTORY"));
    }

    private static WebApplicationContextRunner typed(String key) {
        return runner(required()).withInitializer(context -> context.getEnvironment().getPropertySources()
                .addFirst(new MapPropertySource("typed", Map.of(key, DataSize.ofMegabytes(2)))));
    }

    // ---- an empty section above a setting (OD-381-2) ---------------------------------------------------------

    @ParameterizedTest(name = "an empty {0} above {1} refuses")
    @CsvSource(delimiter = '|', value = {
            "dataprism.oversight | DATAPRISM_OVERSIGHT_CALLERRATELIMIT_REQUESTS=5",
            "dataprism.oversight | DATAPRISM_OVERSIGHT_CALLER_RATE_LIMIT_REQUESTS=5",
            "dataprism.oversight | DATAPRISM_OVERSIGHT_APPROVALREQUIREDTOOLS=get_entity_context",
            "dataprism.oversight.caller-rate-limit | DATAPRISM_OVERSIGHT_CALLERRATELIMIT_REQUESTS=5",
            "dataprism.limits | DATAPRISM_LIMITS_REQUESTTIMEOUT=5s",
            "dataprism.hazelcast.security | DATAPRISM_HAZELCAST_SECURITY_NAMEKEY_ENVIRONMENTVARIABLE=NAME_KEY",
            "dataprism.correlation | dataprism.correlation.mdc-key=request"})
    void an_empty_section_in_a_file_above_a_value_set_elsewhere_refuses(String section, String below) {
        String[] setting = below.split("=", 2);
        PropertySource<?> empty = yaml(section + ":");
        WebApplicationContextRunner runner = below.startsWith("DATAPRISM_")
                ? fromEnvironment(Map.of(setting[0], setting[1]))
                : runner(required()).withPropertyValues(below);
        assertSectionRefused(runner.withInitializer(
                context -> context.getEnvironment().getPropertySources().addLast(empty)), section);
    }

    @ParameterizedTest
    @ValueSource(strings = {"dataprism", "dataprism.security", "dataprism.sources", "dataprism.sources.customer",
            "dataprism.security-policy.roles"})
    void an_empty_section_above_the_settings_of_another_file_refuses(String section) {
        PropertySource<?> empty = yaml(section + ":");
        assertSectionRefused(runner(Map.of()).withInitializer(context -> {
            var sources = context.getEnvironment().getPropertySources();
            sources.addLast(new MapPropertySource("other-file", new LinkedHashMap<>(required())));
            sources.addFirst(empty);
        }), section);
    }

    @Test
    void an_empty_environment_variable_or_system_property_for_a_section_refuses() {
        assertSectionRefused(fromEnvironment(Map.of("DATAPRISM_OVERSIGHT", ""))
                .withPropertyValues("dataprism.oversight.approval-ttl=PT1M"), "dataprism.oversight");
        assertSectionRefused(fromEnvironment(Map.of("DATAPRISM_OVERSIGHT_CALLERRATELIMIT", "  "))
                .withPropertyValues("dataprism.oversight.caller-rate-limit.requests=5"),
                "dataprism.oversight.caller-rate-limit");
        assertSectionRefused(runner(required()).withPropertyValues("dataprism.limits=",
                "dataprism.limits.request-timeout=5s"), "dataprism.limits");
    }

    @Test
    void a_source_that_cannot_be_listed_is_asked_for_the_known_settings() {
        PropertySource<?> unlisted = new PropertySource<Object>("unlisted") {
            @Override
            public Object getProperty(String name) {
                return "dataprism.limits.request-timeout".equals(name) ? "5s" : null;
            }
        };
        assertSectionRefused(runner(required()).withPropertyValues("dataprism.limits=").withInitializer(
                context -> context.getEnvironment().getPropertySources().addLast(unlisted)), "dataprism.limits");
    }

    @ParameterizedTest
    @ValueSource(strings = {"dataprism.oversight:", "dataprism.limits: {}", "dataprism.correlation: ''",
            "dataprism.oversight.caller-rate-limit:", "dataprism.hazelcast.member:", "dataprism.audit.checkpoint:",
            "dataprism.hazelcast.security:", "dataprism.reidentification:", "dataprism.links:"})
    void an_empty_section_with_nothing_below_it_starts_with_the_defaults(String yaml) {
        PropertySource<?> source = yaml(yaml);
        runner(required()).withInitializer(context -> context.getEnvironment().getPropertySources().addLast(source))
                .run(result -> {
                    assertThat(result).hasNotFailed();
                    DataPrismProperties properties = result.getBean(DataPrismProperties.class);
                    assertThat(properties.getLimits().getRequestTimeout()).isEqualTo(Duration.ofSeconds(10));
                    assertThat(properties.getOversight().getCallerRateLimit().getRequests()).isNull();
                });
    }

    // ---- what an operator reads ------------------------------------------------------------------------------

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
            "--dataprism.oversight.caller-rate-limit.requests= | dataprism.oversight.caller-rate-limit.requests is set but empty",
            "--dataprism.oversight= | dataprism.oversight is set but empty"})
    void a_started_application_prints_the_property_and_that_it_is_empty(String argument, String printed,
            CapturedOutput output) {
        SpringApplication application = new SpringApplication(Bound.class);
        application.setWebApplicationType(WebApplicationType.NONE);
        Assertions.assertThatThrownBy(() -> application.run(argument, "--dataprism.oversight.approval-ttl=PT1M"));
        assertThat(output.getAll()).contains(printed);
    }

    @Configuration(proxyBeanMethods = false)
    @EnableConfigurationProperties(DataPrismProperties.class)
    @Import(EffectiveSettingsReport.Wiring.class)
    static class Bound {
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

    record Nested(Duration pause, Integer max) {
    }

    public static class Shapes {
        public Nested getDirect() {
            return null;
        }

        public Map<String, Nested> getByName() {
            return null;
        }

        public java.util.List<Nested> getListed() {
            return null;
        }

        public void setWriteOnly(Duration value) {
        }
    }

    @Test
    void the_walk_reaches_record_components_and_setter_only_keys() {
        Set<String> found = new TreeSet<>();
        walk(Shapes.class, "x", found);
        assertThat(found).containsExactly("x.by-name.<name>.max", "x.by-name.<name>.pause", "x.direct.max",
                "x.direct.pause", "x.listed.max", "x.listed.pause", "x.write-only");
    }

    private static void walk(Class<?> type, String prefix, Set<String> found) {
        if (type.isRecord()) {
            for (RecordComponent component : type.getRecordComponents()) {
                visit(component.getGenericType(), prefix + "." + dashed(component.getName()), found);
            }
            return;
        }
        for (Method method : type.getMethods()) {
            String name = method.getName();
            if (method.getDeclaringClass() == Object.class) {
                continue;
            }
            if (method.getParameterCount() == 0 && (name.startsWith("get") || name.startsWith("is"))) {
                visit(method.getGenericReturnType(),
                        prefix + "." + dashed(name.substring(name.startsWith("is") ? 2 : 3)), found);
            } else if (method.getParameterCount() == 1 && name.startsWith("set")) {
                visit(method.getGenericParameterTypes()[0], prefix + "." + dashed(name.substring(3)), found);
            }
        }
    }

    private static String dashed(String name) {
        return name.replaceAll("(?<=[a-z0-9])(?=[A-Z])", "-").toLowerCase(Locale.ROOT);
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

    /** Replaces the real source: only one with this name is read as the binder reads environment variables. */
    private static WebApplicationContextRunner fromEnvironment(Map<String, Object> variables) {
        return runner(required()).withInitializer(context -> context.getEnvironment().getPropertySources()
                .replace("systemEnvironment", new SystemEnvironmentPropertySource("systemEnvironment", variables)));
    }

    private static void assertSectionRefused(WebApplicationContextRunner runner, String section) {
        runner.run(result -> {
            assertThat(result).hasFailed();
            assertThat(root(result.getStartupFailure()))
                    .isInstanceOf(DataPrismConfigurationException.class)
                    .hasMessage("INVALID_CONFIG_SHAPE: " + section + " is set but empty, which hides the settings "
                            + "below it: remove it, or write them under it");
        });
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
