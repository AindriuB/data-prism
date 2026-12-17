package io.github.aindriub.dataprism.example.embedded;

import io.github.aindriub.dataprism.spring.boot.DataPrismProperties;
import io.modelcontextprotocol.client.McpSyncClient;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import io.modelcontextprotocol.spec.McpSchema;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * An application that embeds the starter serves a {@code json-sources:} file, alone and beside a Java-first
 * adapter, over the real MCP HTTP transport. Fixture values are invented.
 */
class EmbeddedJsonSourcesHttpTest {

    private static final String RAW_NAME = "Raw Upstream Name";
    private static final String JAVA_RAW_NAME = "Patrick Murphy";

    private static final JsonMapper MAPPER = JsonMapper.builder().build();

    @TempDir
    Path tempDir;

    private static String call(McpSyncClient client, String subject) {
        McpSchema.CallToolResult result = client.callTool(new McpSchema.CallToolRequest(
                "get_entity_context", Map.of("entityType", "CUSTOMER", "subjectId", subject)));
        assertThat(result.isError()).isNotEqualTo(Boolean.TRUE);
        return ((McpSchema.TextContent) result.content().get(0)).text();
    }

    @Test
    @DisplayName("YAML only: the configured source answers with scrubbed values and nothing raw reaches the log")
    void yamlOnlyServesTheConfiguredSource() throws Exception {
        try (EmbeddedHarness harness = new EmbeddedHarness(tempDir)) {
            harness.upstreamBodies.put("J-1", """
                    {"id":"J-1","name":"%s","tier":"GOLD"}""".formatted(RAW_NAME));
            harness.start(false, harness.writeSourceConfig(), null);

            String[] body = new String[1];
            String log = EmbeddedHarness.captureLog(sink -> {
                try {
                    McpSyncClient client = harness.client();
                    try {
                        body[0] = call(client, "J-1");
                    } finally {
                        client.closeGracefully();
                    }
                } catch (Exception e) {
                    throw new IllegalStateException(e);
                }
            });

            JsonNode sources = MAPPER.readTree(body[0]).path("sources");
            assertThat(sources.size()).isEqualTo(1);
            JsonNode only = sources.values().iterator().next();
            assertThat(only.path("status").asString()).isEqualTo("ANSWERED");
            assertThat(only.path("entity").path("tier").asString()).isEqualTo("GOLD");
            assertThat(only.path("entity").path("name").asString()).isNotBlank().isNotEqualTo(RAW_NAME);
            assertThat(body[0]).doesNotContain(RAW_NAME);
            // Non-vacuous: the capture must hold the audit line before its absence of the raw value means anything.
            assertThat(log).as("the capture holds the audit line").contains("dataprism.audit");
            if (log.contains(RAW_NAME)) {
                EmbeddedHarness.preserveCapture("yaml-only", log);
            }
            assertThat(log).doesNotContain(RAW_NAME);
        }
    }

    /** Starts with the given application YAML and returns the sources answered for subject J-1 (keys are pseudonyms). */
    private java.util.List<JsonNode> answered(EmbeddedHarness harness, String applicationYaml, String... extra)
            throws Exception {
        harness.upstreamBodies.put("J-1", """
                {"id":"J-1","name":"%s","tier":"GOLD"}""".formatted(RAW_NAME));
        String[] args = new String[extra.length + 1];
        args[0] = harness.writeApplicationYaml(applicationYaml);
        System.arraycopy(extra, 0, args, 1, extra.length);
        harness.start(false, null, null, args);
        McpSyncClient client = harness.client();
        String body;
        try {
            body = call(client, "J-1");
        } finally {
            client.closeGracefully();
        }
        assertThat(body).doesNotContain(RAW_NAME);
        return new java.util.ArrayList<>(MAPPER.readTree(body).path("sources").values());
    }

    @Test
    @DisplayName("YAML single value: config-location in the application's own application.yaml is served")
    void yamlSingleValueIsServed() throws Exception {
        try (EmbeddedHarness harness = new EmbeddedHarness(tempDir)) {
            Path one = harness.writeSourceConfig();
            java.util.List<JsonNode> sources = answered(harness, """
                    dataprism:
                      json-sources:
                        config-location: file:%s
                    """.formatted(one));

            assertThat(sources).hasSize(1);
            assertThat(sources.get(0).path("status").asString()).isEqualTo("ANSWERED");
            assertThat(sources.get(0).path("entity").path("tier").asString()).isEqualTo("GOLD");
        }
    }

    @Test
    @DisplayName("YAML list: the sources of both listed files are served")
    void yamlListServesBothFiles() throws Exception {
        try (EmbeddedHarness harness = new EmbeddedHarness(tempDir)) {
            Path one = harness.writeSourceConfig();
            Path two = harness.writeSourceConfig("second.yaml", "embedded-second-api", false);
            java.util.List<JsonNode> sources = answered(harness, """
                    dataprism:
                      json-sources:
                        config-location:
                          - file:%s
                          - file:%s
                    """.formatted(one, two),
                    "--dataprism.identity.resolver=pass-through");

            assertThat(sources).hasSize(2);
            sources.forEach(source -> assertThat(source.path("status").asString()).isEqualTo("ANSWERED"));
        }
    }

    @Test
    @DisplayName("Comma: a single YAML value holding a comma is one location, and binds as one entry")
    void yamlValueWithACommaIsOneLocation() throws Exception {
        try (EmbeddedHarness harness = new EmbeddedHarness(tempDir)) {
            Path one = harness.writeSourceConfig("with,comma/json-sources.yaml", "embedded-customer-api", true);
            java.util.List<JsonNode> sources = answered(harness, """
                    dataprism:
                      json-sources:
                        config-location: file:%s
                    """.formatted(one));

            assertThat(sources).hasSize(1);
            assertThat(sources.get(0).path("status").asString()).isEqualTo("ANSWERED");
            assertThat(harness.context().getBean(DataPrismProperties.class).getJsonSources().getConfigLocation())
                    .containsExactly("file:" + one);
        }
    }

    @Test
    @DisplayName("Unknown sibling: a stray key under json-sources refuses startup and names the key")
    void unknownSiblingRefuses() throws Exception {
        try (EmbeddedHarness harness = new EmbeddedHarness(tempDir)) {
            Path one = harness.writeSourceConfig();
            String yaml = harness.writeApplicationYaml("""
                    dataprism:
                      json-sources:
                        config-location: file:%s
                        confg-location: file:%s
                    """.formatted(one, one));

            Throwable failure = org.assertj.core.api.Assertions.catchThrowable(
                    () -> harness.start(false, null, null, yaml));
            assertThat(failure).hasStackTraceContaining("dataprism.json-sources.confg-location");
        }
    }

    @Test
    @DisplayName("Unknown sibling: a stray key alone refuses startup and names the key")
    void unknownSiblingAloneRefuses() throws Exception {
        try (EmbeddedHarness harness = new EmbeddedHarness(tempDir)) {
            Path one = harness.writeSourceConfig();
            String alone = harness.writeApplicationYaml("""
                    dataprism:
                      json-sources:
                        confg-location: file:%s
                    """.formatted(one));
            Throwable failureAlone = org.assertj.core.api.Assertions.catchThrowable(
                    () -> harness.start(false, null, null, alone));
            assertThat(failureAlone).hasStackTraceContaining("dataprism.json-sources.confg-location");
        }
    }

    @Test
    @DisplayName("An application's own RestClient is injected by type beside the connector's")
    void ownRestClientIsNotShadowed() throws Exception {
        try (EmbeddedHarness harness = new EmbeddedHarness(tempDir)) {
            harness.start(false, harness.writeSourceConfig(), null, "--embedded.own-rest-client=true");

            assertThat(harness.context().getBean(EmbeddedApplication.OwnClientUser.class).client())
                    .isSameAs(harness.context().getBean("crmClient"));
        }
    }

    @Test
    @DisplayName("An application's own Set<String> is injected by type beside the connector's names")
    void ownStringSetIsNotShadowed() throws Exception {
        try (EmbeddedHarness harness = new EmbeddedHarness(tempDir)) {
            harness.start(false, harness.writeSourceConfig(), null, "--embedded.own-string-set=true");

            assertThat(harness.context().getBean(EmbeddedApplication.OwnSetUser.class).allowed())
                    .isSameAs(harness.context().getBean("regions"));
        }
    }

    @Test
    @DisplayName("Mixed: the configured and the Java-first source each answer, with their own status")
    void mixedServesBothSources() throws Exception {
        try (EmbeddedHarness harness = new EmbeddedHarness(tempDir)) {
            harness.upstreamBodies.put("123", """
                    {"id":"123","name":"%s","tier":"GOLD"}""".formatted(RAW_NAME));
            harness.start(true, harness.writeSourceConfig(), null);

            McpSyncClient client = harness.client();
            String body;
            try {
                body = call(client, "123");
            } finally {
                client.closeGracefully();
            }

            JsonNode sources = MAPPER.readTree(body).path("sources");
            assertThat(sources.size()).isEqualTo(2);
            JsonNode configured = null;
            JsonNode javaFirst = null;
            for (JsonNode source : sources) {
                assertThat(source.path("status").asString()).isEqualTo("ANSWERED");
                if (source.path("entity").has("tier")) {
                    configured = source.path("entity");
                } else if (source.path("entity").has("customerName")) {
                    javaFirst = source.path("entity");
                }
            }
            // Each source keeps its own record: neither holds a field of the other.
            assertThat(configured).isNotNull();
            assertThat(javaFirst).isNotNull();
            assertThat(configured.has("customerName")).isFalse();
            assertThat(configured.has("status")).isFalse();
            assertThat(javaFirst.has("tier")).isFalse();
            assertThat(body).doesNotContain(RAW_NAME).doesNotContain(JAVA_RAW_NAME);
        }
    }

    private static McpSchema.CallToolResult rawCall(EmbeddedHarness harness) throws Exception {
        harness.upstreamBodies.put("123", """
                {"id":"123","name":"%s","tier":"GOLD"}""".formatted(RAW_NAME));
        McpSyncClient client = harness.client();
        try {
            return client.callTool(new McpSchema.CallToolRequest(
                    "get_entity_context", Map.of("entityType", "CUSTOMER", "subjectId", "123")));
        } finally {
            client.closeGracefully();
        }
    }

    private static String textOf(McpSchema.CallToolResult result) {
        String text = ((McpSchema.TextContent) result.content().get(0)).text();
        assertThat(text).doesNotContain(RAW_NAME).doesNotContain(JAVA_RAW_NAME);
        return text;
    }

    @Test
    @DisplayName("Own engine: the application's refusing engine refuses the Java-first record, with config-location set or not")
    void ownEngineStillRefusesJavaFirstRecords() throws Exception {
        try (EmbeddedHarness harness = new EmbeddedHarness(java.nio.file.Files.createDirectory(tempDir.resolve("unset")))) {
            harness.start(true, null, null, "--embedded.refusing-engine=true");
            McpSchema.CallToolResult result = rawCall(harness);
            String body = textOf(result);
            assertThat(result.isError()).isEqualTo(Boolean.TRUE);
            assertThat(body).contains("MODEL_NOT_EXPOSED");
        }

        try (EmbeddedHarness harness = new EmbeddedHarness(java.nio.file.Files.createDirectory(tempDir.resolve("set")))) {
            harness.start(true, harness.writeSourceConfig(), null, "--embedded.refusing-engine=true");
            McpSchema.CallToolResult result = rawCall(harness);
            String body = textOf(result);
            JsonNode sources = MAPPER.readTree(body).path("sources");
            assertThat(sources.size()).isEqualTo(2);
            long answered = 0;
            for (JsonNode source : sources) {
                if (source.path("entity").has("tier")) {
                    // The configured source is still scrubbed by its own catalogue.
                    assertThat(source.path("status").asString()).isEqualTo("ANSWERED");
                    assertThat(source.path("entity").path("name").asString()).isNotBlank().isNotEqualTo(RAW_NAME);
                    answered++;
                } else {
                    assertThat(source.path("status").asString()).isEqualTo("REFUSED");
                    assertThat(source.path("entity").has("customerName")).isFalse();
                }
            }
            assertThat(answered).isEqualTo(1);
        }
    }

    /** The parameter fingerprint of the first {@code get_entity_context} audit line written while the call runs. */
    private String auditedFingerprint(EmbeddedHarness harness) {
        String log = EmbeddedHarness.captureLog(sink -> {
            try {
                rawCall(harness);
            } catch (Exception e) {
                throw new IllegalStateException(e);
            }
        });
        java.util.regex.Matcher line = java.util.regex.Pattern
                .compile("tool=get_entity_context .*?params=(\\S+)").matcher(log);
        assertThat(line.find()).as("the capture holds the audit line").isTrue();
        return line.group(1);
    }

    @Test
    @DisplayName("Own fingerprinter: the audit record's parameter fingerprint is the same with config-location set or not")
    void ownFingerprinterKeepsItsKey() throws Exception {
        String unset;
        try (EmbeddedHarness harness = new EmbeddedHarness(java.nio.file.Files.createDirectory(tempDir.resolve("unset")))) {
            harness.start(true, null, null, "--embedded.own-fingerprinter=true");
            unset = auditedFingerprint(harness);
        }
        String set;
        try (EmbeddedHarness harness = new EmbeddedHarness(java.nio.file.Files.createDirectory(tempDir.resolve("set")))) {
            harness.start(true, harness.writeSourceConfig(), null, "--embedded.own-fingerprinter=true");
            set = auditedFingerprint(harness);
        }
        assertThat(set).isEqualTo(unset);
    }
}
