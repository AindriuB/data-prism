package io.github.aindriub.dataprism.loadtest;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;

/**
 * {@code java -jar data-prism-load-test.jar <scenario.json> [--repo-root <dir>] [--results-dir <dir>]}.
 *
 * <p>Starts the synthetic sources, the token issuer and the real server, drives the scenario, writes the
 * result file, and stops everything it started, including when the run fails.
 */
public final class LoadTestMain {

    private LoadTestMain() { }

    static final String USAGE = "usage: LoadTestMain <scenario.json> [--repo-root <dir>] [--results-dir <dir>]";

    record Arguments(Path scenarioFile, Path repoRoot, Path resultsDir) { }

    /** @throws IllegalArgumentException with a message naming the problem when the arguments are not usable */
    static Arguments parse(String[] args) {
        Path scenarioFile = null;
        Path repoRoot = Path.of("..").toAbsolutePath().normalize();
        Path resultsDir = Path.of("results").toAbsolutePath();
        for (int i = 0; i < args.length; i++) {
            switch (args[i]) {
                case "--repo-root", "--results-dir" -> {
                    if (i + 1 >= args.length) {
                        throw new IllegalArgumentException(args[i] + " needs a directory");
                    }
                    Path value = Path.of(args[++i]).toAbsolutePath();
                    if (args[i - 1].equals("--repo-root")) {
                        repoRoot = value.normalize();
                    } else {
                        resultsDir = value;
                    }
                }
                default -> scenarioFile = Path.of(args[i]);
            }
        }
        if (scenarioFile == null) {
            throw new IllegalArgumentException("no scenario file given");
        }
        return new Arguments(scenarioFile, repoRoot, resultsDir);
    }

    /**
     * The harness's sources and the driver of its server, sharing one budget ledger: what the sources served and
     * what the driver sent are judged together.
     */
    static final class Harness implements AutoCloseable {
        private final Scenario scenario;
        private final BudgetLedger ledger;
        private final SyntheticSources sources;

        Harness(Scenario scenario, List<SourceDefinition> definitions, TokenIssuer issuer) throws Exception {
            this.scenario = scenario;
            this.ledger = BudgetLedger.forScenario(scenario);
            this.sources = new SyntheticSources(definitions, scenario.seed(), issuer.tls(), ledger::served,
                    ledger::resolved);
        }

        SyntheticSources sources() {
            return sources;
        }

        BudgetLedger.Report budget() {
            return ledger.report();
        }

        LoadDriver driver(String mcpBaseUrl, CredentialRotation credentials, Supplier<Integer> serverExit,
                          Supplier<ServerJvmProbe.Reading> probe) {
            return new LoadDriver(mcpBaseUrl, credentials, scenario, serverExit, probe, ledger);
        }

        @Override
        public void close() {
            sources.close();
        }
    }

    public static void main(String[] args) throws Exception {
        Arguments parsed;
        try {
            parsed = parse(args);
        } catch (IllegalArgumentException usage) {
            System.err.println(usage.getMessage());
            System.err.println(USAGE);
            System.exit(2);
            return;
        }
        Path scenarioFile = parsed.scenarioFile();
        Path repoRoot = parsed.repoRoot();
        Path resultsDir = parsed.resultsDir();
        Scenario scenario = Scenario.load(scenarioFile);
        if (scenario.target() != null) {
            driveTarget(scenario, repoRoot, resultsDir);
            return;
        }
        List<SourceDefinition> sources = SourceGenerator.generate(scenario);
        Path workDir = Files.createTempDirectory("data-prism-load-test-");
        Instant startedAt = Instant.now();
        // Ctrl-C and SIGTERM end the JVM without running finally blocks: the hook stops the server child and
        // removes the keystores. The finally path runs the same idempotent cleanup.
        RunCleanup cleanup = new RunCleanup(workDir);
        Thread hook = new Thread(cleanup, "load-test-cleanup");
        Runtime.getRuntime().addShutdownHook(hook);
        try (TokenIssuer issuer = new TokenIssuer(workDir);
                Harness harness = new Harness(scenario, sources, issuer)) {
            SyntheticSources fixtures = harness.sources();
            Path catalogue = workDir.resolve("json-sources.yaml");
            Files.writeString(catalogue, SourceGenerator.catalogueYaml(sources, fixtures.baseUrl(),
                    scenario.mix() != null && scenario.mix().needsLinks(),
                    scenario.mix() != null && scenario.mix().needsResolver()));
            System.out.println("scenario " + scenario.name() + ": " + sources.size() + " sources, starting server");
            try (ServerProcess server = ServerProcess.start(repoRoot, workDir, resultsDir, catalogue, issuer,
                    scenario, fixtures.resolvedUrl(), cleanup);
                    ServerLogCounter refusals = new ServerLogCounter(server.logFile(), server.consoleFile())
                            .start(Duration.ofMillis(500))) {
                System.out.println("server healthy; driving " + scenario.load());
                CredentialRotation credentials = new CredentialRotation(issuer::mintToken,
                        TokenIssuer.TOKEN_LIFETIME, ServerProcess.SCOPE_LIFETIME, System::nanoTime);
                LoadDriver.Run run = harness.driver(server.mcpBaseUrl(), credentials, server::exitCode,
                        ServerJvmProbe.forProcess(server.pid())).run();
                Path file = ResultWriter.write(resultsDir, scenario, startedAt, git(repoRoot, "rev-parse", "HEAD"),
                        !git(repoRoot, "status", "--porcelain").isBlank(), run, null, refusals.finish());
                System.out.println("wrote " + file);
                if (run.serverExitCode() != null) {
                    Path kept = server.keepLog();
                    throw new IllegalStateException("the server exited with " + run.serverExitCode()
                            + " during the run, which was stopped; the result so far is " + file
                            + (kept == null ? "" : " and the server log is kept at " + kept)
                            + "\nserver console tail:\n" + server.consoleTail(40));
                }
            }
        } finally {
            cleanup.run();
            try {
                Runtime.getRuntime().removeShutdownHook(hook);
            } catch (IllegalStateException alreadyShuttingDown) {
                // The hook is the one running us; nothing to remove.
            }
        }
    }

    /**
     * Drives an already-running endpoint (the scenario's {@code target}): no synthetic sources, no token issuer of
     * the harness's own and no server child. Whatever the target serves is what is measured.
     */
    private static void driveTarget(Scenario scenario, Path repoRoot, Path resultsDir) throws Exception {
        Instant startedAt = Instant.now();
        Scenario.Target target = scenario.target();
        System.out.println("scenario " + scenario.name() + ": driving the target endpoint; no server is started");
        CredentialRotation credentials = new CredentialRotation(new TargetTokens(target),
                Duration.ofMinutes(target.tokenLifetimeMinutes()), Duration.ofHours(target.scopeLifetimeHours()),
                System::nanoTime);
        LoadDriver.Run run = new LoadDriver(target.baseUrl(), credentials, scenario).run();
        // The members' build is read when the result is written, not taken from the environment: what ran at the end
        // of the run, or "unknown". The commit and dirty flag below are this driver's own checkout.
        String memberBuild = memberBuild(target.baseUrl(), () -> boundedOutput(List.of("bash",
                repoRoot.resolve("load-test/soak/member-image-id.sh").toString()), Duration.ofSeconds(30)));
        Path file = ResultWriter.write(resultsDir, scenario, startedAt, git(repoRoot, "rev-parse", "HEAD"),
                !git(repoRoot, "status", "--porcelain").isBlank(), run, memberBuild, null);
        System.out.println("wrote " + file);
    }

    /**
     * The members' build, read only when the target is the local overlay (a loopback origin): the containers the
     * script reads are the local ones, so for any other target their identity says nothing about what was driven.
     * Then it is {@code "unrecorded"}, never a local build presented as the target's.
     */
    static String memberBuild(String baseUrl, java.util.function.Supplier<String> overlayRead) {
        String host = java.net.URI.create(baseUrl).getHost();
        boolean overlay = host != null && (host.equals("localhost") || host.equals("127.0.0.1") || host.equals("[::1]"));
        return overlay ? overlayRead.get() : "unrecorded";
    }

    private static String git(Path repoRoot, String... arguments) {
        List<String> command = new java.util.ArrayList<>(List.of("git", "-C", repoRoot.toString()));
        command.addAll(List.of(arguments));
        return boundedOutput(command, Duration.ofSeconds(10));
    }

    /**
     * The trimmed output of a command that exits 0 within {@code bound}, otherwise {@code "unknown"}. The output
     * is drained on another thread so that a command that never ends is bounded too, and is then killed.
     */
    static String boundedOutput(List<String> command, Duration bound) {
        Process process = null;
        try {
            process = new ProcessBuilder(command).redirectErrorStream(true).start();
            Process running = process;
            CompletableFuture<String> output = CompletableFuture.supplyAsync(() -> {
                try {
                    return new String(running.getInputStream().readAllBytes()).trim();
                } catch (IOException e) {
                    return "unknown";
                }
            });
            String text = output.get(bound.toNanos(), TimeUnit.NANOSECONDS);
            return process.waitFor(bound.toNanos(), TimeUnit.NANOSECONDS) && process.exitValue() == 0 ? text : "unknown";
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return "unknown";
        } catch (Exception e) {
            return "unknown";
        } finally {
            if (process != null && process.isAlive()) {
                process.destroyForcibly();
            }
        }
    }
}
