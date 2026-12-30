package io.github.aindriub.dataprism.spring.boot;

import io.github.aindriub.dataprism.annotations.LlmExposedModel;
import io.github.aindriub.dataprism.annotations.NonSensitive;
import io.github.aindriub.dataprism.core.link.FollowPayload;
import io.github.aindriub.dataprism.core.link.LinkBinding;
import io.github.aindriub.dataprism.core.link.LinkCodec;
import io.github.aindriub.dataprism.core.link.LinkRelation;
import io.github.aindriub.dataprism.core.link.SealResult;
import io.github.aindriub.dataprism.core.metrics.PrivacyMetrics;
import io.github.aindriub.dataprism.core.model.Capability;
import io.github.aindriub.dataprism.core.model.InvestigationContext;
import io.github.aindriub.dataprism.core.model.PrivacyContext;
import io.github.aindriub.dataprism.core.model.PrivacyScopeType;
import io.github.aindriub.dataprism.core.model.PseudonymisationVersion;
import io.github.aindriub.dataprism.core.model.SourceGrant;
import io.github.aindriub.dataprism.core.refusal.PrivacyRefusedException;
import io.github.aindriub.dataprism.core.spi.DataRequest;
import io.github.aindriub.dataprism.core.spi.DataSourceAdapter;
import io.github.aindriub.dataprism.core.spi.IdentityResolver;
import io.github.aindriub.dataprism.core.spi.KeyNamespace;
import io.github.aindriub.dataprism.core.spi.PassThroughIdentityResolver;
import io.github.aindriub.dataprism.core.spi.SourceDescription;
import io.github.aindriub.dataprism.core.spi.ValueTokenSource;
import io.github.aindriub.dataprism.orchestration.ContextOrchestrator;
import io.github.aindriub.dataprism.orchestration.ContextRequest;
import io.github.aindriub.dataprism.orchestration.ContextResponse;
import io.github.aindriub.dataprism.orchestration.OrchestrationOptions;
import io.github.aindriub.dataprism.orchestration.SourceAliasing;
import io.github.aindriub.dataprism.orchestration.SourceResult;
import io.github.aindriub.dataprism.orchestration.batch.BatchRequest;
import io.github.aindriub.dataprism.orchestration.batch.BatchResponse;
import io.github.aindriub.dataprism.orchestration.batch.BatchSettings;
import io.github.aindriub.dataprism.orchestration.bulk.BulkFollowRequest;
import io.github.aindriub.dataprism.orchestration.bulk.BulkFollowResponse;
import io.github.aindriub.dataprism.orchestration.bulk.BulkSettings;
import io.github.aindriub.dataprism.audit.AuditSink;
import io.modelcontextprotocol.common.McpTransportContext;
import io.modelcontextprotocol.server.McpTransportContextExtractor;
import jakarta.servlet.http.HttpServletRequest;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.assertj.AssertableWebApplicationContext;
import org.springframework.boot.test.context.runner.WebApplicationContextRunner;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.SystemEnvironmentPropertySource;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.stream.IntStream;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * {@code dataprism.limits.*-source*}, {@code dataprism.batch.*} and {@code dataprism.bulk.*}: the defaults, that
 * each key changes what the orchestrator bean answers, and what refuses startup, naming the property only.
 */
@Timeout(value = 60, threadMode = Timeout.ThreadMode.SEPARATE_THREAD)
@ExtendWith(OutputCaptureExtension.class)
class BatchAndBulkConfigurationTest {

    @LlmExposedModel
    public record Row(@NonSensitive(reason = "test") String mark) {
    }

    @LlmExposedModel
    public record Parcel(@NonSensitive(reason = "test") List<Row> rows) {
    }

    private static final String[] LINKS = {"dataprism.links.enabled=true", "dataprism.links.key-id=lk1",
            "dataprism.links.keys.lk1.environment-variable=LINK_REF"};
    private static final Instant SCOPE_END = Instant.parse("2090-01-01T00:00:00Z");

    private static volatile int rows;

    private final WebApplicationContextRunner context = new WebApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(DataPrismAutoConfiguration.class, McpSecurityWiring.class,
                    io.github.aindriub.dataprism.spring.boot.jwt.JwtDecoderSupport.Configuration.class))
            .withUserConfiguration(Integrations.class)
            .withPropertyValues(OversightConfigurationTest.base("single-node"));

    @BeforeEach
    void reset() {
        rows = 1;
    }

    // ---- AC1: nothing set -------------------------------------------------------------------------------------

    @Test
    void with_nothing_set_the_three_operations_run_with_the_defaults_of_the_contract() {
        context.withPropertyValues(LINKS).run(result -> {
            assertThat(result).hasNotFailed();
            OrchestrationOptions options = result.getBean(OrchestrationOptions.class);
            assertThat(options.batch()).isEqualTo(BatchSettings.defaults());
            assertThat(options.bulk()).isEqualTo(BulkSettings.defaults());
            var limits = result.getBean(io.github.aindriub.dataprism.core.limits.RequestLimits.class);
            assertThat(limits.maxRecordsPerSource()).isEqualTo(60);
            assertThat(limits.maxSourceResponseBytes()).isEqualTo(64 * 1024);

            assertThat(single(result).sources().values().iterator().next().status()).isEqualTo("ANSWERED");
            assertThat(batch(result, 16).summary().done()).isEqualTo(16);
            assertThat(refusalCode(() -> batch(result, 17))).isEqualTo("BATCH_TOO_LARGE");
            assertThat(bulk(result, "K-1").targets().values()).singleElement()
                    .satisfies(target -> assertThat(target.counts()).containsExactly(Map.entry("ANSWERED", 1)));
        });
    }

    // ---- AC2: each key reaches the running behaviour ----------------------------------------------------------

    @Test
    void max_records_per_source_cuts_a_source_at_that_many_records() {
        rows = 10;
        context.withPropertyValues(LINKS).withPropertyValues("dataprism.limits.max-records-per-source=3")
                .run(result -> {
                    SourceResult source = single(result).sources().values().iterator().next();
                    assertThat(source.entity().get("rows")).hasSize(2);
                    assertThat(source.truncated()).singleElement()
                            .satisfies(marker -> assertThat(marker.omitted()).isEqualTo(8));
                });
    }

    @Test
    void max_source_response_size_cuts_a_source_at_that_size() {
        rows = 50;
        context.withPropertyValues(LINKS).run(result -> assertThat(
                single(result).sources().values().iterator().next().truncated()).isEmpty());
        context.withPropertyValues(LINKS).withPropertyValues("dataprism.limits.max-source-response-size=2KB")
                .run(result -> assertThat(single(result).sources().values().iterator().next().truncated()).isNotEmpty());
    }

    @Test
    void the_batch_default_size_and_ceiling_bound_a_batch() {
        context.withPropertyValues("dataprism.batch.default-size=1").run(result -> {
            assertThat(batch(result, 1).summary().done()).isEqualTo(1);
            assertThat(refusalCode(() -> batch(result, 2))).isEqualTo("BATCH_TOO_LARGE");
        });
        context.withPropertyValues("dataprism.batch.ceiling=70", "dataprism.batch.default-size=70")
                .run(result -> assertThat(batch(result, 70).summary().done()).isEqualTo(70));
    }

    @Test
    void the_first_scope_pattern_that_matches_sets_the_size() {
        context.withPropertyValues("dataprism.batch.scope-sizes[0]=OTHER-*=9", "dataprism.batch.scope-sizes[1]=CASE-* = 2")
                .run(result -> {
                    assertThat(batch(result, 2).summary().done()).isEqualTo(2);
                    assertThat(refusalCode(() -> batch(result, 3))).isEqualTo("BATCH_TOO_LARGE");
                });
        context.withPropertyValues("dataprism.batch.scope-sizes=CASE-1=3,CASE-*=1")
                .run(result -> assertThat(batch(result, 3).summary().done()).isEqualTo(3));
        context.withPropertyValues("dataprism.batch.scope-sizes=CASE-*=1,CASE-1=3")
                .run(result -> assertThat(refusalCode(() -> batch(result, 2))).isEqualTo("BATCH_TOO_LARGE"));
    }

    @Test
    void the_batch_response_size_caps_the_whole_batch_body() {
        rows = 20;
        WebApplicationContextRunner small = context.withPropertyValues("dataprism.limits.max-response-size=2KB");
        small.run(result -> assertThat(batch(result, 8).summary().deferred()).isPositive());
        small.withPropertyValues("dataprism.batch.max-response-size=64KB")
                .run(result -> assertThat(batch(result, 8).summary().done()).isEqualTo(8));
    }

    @Test
    void the_batch_deadline_defers_the_items_it_leaves_no_time_to_start() {
        WebApplicationContextRunner slow = context.withPropertyValues("dataprism.limits.per-source-timeout=1s",
                "dataprism.limits.max-concurrency=1");
        slow.run(result -> assertThat(slowBatch(result).results().get(1).outcome())
                .isEqualTo(BatchResponse.Outcome.DONE));
        slow.withPropertyValues("dataprism.batch.deadline=1s")
                .run(result -> assertThat(slowBatch(result).results().get(1).outcome())
                        .isEqualTo(BatchResponse.Outcome.DEFERRED));
    }

    @Test
    void the_bulk_link_limit_refuses_a_longer_call() {
        context.withPropertyValues(LINKS).withPropertyValues("dataprism.bulk.max-links=2").run(result -> {
            assertThat(bulk(result, "K-1", "K-2").requested()).isEqualTo(2);
            assertThat(refusalCode(() -> bulk(result, "K-1", "K-2", "K-3"))).isEqualTo("BULK_TOO_LARGE");
        });
    }

    @Test
    void the_exception_link_limit_bounds_the_drill_in_links() {
        context.withPropertyValues(LINKS).run(result -> assertThat(
                bulk(result, "none-1", "none-2", "none-3").exceptions()).hasSize(3));
        context.withPropertyValues(LINKS).withPropertyValues("dataprism.bulk.max-exception-links=1")
                .run(result -> assertThat(bulk(result, "none-1", "none-2", "none-3").exceptions()).hasSize(1));
    }

    @Test
    void the_bulk_deadline_defers_the_links_it_leaves_no_time_to_start() {
        WebApplicationContextRunner slow = context.withPropertyValues(LINKS)
                .withPropertyValues("dataprism.limits.per-source-timeout=1s", "dataprism.limits.max-concurrency=1");
        slow.run(result -> assertThat(bulk(result, "slow", "K-2").deferredBy()).isNull());
        slow.withPropertyValues("dataprism.bulk.deadline=1s").run(result ->
                assertThat(bulk(result, "slow", "K-2").deferredBy())
                        .isEqualTo(BulkFollowResponse.DeferredBy.DEADLINE));
    }

    // ---- defaults that follow another setting ------------------------------------------------------------------

    @Test
    void an_unset_cap_follows_a_smaller_whole_call_cap() {
        context.withPropertyValues("dataprism.limits.max-records=50", "dataprism.limits.max-response-size=32KB")
                .run(result -> {
                    assertThat(result).hasNotFailed();
                    var limits = result.getBean(io.github.aindriub.dataprism.core.limits.RequestLimits.class);
                    assertThat(limits.maxRecordsPerSource()).isEqualTo(50);
                    assertThat(limits.maxSourceResponseBytes()).isEqualTo(32 * 1024);
                });
        // A default taken from a max-records of 1 still starts, though 1 cannot be set.
        context.withPropertyValues("dataprism.limits.max-records=1").run(result -> assertThat(result).hasNotFailed());
    }

    @Test
    void an_unset_deadline_follows_a_longer_per_source_timeout() {
        context.withPropertyValues("dataprism.limits.per-source-timeout=40s",
                "dataprism.limits.request-timeout=40s").run(result -> {
                    assertThat(result).hasNotFailed();
                    OrchestrationOptions options = result.getBean(OrchestrationOptions.class);
                    assertThat(options.batch().deadline()).isEqualTo(Duration.ofSeconds(40));
                    assertThat(options.bulk().deadline()).isEqualTo(Duration.ofSeconds(40));
                });
    }

    @Test
    void an_unset_exception_link_limit_follows_a_smaller_link_limit() {
        context.withPropertyValues("dataprism.bulk.max-links=7").run(result -> assertThat(
                result.getBean(OrchestrationOptions.class).bulk().maxExceptionLinks()).isEqualTo(7));
    }

    @Test
    void a_deadline_too_long_to_count_in_nanoseconds_still_answers() {
        context.withPropertyValues("dataprism.batch.deadline=PT10000000H", "dataprism.bulk.deadline=PT10000000H")
                .withPropertyValues(LINKS).run(result -> {
                    assertThat(batch(result, 2).summary().done()).isEqualTo(2);
                    assertThat(bulk(result, "K-1").deferredBy()).isNull();
                });
    }

    // ---- AC3: boundaries ---------------------------------------------------------------------------------------

    @ParameterizedTest(name = "{0} with {1} starts")
    @CsvSource(delimiter = '|', value = {
            "limits.max-records-per-source=2 |",
            "limits.max-records-per-source=500 |",
            "limits.max-records-per-source=2 | limits.max-records=2",
            "limits.max-source-response-size=1B |",
            "limits.max-source-response-size=512KB |",
            "batch.default-size=1 |",
            "batch.default-size=64 |",
            "batch.default-size=+5 |",
            "batch.default-size=' 5 ' |",
            "batch.default-size=007 |",
            "batch.ceiling=16 |",
            "batch.ceiling=2147483647 |",
            "batch.ceiling=1 | batch.default-size=1",
            "batch.scope-sizes=CASE-1=64 |",
            "batch.scope-sizes=*=1 |",
            // The entry is split at its last '=', so this pattern holds one.
            "batch.scope-sizes=CASE-1=5=6 |",
            "batch.max-response-size=512KB |",
            "batch.max-response-size=2147483647B |",
            "batch.deadline=3s |",
            "bulk.max-links=1 |",
            "bulk.max-links=2147483647 |",
            "bulk.max-exception-links=100 |",
            "bulk.max-exception-links=1 |",
            "bulk.deadline=3s |"})
    void the_last_good_value_starts(String setting, String other) {
        withSettings(setting, other).run(result -> assertThat(result).hasNotFailed());
    }

    @ParameterizedTest(name = "{0} with {1} refuses {2}")
    @CsvSource(delimiter = '|', value = {
            "limits.max-records-per-source=1 | | INVALID_REQUEST_LIMITS",
            "limits.max-records-per-source=-7919 | | INVALID_REQUEST_LIMITS",
            "limits.max-records-per-source=501 | | INVALID_REQUEST_LIMITS",
            "limits.max-records-per-source=2 | limits.max-records=1 | INVALID_REQUEST_LIMITS",
            "limits.max-records-per-source=2147483648 | | INVALID_REQUEST_LIMITS",
            "limits.max-records-per-source=12.5 | | INVALID_REQUEST_LIMITS",
            "limits.max-source-response-size=0B | | INVALID_REQUEST_LIMITS",
            "limits.max-source-response-size=-7919B | | INVALID_REQUEST_LIMITS",
            "limits.max-source-response-size=524289B | | INVALID_REQUEST_LIMITS",
            "limits.max-source-response-size=99999999999999999999B | | INVALID_REQUEST_LIMITS",
            "limits.max-source-response-size=9999999999999GB | | INVALID_REQUEST_LIMITS",
            "limits.max-source-response-size=lots | | INVALID_REQUEST_LIMITS",
            "batch.default-size=0 | | INVALID_BATCH_SETTING",
            "batch.default-size=65 | | INVALID_BATCH_SETTING",
            "batch.default-size=16.0 | | INVALID_BATCH_SETTING",
            "batch.default-size=1e3 | | INVALID_BATCH_SETTING",
            "batch.default-size=0x10 | | INVALID_BATCH_SETTING",
            "batch.default-size=1_000 | | INVALID_BATCH_SETTING",
            "batch.default-size=five | | INVALID_BATCH_SETTING",
            "batch.ceiling=15 | | INVALID_BATCH_SETTING",
            "batch.ceiling=0 | batch.default-size=1 | INVALID_BATCH_SETTING",
            "batch.ceiling=-7919 | | INVALID_BATCH_SETTING",
            "batch.ceiling=2147483648 | | INVALID_BATCH_SETTING",
            "batch.ceiling=99999999999999999999 | | INVALID_BATCH_SETTING",
            "batch.scope-sizes=CASE-1=65 | | INVALID_BATCH_SETTING",
            "batch.scope-sizes=CASE-1=0 | | INVALID_BATCH_SETTING",
            "batch.scope-sizes=CASE-1=7919.5 | | INVALID_BATCH_SETTING",
            "batch.scope-sizes=CASE-1= | | INVALID_BATCH_SETTING",
            "batch.scope-sizes=CASE-1 | | INVALID_BATCH_SETTING",
            "batch.scope-sizes==5 | | INVALID_BATCH_SETTING",
            "batch.scope-sizes=CA*SE-1=5 | | INVALID_BATCH_SETTING",
            "batch.max-response-size=524287B | | INVALID_BATCH_SETTING",
            "batch.max-response-size=0B | | INVALID_BATCH_SETTING",
            "batch.max-response-size=2147483648B | | INVALID_BATCH_SETTING",
            "batch.max-response-size=lots | | INVALID_BATCH_SETTING",
            "batch.deadline=2999ms | | INVALID_BATCH_SETTING",
            "batch.deadline=PT0S | | INVALID_BATCH_SETTING",
            "batch.deadline=-PT7919S | | INVALID_BATCH_SETTING",
            "batch.deadline=soon | | INVALID_BATCH_SETTING",
            "bulk.max-links=0 | | INVALID_BULK_SETTING",
            "bulk.max-links=-7919 | | INVALID_BULK_SETTING",
            "bulk.max-links=2147483648 | | INVALID_BULK_SETTING",
            "bulk.max-links=1.5 | | INVALID_BULK_SETTING",
            "bulk.max-exception-links=0 | | INVALID_BULK_SETTING",
            "bulk.max-exception-links=101 | | INVALID_BULK_SETTING",
            "bulk.max-exception-links=3 | bulk.max-links=2 | INVALID_BULK_SETTING",
            "bulk.deadline=2999ms | | INVALID_BULK_SETTING",
            "bulk.deadline=soon | | INVALID_BULK_SETTING"})
    void a_bad_value_refuses_naming_the_property_and_never_the_value(String setting, String other, String code,
                                                                    CapturedOutput output) {
        String key = setting.substring(0, setting.indexOf('='));
        String value = setting.substring(setting.indexOf('=') + 1);
        withSettings(setting, other).run(result -> {
            DataPrismConfigurationException refusal = refusedWith(result, code, "dataprism." + key);
            if (value.length() > 3) {
                assertThat(refusal.getMessage()).doesNotContain(value);
                assertThat(output.getAll()).doesNotContain(value);
            }
            // Nothing below the refusal carries the value either: a parser's exception would repeat it.
            assertThat(refusal.getCause()).isNull();
        });
    }

    @Test
    void a_ceiling_below_the_default_size_names_the_default_size_and_the_ceiling() {
        context.withPropertyValues("dataprism.batch.ceiling=8").run(result -> {
            DataPrismConfigurationException refusal =
                    refusedWith(result, "INVALID_BATCH_SETTING", "dataprism.batch.default-size");
            assertThat(refusal.getMessage()).contains("dataprism.batch.ceiling");
        });
    }

    @ParameterizedTest
    @CsvSource({"limits.max-records-per-source, INVALID_REQUEST_LIMITS",
            "limits.max-source-response-size, INVALID_REQUEST_LIMITS",
            "batch.default-size, INVALID_BATCH_SETTING", "batch.ceiling, INVALID_BATCH_SETTING",
            "batch.max-response-size, INVALID_BATCH_SETTING", "batch.deadline, INVALID_BATCH_SETTING",
            "bulk.max-links, INVALID_BULK_SETTING", "bulk.max-exception-links, INVALID_BULK_SETTING",
            "bulk.deadline, INVALID_BULK_SETTING"})
    void a_key_that_is_set_but_empty_or_blank_refuses(String key, String code) {
        String variable = "DATAPRISM_" + key.replace('.', '_').replace("-", "").toUpperCase(java.util.Locale.ROOT);
        context.withPropertyValues("dataprism." + key + "=")
                .run(result -> refusedWith(result, code, "dataprism." + key));
        fromEnvironment(Map.of(variable, "")).run(result -> refusedWith(result, code, "dataprism." + key));
        fromEnvironment(Map.of(variable, "   ")).run(result -> refusedWith(result, code, "dataprism." + key));
    }

    @ParameterizedTest
    @ValueSource(strings = {"dataprism.batch.scope-sizes[0]=", "dataprism.batch.scope-sizes[0]=   ",
            "dataprism.batch.scope-sizes=CASE-1=2,,CASE-2=2"})
    void a_blank_scope_size_entry_refuses(String setting) {
        context.withPropertyValues(setting)
                .run(result -> refusedWith(result, "INVALID_BATCH_SETTING", "dataprism.batch.scope-sizes"));
    }

    @Test
    void a_gap_or_two_differing_spellings_of_the_scope_size_variables_refuse() {
        fromEnvironment(Map.of("DATAPRISM_BATCH_SCOPESIZES_1", "CASE-1=2"))
                .run(result -> assertThat(DefaultedSettingsConfigurationTest.root(result.getStartupFailure()))
                        .hasMessageStartingWith("INVALID_CONFIG_SHAPE: dataprism.batch.scope-sizes[1]"));
        fromEnvironment(Map.of("DATAPRISM_BATCH_SCOPESIZES_0", "CASE-1=2", "DATAPRISM_BATCH_SCOPE_SIZES_0",
                "CASE-1=3")).run(result -> assertThat(
                        DefaultedSettingsConfigurationTest.root(result.getStartupFailure()))
                        .hasMessageStartingWith("INVALID_CONFIG_SHAPE: dataprism.batch.scope-sizes"));
    }

    // ---- helpers ------------------------------------------------------------------------------------------------

    private WebApplicationContextRunner withSettings(String setting, String other) {
        WebApplicationContextRunner runner = context;
        for (String each : new String[] {setting, other}) {
            if (each != null) {
                runner = runner.withPropertyValues("dataprism." + unquoted(each));
            }
        }
        return runner;
    }

    private static String unquoted(String setting) {
        return setting.replace("'", "");
    }

    private WebApplicationContextRunner fromEnvironment(Map<String, Object> variables) {
        return context.withInitializer(initialised -> initialised.getEnvironment().getPropertySources()
                .replace("systemEnvironment", new SystemEnvironmentPropertySource("systemEnvironment", variables)));
    }

    private static DataPrismConfigurationException refusedWith(AssertableWebApplicationContext result, String code,
                                                               String property) {
        assertThat(result).hasFailed();
        DataPrismConfigurationException refusal = LinksConfigurationTest.refusal(result.getStartupFailure());
        assertThat(refusal.code()).isEqualTo(code);
        assertThat(refusal.getMessage()).contains(property);
        return refusal;
    }

    private static String refusalCode(Runnable call) {
        try {
            call.run();
        } catch (PrivacyRefusedException refused) {
            return refused.code();
        }
        throw new AssertionError("not refused");
    }

    private static PrivacyContext scope(AssertableWebApplicationContext result) {
        return new PrivacyContext("CASE-1", PrivacyScopeType.CASE, "DEFAULT", "test", SCOPE_END,
                result.getBean(PseudonymisationVersion.class));
    }

    private static InvestigationContext caller() {
        return new InvestigationContext("investigator-1", "client-1", "CASE-1", Set.of(Capability.FOLLOW),
                SourceGrant.of(Set.of("*")));
    }

    private static ContextResponse single(AssertableWebApplicationContext result) {
        assertThat(result).hasNotFailed();
        return result.getBean(ContextOrchestrator.class)
                .buildContext(ContextRequest.of("PARCEL", "subject-1"), scope(result), caller());
    }

    private static BatchResponse batch(AssertableWebApplicationContext result, List<String> subjects) {
        assertThat(result).hasNotFailed();
        return result.getBean(ContextOrchestrator.class).buildContexts(BatchRequest.of(subjects.stream()
                .map(subject -> ContextRequest.of("PARCEL", subject)).toList()), scope(result), caller());
    }

    private static BatchResponse batch(AssertableWebApplicationContext result, int items) {
        return batch(result, IntStream.range(0, items).mapToObj(i -> "subject-" + i).toList());
    }

    private static BatchResponse slowBatch(AssertableWebApplicationContext result) {
        return batch(result, List.of("slow", "subject-2"));
    }

    private static BulkFollowResponse bulk(AssertableWebApplicationContext result, String... keys) {
        assertThat(result).hasNotFailed();
        LinkCodec codec = result.getBean(LinkCodec.class);
        String label = new SourceAliasing(result.getBean(ValueTokenSource.class)).aliasFor("customer", scope(result));
        List<String> links = java.util.Arrays.stream(keys).map(key -> ((SealResult.Issued) codec.sealDetailed(
                new FollowPayload(new byte[8], Instant.now(), "parcel-ref", Optional.empty(),
                        key.getBytes(StandardCharsets.UTF_8), label, LinkRelation.DIRECT),
                new LinkBinding("CASE-1", "investigator-1", SCOPE_END, SCOPE_END))).link().token()).toList();
        return result.getBean(ContextOrchestrator.class)
                .followBulk(BulkFollowRequest.of(links), scope(result), caller());
    }

    /** One source: {@code rows} rows for any key, nothing for {@code none-*}, and no return for {@code slow}. */
    @Configuration(proxyBeanMethods = false)
    static class Integrations {
        @Bean
        DataSourceAdapter<Parcel> customerAdapter() {
            return new DataSourceAdapter<>() {
                @Override
                public String sourceName() {
                    return "customer";
                }

                @Override
                public Class<Parcel> responseType() {
                    return Parcel.class;
                }

                @Override
                public SourceDescription description() {
                    return new SourceDescription(Set.of(), null, null, List.of(new KeyNamespace("parcel-ref")),
                            null, null, Map.of());
                }

                @Override
                public Parcel fetch(DataRequest request) {
                    if (request.subjectId().equals("slow")) {
                        try {
                            new CountDownLatch(1).await();
                        } catch (InterruptedException interrupted) {
                            Thread.currentThread().interrupt();
                        }
                        return null;
                    }
                    return request.subjectId().startsWith("none-") ? null
                            : new Parcel(IntStream.range(0, rows).mapToObj(i -> new Row("mark-" + i + " padded to a row of about a hundred bytes, so that fifty rows pass 2KB")).toList());
                }
            };
        }

        @Bean IdentityResolver identities() {
            return new PassThroughIdentityResolver();
        }

        @Bean HmacKeyReferenceResolver keys() {
            return (id, reference) -> (reference + ":" + id + ":resolved-key-material").getBytes();
        }

        @Bean AuditSink audit() {
            return event -> { };
        }

        @Bean PrivacyMetrics metrics() {
            return PrivacyMetrics.none();
        }

        @Bean McpTransportContextExtractor<HttpServletRequest> callerExtractor() {
            return request -> McpTransportContext.EMPTY;
        }
    }
}
