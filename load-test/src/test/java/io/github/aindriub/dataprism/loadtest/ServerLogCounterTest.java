package io.github.aindriub.dataprism.loadtest;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;

import static org.assertj.core.api.Assertions.assertThat;

class ServerLogCounterTest {

    private static final String LINE = "WARN x: java.lang.SecurityException: Resolving class Foo is not allowed\n";

    @TempDir
    Path dir;

    private static void append(Path file, String text) throws IOException {
        Files.writeString(file, text, StandardOpenOption.CREATE, StandardOpenOption.APPEND);
    }

    private ServerLogCounter counter() {
        return new ServerLogCounter(dir.resolve("server.log"), dir.resolve("server-console.log"));
    }

    @Test
    void countsTheLinesOfTheLogAndTheConsoleAcrossARoll() throws IOException {
        Path log = dir.resolve("server.log");
        ServerLogCounter counter = counter();
        append(log, "started\n" + LINE);
        counter.poll();
        append(log, LINE);
        Files.move(log, dir.resolve("server.log.2026-01-01.0.gz"));
        append(log, LINE + "other\n");
        append(dir.resolve("server-console.log"), LINE);

        assertThat(counter.finish()).isEqualTo(4);
    }

    @Test
    void aLogThatWasReadAndHoldsNoSuchLineCountsZero() throws IOException {
        append(dir.resolve("server.log"), "started\n");

        assertThat(counter().finish()).isZero();
    }

    @Test
    void aLogThatWasNeverReadIsUnknownNotZero() {
        assertThat(counter().finish()).isNull();
    }

    @Test
    void aRolledFileThatWasNeverOpenedMakesTheCountUnknown() throws IOException {
        Path log = dir.resolve("server.log");
        append(log, "started\n");
        ServerLogCounter counter = counter();
        counter.poll();
        Files.move(log, dir.resolve("server.log.2026-01-01.0.gz"));
        append(dir.resolve("server.log.2026-01-01.1.gz"), "a file rolled between two reads");
        append(log, "later\n");

        assertThat(counter.finish()).isNull();
    }
}
