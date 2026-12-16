package io.github.aindriub.dataprism.example.embedded;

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
            assertThat(log).doesNotContain(RAW_NAME);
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
}
