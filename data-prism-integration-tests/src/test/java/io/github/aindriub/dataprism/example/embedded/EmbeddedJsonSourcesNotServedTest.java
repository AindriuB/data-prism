package io.github.aindriub.dataprism.example.embedded;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;

/** A {@code config-location} that the connector did not serve refuses startup instead of dropping the sources. */
class EmbeddedJsonSourcesNotServedTest {

    private static final String SENTINEL = "SENTINEL-TOKEN-7f3a";

    @TempDir
    Path tempDir;

    private static String chain(Throwable failure) {
        StringBuilder all = new StringBuilder();
        for (Throwable t = failure; t != null; t = t.getCause()) {
            all.append(t).append('\n');
        }
        return all.toString();
    }

    /** Starts with the location supplied only through {@code @PropertySource}; returns the log and the failure. */
    private String startLate(EmbeddedHarness harness, String location, boolean javaAdapter, Throwable[] failure)
            throws Exception {
        Path late = Files.writeString(tempDir.resolve("late.properties"),
                "dataprism.json-sources.config-location=" + location + "\n");
        return EmbeddedHarness.captureLog(bytes -> failure[0] = catchThrowable(() -> harness.start(javaAdapter, null,
                null, "--embedded.late-location-file=" + late)));
    }

    @Test
    @DisplayName("A config-location supplied only by @PropertySource refuses startup beside a Java-first source")
    void lateLocationRefuses() throws Exception {
        try (EmbeddedHarness harness = new EmbeddedHarness(tempDir)) {
            Throwable[] failure = new Throwable[1];
            startLate(harness, "file:" + harness.writeSourceConfig(), true, failure);

            assertThat(chain(failure[0])).contains("JSON_SOURCES_NOT_SERVED");
        }
    }

    @Test
    @DisplayName("The refusal holds when the Java-first source has the name of the catalogue's source")
    void lateLocationRefusesWhenTheNamesCollide() throws Exception {
        try (EmbeddedHarness harness = new EmbeddedHarness(tempDir)) {
            Throwable[] failure = new Throwable[1];
            startLate(harness, "file:" + harness.writeSourceConfig("json-sources.yaml", "customer-api", true),
                    true, failure);

            assertThat(chain(failure[0])).contains("JSON_SOURCES_NOT_SERVED");
        }
    }

    @Test
    @DisplayName("The refusal shows no part of a location, in the exception, the log or the analysis")
    void refusalShowsNoLocation() throws Exception {
        try (EmbeddedHarness harness = new EmbeddedHarness(tempDir)) {
            Throwable[] failure = new Throwable[1];
            String log = startLate(harness, "https://user:" + SENTINEL + "@files.example/" + SENTINEL
                    + "/sources.yaml?token=" + SENTINEL, true, failure);

            assertThat(chain(failure[0])).contains("JSON_SOURCES_NOT_SERVED").doesNotContain(SENTINEL);
            // Non-vacuous: the capture must hold the refusal before its absence of the sentinel means anything.
            assertThat(log).as("the capture holds the refusal").contains("JSON_SOURCES_NOT_SERVED");
            if (log.contains(SENTINEL)) {
                EmbeddedHarness.preserveCapture("json-sources-not-served", log);
            }
            assertThat(log).doesNotContain(SENTINEL);
        }
    }

    @Test
    @DisplayName("An application's own List<String> is injected by type beside the connector's served list")
    void ownStringListIsNotShadowed() throws Exception {
        try (EmbeddedHarness harness = new EmbeddedHarness(tempDir)) {
            harness.start(false, harness.writeSourceConfig(), null, "--embedded.own-string-list=true");

            assertThat(harness.context().getBean(EmbeddedApplication.OwnListUser.class).allowed())
                    .isSameAs(harness.context().getBean("channels"));
        }
    }
}
