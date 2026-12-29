package io.github.aindriub.dataprism.spring.boot;

import org.assertj.core.api.Assertions;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.context.properties.bind.Bindable;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.boot.context.properties.bind.UnboundConfigurationPropertiesException;
import org.springframework.boot.env.ConfigTreePropertySource;
import org.springframework.boot.env.PropertySourceInfo;
import org.springframework.boot.env.YamlPropertySourceLoader;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.test.context.runner.WebApplicationContextRunner;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.core.env.CompositePropertySource;
import org.springframework.core.env.MapPropertySource;
import org.springframework.core.env.PropertySource;
import org.springframework.core.env.StandardEnvironment;
import org.springframework.core.env.SystemEnvironmentPropertySource;
import org.springframework.core.io.ByteArrayResource;

import java.io.IOException;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.io.UncheckedIOException;
import java.lang.reflect.Method;
import java.lang.reflect.ParameterizedType;
import java.lang.reflect.RecordComponent;
import java.lang.reflect.Type;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Period;
import java.util.AbstractMap;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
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
            "dataprism.transport | DATAPRISM_TRANSPORT_MODE=stdio",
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
    @ValueSource(strings = {"dataprism", "dataprism.security", "dataprism.security-policy",
            "dataprism.sources.customer"})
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
        assertSectionRefused(fromEnvironment(Map.of("DATAPRISM_OVERSIGHT_CALLERRATELIMIT", ""))
                .withPropertyValues("dataprism.oversight.caller-rate-limit.requests=5"),
                "dataprism.oversight.caller-rate-limit");
        assertSectionRefused(runner(required()).withPropertyValues("dataprism.limits=",
                "dataprism.limits.request-timeout=5s"), "dataprism.limits");
    }

    // Every form in which the binder would have read the value that the empty section drops.
    @ParameterizedTest(name = "an empty {0} above the variable {1} refuses")
    @CsvSource(delimiter = '|', value = {
            "dataprism.oversight | DATAPRISM_OVERSIGHT_APPROVALREQUIREDTOOLS_0",
            "dataprism.oversight | DATAPRISM_OVERSIGHT_APPROVAL_REQUIRED_TOOLS_0",
            "dataprism.sources.loan-history | DATAPRISM_SOURCES_LOAN_HISTORY_TIMEOUT",
            "dataprism.audit.output | DATAPRISM_AUDIT_OUTPUT_FIELDNAMES_ACTOR",
            "dataprism.security-policy | DATAPRISM_SECURITYPOLICY_ROLES_REVIEWER_0"})
    void an_empty_section_above_a_list_or_map_entry_refuses(String section, String variable) {
        PropertySource<?> empty = yaml(section + ":");
        assertSectionRefused(fromEnvironment(Map.of(variable, "x")).withInitializer(
                context -> context.getEnvironment().getPropertySources().addLast(empty)), section);
    }

    // The binder merges a map's entries whatever the value at the map's own name, so nothing is lost.
    @ParameterizedTest(name = "an empty map {0} keeps its entry {1}")
    @CsvSource(delimiter = '|', value = {
            "sources | customer.base-url | https://customer.example",
            "security-policy.roles | investigator[0] | GET_ENTITY_CONTEXT",
            "security-policy.role-sources | investigator[0] | *",
            "links.keys | k1.environment-variable | LINK_KEY_REF",
            "audit.output.field-names | tool | custom.action",
            "reidentification.roles | reviewer[0] | APPROVE"})
    void an_empty_map_over_its_entries_starts_and_binds_them(String map, String entry, String value) {
        String name = "dataprism." + map;
        PropertySource<?> empty = yaml(name + ":");
        runner(required()).withPropertyValues(name + "." + entry + "=" + value).withInitializer(
                context -> context.getEnvironment().getPropertySources().addLast(empty)).run(result -> {
                    assertThat(result).hasNotFailed();
                    // Bound again from the same sources, so that one assertion serves every map.
                    Binder binder = Binder.get(result.getEnvironment());
                    assertThat(binder.bind(name + "." + entry, String.class).get()).isEqualTo(value);
                    assertThat(binder.bind(name, Bindable.mapOf(String.class, Object.class)).get()).isNotEmpty();
                });
    }

    // These entries are refused for what they say, which shows that they are still read.
    @ParameterizedTest(name = "an entry of an empty map {0} still refuses with {2}")
    @CsvSource(delimiter = '|', value = {
            "security.jwt | issuer | JWT_SETTINGS_MOVED",
            "audit.retired-hmac-keys | v0.environment-variable | AUDIT_HMAC_REQUIRES_HASH_CHAINED"})
    void an_entry_of_an_empty_map_is_still_checked(String map, String entry, String code) {
        PropertySource<?> empty = yaml("dataprism." + map + ":");
        runner(required()).withPropertyValues("dataprism." + map + "." + entry + "=OLD_KEY_REF").withInitializer(
                context -> context.getEnvironment().getPropertySources().addLast(empty))
                .run(result -> assertThat(root(result.getStartupFailure())).hasMessageStartingWith(code));
    }

    @Test
    void the_bound_object_keeps_the_entries_of_an_empty_map() {
        fromEnvironment(Map.of("DATAPRISM_SOURCES", "", "DATAPRISM_SECURITYPOLICY_ROLES", "")).run(result -> {
            assertThat(result).hasNotFailed();
            DataPrismProperties properties = result.getBean(DataPrismProperties.class);
            assertThat(properties.getSources().get("customer").getBaseUrl()).isEqualTo("https://customer.example");
            assertThat(properties.getSecurityPolicy().getRoles()).containsKey("investigator");
        });
    }

    // Only the shared prefix: none of these is a setting, so the empty section hides nothing.
    @ParameterizedTest(name = "an empty {0} beside the variable {1} starts")
    @CsvSource(delimiter = '|', value = {
            "dataprism.links | DATAPRISM_LINKS_KEY",
            "dataprism.operator | DATAPRISM_OPERATOR_SERVICE_HOST",
            "dataprism.hazelcast | DATAPRISM_HAZELCAST_NAME_KEY"})
    void an_empty_section_beside_a_variable_that_is_no_setting_starts(String section, String variable) {
        PropertySource<?> empty = yaml(section + ":");
        assertStarts(fromEnvironment(Map.of(variable, "x")).withInitializer(
                context -> context.getEnvironment().getPropertySources().addLast(empty)));
    }

    @ParameterizedTest(name = "{0} above a set request timeout binds it")
    @ValueSource(strings = {"dataprism.limits: ${NOT_SET_ANYWHERE:}", "dataprism.limits: '   '"})
    void a_section_of_spaces_or_of_an_empty_placeholder_hides_nothing(String yaml) {
        PropertySource<?> source = yaml(yaml);
        fromEnvironment(Map.of("DATAPRISM_LIMITS_REQUESTTIMEOUT", "5s")).withInitializer(
                context -> context.getEnvironment().getPropertySources().addLast(source)).run(result -> {
                    assertThat(result).hasNotFailed();
                    assertThat(result.getBean(DataPrismProperties.class).getLimits().getRequestTimeout())
                            .isEqualTo(Duration.ofSeconds(5));
                });
    }

    @Test
    void a_source_that_cannot_be_listed_is_asked_for_the_known_settings() {
        assertSectionRefused(runner(required()).withPropertyValues("dataprism.limits=").withInitializer(
                context -> context.getEnvironment().getPropertySources()
                .addLast(unlisted("dataprism.limits.request-timeout", "5s"))), "dataprism.limits");
    }

    private static PropertySource<?> unlisted(String property, String value) {
        return new PropertySource<Object>("unlisted") {
            @Override
            public Object getProperty(String name) {
                return property.equals(name) ? value : null;
            }
        };
    }

    @ParameterizedTest
    @ValueSource(strings = {"dataprism.oversight:", "dataprism.limits: {}", "dataprism.correlation: ''",
            "dataprism.hazelcast:", "dataprism.reidentification:", "dataprism.links:"})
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

    // Each has no setter, so it refused before this rule existed, with no code.
    @ParameterizedTest(name = "an empty {0} with nothing below it still refuses")
    @ValueSource(strings = {"correlation.inbound", "correlation.outbound", "hazelcast.join",
            "hazelcast.join.kubernetes", "hazelcast.member", "hazelcast.security", "hazelcast.security.cluster-key",
            "hazelcast.security.cluster-key.next", "hazelcast.security.cluster-key.previous",
            "hazelcast.security.name-key", "oversight.caller-rate-limit", "paging.list-sources", "audit.hmac-key",
            "audit.output", "audit.output.routing", "audit.listeners", "audit.checkpoint"})
    void an_empty_section_without_a_setter_refuses(String name) {
        PropertySource<?> source = yaml("dataprism." + name + ":");
        assertRefusedWith(runner(required()).withInitializer(
                context -> context.getEnvironment().getPropertySources().addLast(source)),
                "INVALID_CONFIG_SHAPE: dataprism." + name
                        + " is set but empty: remove it, or write its settings under it");
    }

    // What spring.application.json and a default property give for {} and [], and a configtree file for "".
    @ParameterizedTest(name = "an empty {0} of another type than text, above {1}, refuses")
    @CsvSource(delimiter = '|', value = {
            "dataprism.oversight | DATAPRISM_OVERSIGHT_CALLERRATELIMIT_REQUESTS | map",
            "dataprism.limits | DATAPRISM_LIMITS_REQUESTTIMEOUT | map",
            "dataprism.oversight | DATAPRISM_OVERSIGHT_APPROVALREQUIREDTOOLS | list"})
    void an_empty_map_or_list_value_for_a_section_refuses(String section, String variable, String form) {
        Object empty = form.equals("map") ? Map.of() : List.of();
        assertSectionRefused(fromEnvironment(Map.of(variable, "5")).withInitializer(context -> context.getEnvironment()
                .getPropertySources().addLast(new MapPropertySource("json", Map.of(section, empty)))), section);
    }

    @Test
    void an_empty_configtree_file_for_a_section_refuses(@TempDir Path tree) throws IOException {
        Files.writeString(tree.resolve("dataprism.oversight"), "");
        assertSectionRefused(fromEnvironment(Map.of("DATAPRISM_OVERSIGHT_CALLERRATELIMIT_REQUESTS", "5"))
                .withInitializer(context -> context.getEnvironment().getPropertySources()
                        .addLast(new ConfigTreePropertySource("tree", tree))), "dataprism.oversight");
    }

    @Test
    void an_empty_map_value_for_a_section_without_a_setter_refuses() {
        assertRefusedWith(runner(required()).withInitializer(context -> context.getEnvironment().getPropertySources()
                .addLast(new MapPropertySource("json", Map.of("dataprism.oversight.caller-rate-limit", Map.of())))),
                "INVALID_CONFIG_SHAPE: dataprism.oversight.caller-rate-limit is set but empty: remove it, or write its "
                        + "settings under it");
    }

    // The binder never reaches the inner section, so nothing failed here before.
    @ParameterizedTest(name = "an empty {1} below an empty {0} starts")
    @CsvSource(delimiter = '|', value = {
            "dataprism.oversight | DATAPRISM_OVERSIGHT_CALLERRATELIMIT",
            "dataprism.hazelcast | DATAPRISM_HAZELCAST_MEMBER"})
    void an_empty_section_below_an_empty_one_starts(String section, String variable) {
        PropertySource<?> empty = yaml(section + ":");
        assertStarts(fromEnvironment(Map.of(variable, "")).withInitializer(
                context -> context.getEnvironment().getPropertySources().addLast(empty)));
    }

    // Only the highest source's value counts: the binder binds below its spaces, whatever lies under them.
    @Test
    void a_section_of_spaces_over_an_empty_one_hides_nothing() {
        PropertySource<?> higher = yaml("higher", "dataprism.limits: '   '");
        PropertySource<?> lower = yaml("lower", "dataprism.limits:");
        assertStarts(fromEnvironment(Map.of("DATAPRISM_LIMITS_REQUESTTIMEOUT", "5s")).withInitializer(context -> {
            context.getEnvironment().getPropertySources().addLast(higher);
            context.getEnvironment().getPropertySources().addLast(lower);
        }));
    }

    // Each of these names is below the section, and none is something the binder would have bound.
    @ParameterizedTest(name = "an empty {0} beside {1} starts")
    @CsvSource(delimiter = '|', value = {
            "dataprism.links | DATAPRISM_LINKS_CLASS | x",
            "dataprism.reidentification | DATAPRISM_REIDENTIFICATION_ROLES | ''"})
    void an_empty_section_above_nothing_bound_starts(String section, String variable, String value) {
        PropertySource<?> empty = yaml(section + ":");
        assertStarts(fromEnvironment(Map.of(variable, value)).withInitializer(
                context -> context.getEnvironment().getPropertySources().addLast(empty)));
    }

    @Test
    void an_empty_section_above_a_boolean_setting_refuses() {
        PropertySource<?> empty = yaml("dataprism.operator:");
        assertSectionRefused(fromEnvironment(Map.of("DATAPRISM_OPERATOR_ENABLED", "true")).withInitializer(
                context -> context.getEnvironment().getPropertySources().addLast(empty)), "dataprism.operator");
    }

    @Test
    void a_name_outside_dataprism_is_not_checked() {
        assertStarts(runner(required()).withPropertyValues("app.example.client=", "app.example.client.timeout=1s"));
    }

    @Test
    void a_source_that_cannot_be_listed_is_asked_for_the_first_tool() {
        assertSectionRefused(runner(required()).withPropertyValues("dataprism.oversight=")
                .withInitializer(context -> context.getEnvironment().getPropertySources()
                        .addLast(unlisted(TOOLS + "[0]", "follow"))), "dataprism.oversight");
    }

    @Test
    void a_source_that_cannot_be_listed_and_has_nothing_hides_nothing() {
        assertStarts(runner(required()).withPropertyValues("dataprism.reidentification=").withInitializer(
                context -> context.getEnvironment().getPropertySources().addLast(unlisted("other", "x"))));
    }

    // ---- an empty list of tools that need approval (OD-381-3) ------------------------------------------------

    private static final String TOOLS = "dataprism.oversight.approval-required-tools";
    private static final String TOOLS_VARIABLE = "DATAPRISM_OVERSIGHT_APPROVALREQUIREDTOOLS";

    @Test
    void an_empty_list_over_the_tools_of_a_lower_source_refuses() {
        PropertySource<?> file = yaml(TOOLS + ": [get_entity_context]");
        assertToolsRefused(fromEnvironment(Map.of(TOOLS_VARIABLE, "")).withInitializer(
                context -> context.getEnvironment().getPropertySources().addLast(file)));
        PropertySource<?> empty = yaml("later-file", TOOLS + ": ${NOT_SET_ANYWHERE:}");
        assertToolsRefused(runner(required()).withInitializer(context -> {
            context.getEnvironment().getPropertySources().addLast(empty);
            context.getEnvironment().getPropertySources().addLast(file);
        }));
        assertToolsRefused(fromEnvironment(Map.of(TOOLS_VARIABLE + "_0", "follow"))
                .withPropertyValues(TOOLS + "="));
    }

    @Test
    void an_empty_list_beside_an_indexed_entry_in_one_source_refuses() {
        assertToolsRefused(runner(required()).withPropertyValues(TOOLS + "=", TOOLS + "[0]=follow"));
    }

    @Test
    void an_empty_list_starts_where_no_source_names_a_tool() {
        assertStarts(fromEnvironment(Map.of(TOOLS_VARIABLE, "")));
        PropertySource<?> file = yaml(TOOLS + ": []");
        assertStarts(fromEnvironment(Map.of(TOOLS_VARIABLE, "")).withInitializer(
                context -> context.getEnvironment().getPropertySources().addLast(file)));
    }

    // The list that counts is not empty: the surface check answers, not this one.
    @Test
    void an_empty_list_below_the_tools_that_count_is_not_refused() {
        PropertySource<?> file = yaml(TOOLS + ": []");
        fromEnvironment(Map.of(TOOLS_VARIABLE + "_0", "follow")).withInitializer(
                context -> context.getEnvironment().getPropertySources().addLast(file))
                .run(result -> assertThat(root(result.getStartupFailure()))
                        .hasMessageStartingWith("OVERSIGHT_REQUIRES_OPERATOR_SURFACE"));
    }

    // A list written as one text, as a properties file writes it, names its tools too.
    @Test
    void an_empty_list_over_tools_written_as_one_value_refuses() {
        assertToolsRefused(fromEnvironment(Map.of(TOOLS_VARIABLE, "")).withInitializer(context -> context
                .getEnvironment().getPropertySources()
                .addLast(new MapPropertySource("file", Map.of(TOOLS, "get_entity_context")))));
    }

    @Test
    void an_empty_list_over_a_list_that_names_no_tool_starts() {
        PropertySource<?> file = yaml(TOOLS + ": ['${NOT_SET_ANYWHERE:}']");
        assertStarts(fromEnvironment(Map.of(TOOLS_VARIABLE, "")).withInitializer(
                context -> context.getEnvironment().getPropertySources().addLast(file)));
        // Written as one text, the names between the commas are blank.
        assertStarts(fromEnvironment(Map.of(TOOLS_VARIABLE, "")).withInitializer(context -> context.getEnvironment()
                .getPropertySources().addLast(new MapPropertySource("file", Map.of(TOOLS, " , ")))));
    }

    private static final String PLAIN = TOOLS_VARIABLE;
    private static final String UNDERSCORED = "DATAPRISM_OVERSIGHT_APPROVAL_REQUIRED_TOOLS";
    private static final String CAMEL = "dataprism.oversight.approvalRequiredTools";
    private static final String SNAKE = "dataprism.oversight.approval_required_tools";

    // One source, two spellings: the binder reads one of them, and either may be the empty one.
    @ParameterizedTest(name = "{0}= beside {1}: refused {2}")
    @CsvSource({
            // The binder reads the name without underscores first, whatever the order.
            PLAIN + ", " + UNDERSCORED + ", true",
            UNDERSCORED + ", " + PLAIN + ", false",
            PLAIN + ", " + UNDERSCORED + "_0, true",
            UNDERSCORED + ", " + PLAIN + "_0, true",
            PLAIN + ", " + PLAIN + "_1, true",
            UNDERSCORED + ", " + UNDERSCORED + "_1, true"})
    void an_empty_environment_variable_never_hides_a_tool_under_another_name(String empty, String named,
            boolean refused) {
        for (boolean emptyFirst : new boolean[] {true, false}) {
            assertNeverOff(fromEnvironment(ordered(empty, named, emptyFirst)), refused);
        }
    }

    @ParameterizedTest(name = "{0}= beside {1}, empty one first {2}: refused {3}")
    @CsvSource({
            // The dashed name is read first; of the other two, camel case here, however the source orders them.
            TOOLS + ", " + CAMEL + ", true, true", TOOLS + ", " + CAMEL + ", false, true",
            CAMEL + ", " + TOOLS + ", true, false", CAMEL + ", " + TOOLS + ", false, false",
            TOOLS + ", " + SNAKE + ", true, true",
            CAMEL + ", " + SNAKE + ", true, true", CAMEL + ", " + SNAKE + ", false, true",
            TOOLS + ", " + TOOLS + "[0], true, true", CAMEL + ", " + TOOLS + "[0], true, true",
            TOOLS + ", " + CAMEL + "[0], true, true", TOOLS + ", " + TOOLS + "[1], true, true",
            TOOLS + ", " + CAMEL + "[1], false, true"})
    void an_empty_property_never_hides_a_tool_under_another_name(String empty, String named, boolean emptyFirst,
            boolean refused) {
        PropertySource<?> source = new MapPropertySource("two", ordered(empty, named, emptyFirst));
        assertNeverOff(with(source), refused);
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "dataprism.oversight:\n  approval-required-tools: ''\n  approvalRequiredTools: follow",
            "dataprism.oversight:\n  approvalRequiredTools: follow\n  approval-required-tools:",
            "dataprism.oversight:\n  approval-required-tools: []\n  approvalRequiredTools: [follow]",
            "dataprism.oversight:\n  approval-required-tools: ''\n  approvalRequiredTools: [follow]"})
    void an_empty_yaml_list_never_hides_a_tool_under_another_name(String text) {
        assertToolsRefused(with(yaml(text)));
    }

    // An unlisted source is asked for the list by name, as a value or as its first element.
    @Test
    void an_empty_list_over_a_value_in_an_unlisted_source_refuses() {
        for (String property : new String[] {TOOLS, TOOLS + "[0]"}) {
            assertToolsRefused(fromEnvironment(Map.of(TOOLS_VARIABLE, "")).withInitializer(
                    context -> context.getEnvironment().getPropertySources().addLast(unlisted(property, "follow"))));
        }
    }

    // An application with setEnvironmentPrefix reads APP2_DATAPRISM_..., under both spellings too.
    @Test
    void the_other_spelling_is_found_under_an_environment_prefix() {
        assertToolsRefused(runner(required()).withInitializer(context -> context.getEnvironment().getPropertySources()
                .replace("systemEnvironment", new Prefixed(
                        ordered("APP2_" + PLAIN, "APP2_" + UNDERSCORED + "_1", true)))));
    }

    // The digit of the prefix is no index: the variable is still the list written as one value.
    @Test
    void a_tool_written_as_one_value_is_found_under_a_prefix_with_a_digit() {
        assertToolsRefused(runner(required()).withInitializer(context -> context.getEnvironment().getPropertySources()
                .replace("systemEnvironment", new Prefixed(
                        ordered("APP2_" + PLAIN, "APP2_" + UNDERSCORED, true)))));
    }

    @ParameterizedTest
    @ValueSource(strings = {PLAIN, UNDERSCORED, CAMEL, SNAKE})
    void an_empty_list_under_one_spelling_with_no_tool_named_starts(String name) {
        if (name.startsWith("DATAPRISM_")) {
            assertStarts(fromEnvironment(Map.of(name, "")));
            assertStarts(fromEnvironment(ordered(name, "UNRELATED_1", true)));
        } else {
            assertStarts(with(new MapPropertySource("one", Map.of(name, ""))));
        }
    }

    @Test
    void an_empty_list_under_two_spellings_with_no_tool_named_starts() {
        assertStarts(fromEnvironment(Map.of(PLAIN, "", UNDERSCORED, "")));
        assertStarts(with(new MapPropertySource("two", Map.of(TOOLS, "", CAMEL, ""))));
    }

    // "An empty value from any source counts" means the value that is read, which is the highest one.
    @Test
    void an_empty_key_below_a_value_that_is_set_is_not_refused() {
        PropertySource<?> file = yaml("dataprism.limits.request-timeout:");
        fromEnvironment(Map.of("DATAPRISM_LIMITS_REQUESTTIMEOUT", "5s")).withInitializer(
                context -> context.getEnvironment().getPropertySources().addLast(file))
                .run(result -> {
                    assertThat(result).hasNotFailed();
                    assertThat(result.getBean(DataPrismProperties.class).getLimits().getRequestTimeout())
                            .isEqualTo(Duration.ofSeconds(5));
                });
    }

    private static final class Prefixed extends SystemEnvironmentPropertySource implements PropertySourceInfo {
        private Prefixed(Map<String, Object> variables) {
            super("systemEnvironment", variables);
        }

        @Override
        public String getPrefix() {
            return "app2";
        }
    }

    private static Map<String, Object> ordered(String empty, String named, boolean emptyFirst) {
        Map<String, Object> values = new LinkedHashMap<>();
        if (emptyFirst) {
            values.put(empty, "");
        }
        values.put(named, "follow");
        values.put(empty, "");
        return values;
    }

    private static WebApplicationContextRunner with(PropertySource<?> source) {
        return runner(required()).withInitializer(
                context -> context.getEnvironment().getPropertySources().addFirst(source));
    }

    // Refused here, or the tool is in force, which without an operator surface is the next check's refusal.
    private static void assertNeverOff(WebApplicationContextRunner runner, boolean refused) {
        if (refused) {
            assertToolsRefused(runner);
        } else {
            runner.run(result -> assertThat(root(result.getStartupFailure()))
                    .hasMessageStartingWith("OVERSIGHT_REQUIRES_OPERATOR_SURFACE"));
        }
    }

    @Test
    void an_empty_list_value_for_a_key_of_the_table_refuses() {
        String key = "dataprism.oversight.caller-rate-limit.requests";
        assertRefused(runner(required()).withInitializer(context -> context.getEnvironment().getPropertySources()
                .addFirst(new MapPropertySource("json", Map.of(key, List.of())))),
                "INVALID_OVERSIGHT_LIMIT", key);
    }

    // ---- a composite, and sources that fail (f-chxh, f-d4nj) -------------------------------------------------

    @ParameterizedTest(name = "an empty list in a composite, written {0}, refuses over the tool below it")
    @ValueSource(strings = {"''", "${NOT_SET_ANYWHERE:}"})
    void an_empty_list_over_a_tool_of_the_same_composite_refuses(String empty) {
        assertToolsRefused(with(composite("shared", yaml("higher", TOOLS + ": " + empty),
                yaml("lower", TOOLS + ": get_entity_context"))));
    }

    @Test
    void an_empty_list_over_a_tool_in_a_composite_inside_a_composite_refuses() {
        assertToolsRefused(with(composite("outer", composite("inner", yaml("higher", TOOLS + ": ''"),
                yaml("lower", TOOLS + ": follow")))));
    }

    @Test
    void an_empty_list_in_a_composite_with_no_tool_starts() {
        assertStarts(with(composite("shared", yaml("higher", TOOLS + ": ''"), yaml("lower", TOOLS + ": []"))));
    }

    @Configuration(proxyBeanMethods = false)
    @org.springframework.context.annotation.PropertySource(name = "shared",
            value = "file:${test.tools-directory}/tools.properties")
    @org.springframework.context.annotation.PropertySource(name = "shared",
            value = "file:${test.tools-directory}/empty.properties")
    @Import(Bound.class)
    static class TwoFilesUnderOneName {
    }

    @Test
    void a_started_application_refuses_two_files_under_one_name_that_empty_the_list(@TempDir Path directory)
            throws IOException {
        Files.writeString(directory.resolve("tools.properties"), TOOLS + "=get_entity_context\n");
        Files.writeString(directory.resolve("empty.properties"), TOOLS + "=\n");
        SpringApplication application = new SpringApplication(TwoFilesUnderOneName.class);
        application.setWebApplicationType(WebApplicationType.NONE);
        Assertions.assertThatThrownBy(() -> application.run("--test.tools-directory=" + directory))
                .rootCause().isInstanceOf(DataPrismConfigurationException.class)
                .hasMessageStartingWith("INVALID_CONFIG_SHAPE: " + TOOLS + " is set but empty, and a tool");
    }

    @ParameterizedTest(name = "a source that fails for another property, tool named: {0}")
    @ValueSource(booleans = {false, true})
    void a_source_that_fails_for_another_property_is_not_asked_for_it(boolean named) {
        Map<String, Object> values = new LinkedHashMap<>(Map.of(TOOLS, "", "other", "x"));
        if (named) {
            values.put(TOOLS + "[0]", "follow");
        }
        assertToolsRefusedOnlyIf(named, with(new MapPropertySource("failing", values) {
            @Override
            public Object getProperty(String name) {
                if (name.equals("other")) {
                    throw new IllegalStateException("not readable");
                }
                return super.getProperty(name);
            }
        }));
    }

    @ParameterizedTest(name = "a map that cannot be listed, tool named: {0}")
    @ValueSource(booleans = {false, true})
    void a_map_that_cannot_be_listed_is_asked_by_name(boolean named) {
        Map<String, Object> values = named ? Map.of(TOOLS, "follow") : Map.of("other", "x");
        Map<String, Object> unlistable = new AbstractMap<>() {
            @Override
            public Object get(Object key) {
                return values.get(key);
            }

            @Override
            public boolean containsKey(Object key) {
                return values.containsKey(key);
            }

            @Override
            public Set<Map.Entry<String, Object>> entrySet() {
                throw new UnsupportedOperationException("cannot be listed");
            }
        };
        assertToolsRefusedOnlyIf(named, fromEnvironment(Map.of(TOOLS_VARIABLE, "")).withInitializer(context -> context
                .getEnvironment().getPropertySources().addLast(new MapPropertySource("unlistable", unlistable))));
    }

    private static CompositePropertySource composite(String name, PropertySource<?>... sources) {
        CompositePropertySource composite = new CompositePropertySource(name);
        for (PropertySource<?> source : sources) {
            composite.addPropertySource(source);
        }
        return composite;
    }

    private static void assertToolsRefusedOnlyIf(boolean refused, WebApplicationContextRunner runner) {
        if (refused) {
            assertToolsRefused(runner);
        } else {
            assertStarts(runner);
        }
    }

    // ---- an entry that the binder drops (OD-404-1) -----------------------------------------------------------

    private static final String TYPES = "dataprism.audit.entity-types";
    private static final String TYPES_VARIABLE = "DATAPRISM_AUDIT_ENTITY_TYPES";

    // Only a name with a dash has a spelling with underscores that the binder cannot match to it.
    static List<String> dashedLists() {
        List<String> lists = new ArrayList<>();
        lists(DataPrismProperties.class, "dataprism", lists);
        lists.removeIf(list -> !list.contains("-"));
        assertThat(lists).hasSize(7);
        return lists;
    }

    private static void lists(Class<?> type, String prefix, List<String> found) {
        for (Method method : type.getMethods()) {
            String name = method.getName();
            if (method.getDeclaringClass() == Object.class || method.getParameterCount() != 0
                    || !name.startsWith("get")) {
                continue;
            }
            String property = prefix + "." + dashed(name.substring(3));
            if (method.getGenericReturnType() instanceof ParameterizedType generic) {
                if (generic.getRawType() == List.class && generic.getActualTypeArguments()[0] == String.class) {
                    found.add(property);
                }
            } else if (method.getReturnType().getPackageName().startsWith("io.github.aindriub.")
                    && !method.getReturnType().isEnum()) {
                lists(method.getReturnType(), property, found);
            }
        }
    }

    @ParameterizedTest(name = "the second entry of {0} alone refuses")
    @MethodSource("dashedLists")
    void an_entry_without_the_one_before_it_refuses(String list) {
        Map<String, String> others = required();
        others.keySet().removeIf(key -> key.startsWith(list));
        String variable = list.replace('.', '_').replace('-', '_').toUpperCase(Locale.ROOT) + "_1";
        assertDropped(runner(others).withInitializer(context -> context.getEnvironment().getPropertySources()
                .replace("systemEnvironment",
                        new SystemEnvironmentPropertySource("systemEnvironment", Map.of(variable, "x")))), list + "[1]");
    }

    @Test
    void an_entry_over_a_list_in_a_file_refuses() {
        PropertySource<?> file = yaml(TOOLS + ": [get_entity_context]");
        assertDropped(fromEnvironment(Map.of(UNDERSCORED + "_1", "follow")).withInitializer(
                context -> context.getEnvironment().getPropertySources().addLast(file)), TOOLS + "[1]");
    }

    @ParameterizedTest(name = "{0} beside {1} refuses the entry {2}")
    @CsvSource({
            UNDERSCORED + "_0, " + UNDERSCORED + "_2, 2",
            PLAIN + ", " + UNDERSCORED + "_1, 1",
            PLAIN + ", " + UNDERSCORED + "_0, 0",
            UNDERSCORED + "_0, " + UNDERSCORED + "_01, 1",
            UNDERSCORED + "_0, " + UNDERSCORED + "_00, 0"})
    void an_entry_that_is_not_read_refuses(String read, String dropped, int index) {
        assertDropped(fromEnvironment(Map.of(read, "follow", dropped, "get_entity_context")), TOOLS + "[" + index + "]");
    }

    @Test
    void an_entry_under_an_environment_prefix_refuses() {
        assertDropped(runner(required()).withInitializer(context -> context.getEnvironment().getPropertySources()
                .replace("systemEnvironment", new Prefixed(Map.of("APP2_" + TYPES_VARIABLE + "_1", "LOAN")))),
                TYPES + "[1]");
    }

    @ParameterizedTest(name = "a blank entry, {0}, loses nothing")
    @ValueSource(strings = {"", "  ", "${NOT_SET_ANYWHERE:}"})
    void a_blank_entry_that_is_not_read_starts(String blank) {
        assertBinds(fromEnvironment(Map.of(TYPES_VARIABLE + "_1", blank, TYPES_VARIABLE + "_FILE", "x",
                TYPES_VARIABLE + "_1_FILE", "x")), List.of());
    }

    @Test
    void an_entry_below_a_list_from_a_higher_source_starts() {
        for (String higher : new String[] {TYPES + "[0]=CUSTOMER", TYPES + "=CUSTOMER"}) {
            assertBinds(fromEnvironment(Map.of(TYPES_VARIABLE + "_1", "LOAN")).withPropertyValues(higher),
                    List.of("CUSTOMER"));
        }
    }

    @Test
    void entries_from_zero_in_both_spellings_are_all_bound() {
        assertBinds(fromEnvironment(Map.of("DATAPRISM_AUDIT_ENTITYTYPES_0", "CUSTOMER", TYPES_VARIABLE + "_1", "LOAN",
                "DATAPRISM_AUDIT_ENTITYTYPES_2", "ACCOUNT")), List.of("CUSTOMER", "LOAN", "ACCOUNT"));
    }

    @Test
    void a_gap_in_the_spelling_without_underscores_still_refuses() {
        assertDropped(fromEnvironment(Map.of("DATAPRISM_AUDIT_ENTITYTYPES_1", "LOAN")), TYPES + "[1]");
    }

    // These three lists are bound before the check for dropped entries runs, so Spring's binder refuses them.
    @ParameterizedTest(name = "{0}_1 alone is refused by the binder, without the code")
    @ValueSource(strings = {TOOLS_VARIABLE, "DATAPRISM_SECURITYPOLICY_ALLOWEDCLIENTS",
            "DATAPRISM_JSONSOURCES_CONFIGLOCATION"})
    void an_early_bound_list_with_a_gap_is_refused_by_the_binder(String variable) {
        fromEnvironment(Map.of(variable + "_1", "follow")).run(result -> {
            assertThat(result).hasFailed();
            assertThat(root(result.getStartupFailure()))
                    .isInstanceOf(UnboundConfigurationPropertiesException.class);
            assertThat(stackTrace(result.getStartupFailure())).doesNotContain("INVALID_CONFIG_SHAPE");
        });
    }

    // Both orders: which variable comes first must not decide anything.
    @ParameterizedTest(name = "two spellings of an entry of {0}, or of the list as one value")
    @MethodSource("dashedLists")
    void two_spellings_with_two_values_refuse_and_with_one_value_start(String list) {
        String underscored = list.replace('.', '_').replace('-', '_').toUpperCase(Locale.ROOT);
        String plain = list.replace('.', '_').replace("-", "").toUpperCase(Locale.ROOT);
        for (String suffix : new String[] {"_0", ""}) {
            String named = suffix.isEmpty() ? list : list + "[0]";
            for (List<String> order : List.of(List.of(plain + suffix, underscored + suffix),
                    List.of(underscored + suffix, plain + suffix))) {
                Assertions.assertThatThrownBy(() -> refuse(order.get(0), "one", order.get(1), "two"))
                        .isInstanceOf(DataPrismConfigurationException.class)
                        .hasMessage("INVALID_CONFIG_SHAPE: " + named + SPELLINGS);
                Assertions.assertThatCode(() -> refuse(order.get(0), "one", order.get(1), "one"))
                        .doesNotThrowAnyException();
            }
        }
    }

    @Test
    void a_tool_in_a_second_spelling_is_not_silently_left_out() {
        assertRefusedWith(fromEnvironment(Map.of(UNDERSCORED + "_0", "get_entity_context", PLAIN + "_0", "follow")),
                "INVALID_CONFIG_SHAPE: " + TOOLS + "[0]" + SPELLINGS);
    }

    @Test
    void two_spellings_of_the_one_value_refuse_under_a_prefix_with_a_digit() {
        assertRefusedWith(runner(required()).withInitializer(context -> context.getEnvironment().getPropertySources()
                .replace("systemEnvironment", new Prefixed(Map.of("APP2_" + TYPES_VARIABLE, "LOAN",
                        "APP2_DATAPRISM_AUDIT_ENTITYTYPES", "CUSTOMER")))),
                "INVALID_CONFIG_SHAPE: " + TYPES + SPELLINGS);
    }

    @Test
    void the_same_entry_in_both_spellings_starts() {
        assertBinds(fromEnvironment(Map.of(TYPES_VARIABLE + "_0", "LOAN", "DATAPRISM_AUDIT_ENTITYTYPES_0", "LOAN",
                "SAME", "LOAN")), List.of("LOAN"));
        assertBinds(fromEnvironment(Map.of(TYPES_VARIABLE + "_0", "${SAME}", "DATAPRISM_AUDIT_ENTITYTYPES_0", "LOAN",
                "SAME", "LOAN")), List.of("LOAN"));
    }

    // The exception for a circular placeholder repeats the value, so none may be kept as a cause.
    @ParameterizedTest(name = "a circular placeholder in {2} beside {0}={1}")
    @CsvSource({
            PLAIN + "_0, follow, " + UNDERSCORED + "_2, [2] is not read",
            PLAIN + "_0, follow, " + UNDERSCORED + "_0, [0] is not read from every",
            PLAIN + ", follow, " + UNDERSCORED + ", tools is not read from every",
            PLAIN + ", '', " + UNDERSCORED + "_1, tools is set but empty"})
    void a_dropped_entry_that_cannot_be_resolved_refuses_without_its_value(String read, String value,
            String circular, String text) {
        fromEnvironment(Map.of(read, value, circular, "${LOOP_VALUE}",
                "LOOP_VALUE", "${LOOP_VALUE}")).run(result -> {
                    Throwable failure = result.getStartupFailure();
                    assertThat(root(failure)).isInstanceOf(DataPrismConfigurationException.class)
                            .hasMessageStartingWith("INVALID_CONFIG_SHAPE: ");
                    assertThat(failure).hasStackTraceContaining(text)
                            .satisfies(thrown -> assertThat(stackTrace(thrown)).doesNotContain("LOOP_VALUE"));
                });
    }

    private static final String SPELLINGS =
            " is not read from every variable that spells it, and their values differ: keep one spelling";

    private static void refuse(String first, String one, String second, String two) {
        Map<String, Object> variables = new LinkedHashMap<>();
        variables.put(first, one);
        variables.put(second, two);
        StandardEnvironment environment = new StandardEnvironment();
        environment.getPropertySources().replace("systemEnvironment",
                new SystemEnvironmentPropertySource("systemEnvironment", variables));
        EmptySettings.refuse(environment);
    }

    private static String stackTrace(Throwable thrown) {
        StringWriter text = new StringWriter();
        thrown.printStackTrace(new PrintWriter(text));
        return text.toString();
    }

    private static void assertDropped(WebApplicationContextRunner runner, String entry) {
        assertRefusedWith(runner, "INVALID_CONFIG_SHAPE: " + entry + " is not read: number the entries from 0 "
                + "without a gap, or write the list as one value");
    }

    private static void assertBinds(WebApplicationContextRunner runner, List<String> entityTypes) {
        runner.run(result -> {
            assertThat(result).hasNotFailed();
            assertThat(result.getBean(DataPrismProperties.class).getAudit().getEntityTypes())
                    .isEqualTo(entityTypes);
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

        public List<Nested> getListed() {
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
        assertRefusedWith(runner, "INVALID_CONFIG_SHAPE: " + section + " is set but empty, which hides the settings "
                + "below it: remove it, or write them under it");
    }

    private static void assertToolsRefused(WebApplicationContextRunner runner) {
        assertRefusedWith(runner, "INVALID_CONFIG_SHAPE: " + TOOLS + " is set but empty, and a tool is named for it "
                + "too: remove the empty value, or name the tools in it");
    }

    private static void assertRefusedWith(WebApplicationContextRunner runner, String message) {
        runner.run(result -> {
            assertThat(result).hasFailed();
            assertThat(root(result.getStartupFailure()))
                    .isInstanceOf(DataPrismConfigurationException.class)
                    .hasMessage(message);
        });
    }

    private static void assertStarts(WebApplicationContextRunner runner) {
        runner.run(result -> assertThat(result).hasNotFailed());
    }

    private static PropertySource<?> yaml(String text) {
        return yaml("test-yaml", text);
    }

    private static PropertySource<?> yaml(String name, String text) {
        try {
            return new YamlPropertySourceLoader()
                    .load(name, new ByteArrayResource(text.getBytes(StandardCharsets.UTF_8))).getFirst();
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
