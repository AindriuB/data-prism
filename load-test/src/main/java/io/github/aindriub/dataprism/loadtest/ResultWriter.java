package io.github.aindriub.dataprism.loadtest;

import tools.jackson.databind.SerializationFeature;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.LinkedHashMap;
import java.util.Map;

/** Writes {@code results/<scenario>-<timestamp>.json}. */
final class ResultWriter {

    private static final DateTimeFormatter STAMP = DateTimeFormatter.ofPattern("yyyyMMdd'T'HHmmss'Z'")
            .withZone(ZoneOffset.UTC);

    private ResultWriter() { }

    static Path write(Path resultsDir, Scenario scenario, Instant startedAt, String commit, boolean dirty,
                      LoadDriver.Run run, String memberBuild, Integer resolvingClass) throws IOException {
        Files.createDirectories(resultsDir);

        JsonMapper mapper = JsonMapper.builder().enable(SerializationFeature.INDENT_OUTPUT).build();
        String body = mapper.writeValueAsString(
                document(scenario, startedAt, commit, dirty, run, memberBuild, resolvingClass)) + "\n";
        String name = scenario.name() + "-" + STAMP.format(startedAt);
        // CREATE_NEW: a result is evidence of one run, so another of the same second takes a numbered name.
        for (int attempt = 1; ; attempt++) {
            Path file = resultsDir.resolve(name + (attempt == 1 ? "" : "-" + attempt) + ".json");
            try {
                return Files.writeString(file, body, StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE);
            } catch (FileAlreadyExistsException taken) {
                // The next number.
            }
        }
    }

    static Map<String, Object> document(Scenario scenario, Instant startedAt, String commit, boolean dirty,
                                        LoadDriver.Run run) {
        return document(scenario, startedAt, commit, dirty, run, null);
    }

    /**
     * {@code memberBuild} is the build identity the target's members run when the result is written (the caller reads
     * it from the running containers); a target-mode result records it, or "unknown" when it was not read, so a
     * result never names a build it did not see. {@code commit} and {@code dirty} are the driver's own checkout.
     */
    static Map<String, Object> document(Scenario scenario, Instant startedAt, String commit, boolean dirty,
                                        LoadDriver.Run run, String memberBuild) {
        return document(scenario, startedAt, commit, dirty, run, memberBuild, null);
    }

    static Map<String, Object> document(Scenario scenario, Instant startedAt, String commit, boolean dirty,
                                        LoadDriver.Run run, String memberBuild, Integer resolvingClass) {
        ResultAggregator.Summary s = run.summary();
        long causes = s.failureCauses().values().stream().mapToLong(Long::longValue).sum();
        if (causes != s.transportFailures()) {
            throw new IllegalStateException("failure causes (" + causes + ") do not add up to the failed calls ("
                    + s.transportFailures() + "); the result would be wrong");
        }
        Map<String, Object> doc = new LinkedHashMap<>();
        doc.put("scenario", scenario.name());
        doc.put("startedAt", startedAt.toString());
        doc.put("commit", commit);
        doc.put("workingTreeDirty", dirty);
        doc.put("jdk", System.getProperty("java.vendor") + " " + System.getProperty("java.version"));
        doc.put("host", host());
        doc.put("parameters", scenario);
        boolean target = scenario.target() != null;
        doc.put("mode", target ? "target" : "harness-server");
        if (target) {
            doc.put("memberBuild", memberBuild == null || memberBuild.isBlank() ? "unknown" : memberBuild);
        }
        if (!target) {
            // A target applies its own limits and serves its own sources: none of this is the harness's to report.
            doc.put("effectiveLimits", scenario.limits().asProperties());
        }
        Map<String, Object> calls = new LinkedHashMap<>();
        calls.put("attempted", s.attempted());
        calls.put("completed", s.completed());
        calls.put("transportFailures", s.transportFailures());
        calls.put("transportFailureKinds", s.transportFailureKinds());
        calls.put("failureCauses", s.failureCauses());
        calls.put("completedAfterDeadline", s.completedAfterDeadline());
        calls.put("notDispatched", run.notDispatched());
        doc.put("calls", calls);
        Map<String, Object> latency = new LinkedHashMap<>();
        latency.put("p50", s.p50Ms());
        latency.put("p95", s.p95Ms());
        latency.put("p99", s.p99Ms());
        latency.put("max", s.maxMs());
        latency.put("mean", s.meanMs());
        latency.put("clamped", s.clamped());
        doc.put("latencyMs", latency);
        doc.put("elapsedSeconds", run.elapsed().toNanos() / 1e9);
        doc.put("measuredSeconds", run.measured().toNanos() / 1e9);
        Map<String, Object> credentials = new LinkedHashMap<>();
        credentials.put("tokenReissues", run.tokenReissues());
        credentials.put("scopeRotations", run.scopeRotations());
        doc.put("credentials", credentials);
        Map<String, Object> server = new LinkedHashMap<>();
        server.put("diedDuringRun", run.serverExitCode() != null);
        if (run.serverExitCode() != null) {
            server.put("exitCode", run.serverExitCode());
        }
        if (!target) {
            // A target's members are not the driver's to read; soak/common.sh counts theirs.
            server.put("resolvingClassRefusals", resolvingClass == null ? "unknown" : resolvingClass);
        }
        doc.put("server", server);
        doc.put("throughputPerSecond", s.throughputPerSecond());
        doc.put("refusalCodes", s.refusalCodes());
        doc.put("sourceStatusTotals", s.totalStatus());
        doc.put("sourcesNotAnswered", s.sourcesNotAnswered());
        doc.put("perSourceStatus", s.perSourceStatus());
        if (run.budget() != null) {
            doc.put("budget", run.budget());
        }
        if (!s.perOperation().isEmpty()) {
            doc.put("perOperation", s.perOperation());
        }
        if (!run.intervals().isEmpty()) {
            doc.put("intervals", run.intervals());
        }
        return doc;
    }

    static String host() {
        Runtime runtime = Runtime.getRuntime();
        return System.getProperty("os.name") + " " + System.getProperty("os.version") + " "
                + System.getProperty("os.arch") + ", " + runtime.availableProcessors() + " processors, "
                + runtime.maxMemory() / (1024 * 1024) + " MiB max heap of the driver";
    }
}
