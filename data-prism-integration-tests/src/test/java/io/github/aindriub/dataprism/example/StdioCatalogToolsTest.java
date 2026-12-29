package io.github.aindriub.dataprism.example;

import io.modelcontextprotocol.server.McpSyncServer;
import io.modelcontextprotocol.spec.McpSchema;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.io.InputStream;
import java.io.PipedInputStream;
import java.io.PipedOutputStream;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/** The stdio launcher serves the three catalog tools beside the two entity tools. */
class StdioCatalogToolsTest {

    @Test
    @DisplayName("the stdio server lists the entity tools and the catalog tools")
    void stdioListsTheCatalogTools() throws Exception {
        withPipedStdin(1, () -> {
            McpSyncServer server = ExampleApplication.buildServer(null);
            try {
                assertThat(server.listTools()).extracting(McpSchema.Tool::name)
                        .containsExactlyInAnyOrder("get_entity_context", "compare_entity_sources", "get_entity_contexts", "list_sources",
                                "describe_source", "describe_entity_model");
            } finally {
                server.closeGracefully();
            }
        });
    }

    /**
     * Runs {@code body} with a pipe as {@code System.in}, so no thread reads the one Surefire waits on, then
     * ends the pipe and asserts that the {@code guards} guard threads the body started have ended.
     */
    static void withPipedStdin(int guards, Runnable body) throws Exception {
        List<Thread> before = guardThreads();
        List<Thread> started;
        InputStream originalIn = System.in;
        try (PipedOutputStream feed = new PipedOutputStream()) {
            System.setIn(new PipedInputStream(feed));
            body.run();
            started = guardThreads().stream().filter(t -> !before.contains(t)).toList();
        } finally {
            System.setIn(originalIn);
        }
        assertThat(started).hasSize(guards);
        for (Thread guard : started) {
            guard.join(10_000);
            assertThat(guard.isAlive()).as("the stdin guard thread is still reading").isFalse();
        }
    }

    private static List<Thread> guardThreads() {
        return Thread.getAllStackTraces().keySet().stream()
                .filter(t -> t.getName().equals("data-prism-stdio-inbound-guard")).toList();
    }
}
