package io.github.aindriub.dataprism.server;

import io.github.aindriub.dataprism.core.spi.DataRequest;
import io.github.aindriub.dataprism.core.spi.DataSourceAdapter;
import io.github.aindriub.dataprism.core.spi.IdentityResolver;
import io.github.aindriub.dataprism.core.spi.PassThroughIdentityResolver;
import io.github.aindriub.dataprism.server.operator.FixtureCustomer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.context.annotation.Bean;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.jar.JarOutputStream;
import java.util.regex.Pattern;
import java.util.zip.ZipEntry;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Proves task 57's operator-facing presentation against the packaged distribution itself,
 * not a hand-built exception: {@code docker run ghcr.io/aindriub/data-prism-server:<version>} with
 * no configuration must print a block naming the stable code, what to supply, {@code
 * docs/configuration.md} and the runnable demo — and no Java stack frame — while still exiting
 * non-zero. This is the same failure {@code .github/workflows/publish-image.yml}'s "Verify the
 * image refuses to start with no configuration" step gates the image push on; that step's own
 * {@code grep -oE 'DataPrismConfigurationException: MISSING_[A-Z_]+'} still matches the block
 * this analyzer prints (see {@code DataPrismConfigurationFailureAnalyzer}), so this test and
 * that workflow step are proven against the same literal text, not two different contracts.
 */
class ConfigurationRefusalMessageIT {

    private static final String VERSION = requireVersion();

    private static String requireVersion() {
        String v = System.getProperty("project.version");
        if (v == null || v.isBlank() || v.contains("${")) {
            throw new IllegalStateException(
                    "System property project.version was not passed by the build "
                            + "(failsafe systemPropertyVariables); refusing to guess the artifact version");
        }
        return v;
    }

    private final List<Path> tempFiles = new ArrayList<>();

    @AfterEach
    void cleanUp() {
        tempFiles.forEach(path -> {
            try {
                Files.deleteIfExists(path);
            } catch (IOException ignored) {
                // Best effort: a leftover temp file here is not a test failure.
            }
        });
    }

    /**
     * The exact contract the distribution image's first-contact failure gives an operator
     * running it with zero configuration: a {@code MISSING_*} code (the first required setting
     * checked, {@code MISSING_JWT_ISSUER}).
     */
    @Test
    void packagedServerWithNoConfigurationPrintsAnOperatorFacingBlockAndNoStackFrame() throws Exception {
        ProcessResult result = runPackagedServer(List.of());

        assertThat(result.exited()).as("packaged server did not exit: %s", tail(result.output())).isTrue();
        assertThat(result.exitCode()).as("the child's output ends:%n%s", tail(result.output())).isNotZero();
        assertThat(result.output()).as("the child's output ends:%n%s", tail(result.output()))
                .contains("APPLICATION FAILED TO START")
                .contains("DataPrismConfigurationException: MISSING_JWT_ISSUER")
                .contains("docs/configuration.md")
                .contains("docs/quickstart.md")
                .doesNotContain("\tat io.github.aindriub.dataprism")
                .doesNotContain("\tat org.springframework");
    }

    /**
     * The contract validator family, {@link io.github.aindriub.dataprism.spring.boot
     * .DataPrismContractValidator}, driven by the real packaged process with a real {@link
     * IdentityResolver} supplied and no {@code DataSourceAdapter} and no {@code
     * dataprism.sources} entry — the shape {@code MISSING_SOURCE_ADAPTER} actually refuses,
     * not a hand-built exception passed to the analyzer.
     */
    @Test
    void packagedServerRefusesWithNoSourceAdapterConfigured() throws Exception {
        Path identityExtension = Files.createTempFile("task57-identity-resolver-extension-", ".jar");
        tempFiles.add(identityExtension);
        writeIdentityResolverExtension(identityExtension);

        // The same fully-configured deployment ServerPackagingIT's reviewed-extension tests use,
        // minus any dataprism.sources entry and minus a DataSourceAdapter bean: everything else
        // this contract requires is present, so DataPrismProperties.validate() and every other
        // refusal pass, and DataPrismContractValidator.validateIntegrations() is what's left to
        // refuse with MISSING_SOURCE_ADAPTER.
        List<String> args = deploymentArguments("--dataprism.hazelcast.topology=single-node");

        ProcessResult result = runPackagedServer(List.of("-Dloader.path=" + identityExtension), args);

        assertThat(result.exited()).as("packaged server did not exit: %s", tail(result.output())).isTrue();
        assertThat(result.exitCode()).as("the child's output ends:%n%s", tail(result.output())).isNotZero();
        assertThat(result.output()).as("the child's output ends:%n%s", tail(result.output()))
                .contains("APPLICATION FAILED TO START")
                .contains("DataPrismConfigurationException: MISSING_SOURCE_ADAPTER")
                .contains("docs/configuration.md")
                .contains("docs/quickstart.md")
                .doesNotContain("\tat io.github.aindriub.dataprism")
                .doesNotContain("\tat org.springframework");
    }

    /**
     * The one packaged cluster refusal: embedded topology with no cluster name, otherwise a complete deployment.
     * The source adapter is there so that the shared budget exists, or {@code MISSING_SHARED_BUDGET} is reported
     * first. {@code ClusterConfigurationTest} asserts the other cluster codes in process.
     */
    @Test
    void packagedServerRefusesAnEmbeddedClusterWithNoName() throws Exception {
        Path extension = Files.createTempFile("cluster-refusal-extension-", ".jar");
        tempFiles.add(extension);
        writeExtension(extension, ClusterExtension.class, FixtureCustomer.class, FixtureAdapter.class);

        ProcessResult result = runPackagedServer(List.of("-Dloader.path=" + extension), deploymentArguments(
                "--dataprism.sources.customer.base-url=https://customer.example",
                "--dataprism.sources.customer.timeout=2s",
                "--dataprism.hazelcast.topology=embedded",
                "--dataprism.hazelcast.join.mode=none"));

        assertThat(result.exited()).as("packaged server did not exit: %s", tail(result.output())).isTrue();
        assertThat(result.exitCode()).as("the child's output ends:%n%s", tail(result.output())).isNotZero();
        assertThat(result.output()).as("the child's output ends:%n%s", tail(result.output()))
                .contains("APPLICATION FAILED TO START")
                .contains("DataPrismConfigurationException: MISSING_CLUSTER_NAME")
                .doesNotContain("\tat ");
    }

    /**
     * Everything a deployment needs but its sources and its topology. A real one supplies a CaseAuthorizer bean and
     * lists its allowed clients; this one trusts the token.
     */
    private static List<String> deploymentArguments(String... extra) {
        List<String> arguments = new ArrayList<>(List.of(
                "--server.port=0", "--spring.main.banner-mode=off",
                "--spring.security.oauth2.resourceserver.jwt.issuer-uri=https://issuer.example",
                "--spring.security.oauth2.resourceserver.jwt.audiences=mcp",
                "--spring.security.oauth2.resourceserver.jwt.jwk-set-uri=https://issuer.example/jwks",
                "--dataprism.security.caller-claims.principal=sub",
                "--dataprism.security.caller-claims.roles=roles",
                "--dataprism.security.caller-claims.investigation=case_id",
                "--dataprism.security-policy.case-authorisation=token-trusted",
                "--dataprism.security-policy.client-allowlist=unrestricted",
                "--dataprism.security-policy.purposes[0]=investigation",
                "--dataprism.security-policy.roles.investigator[0]=GET_ENTITY_CONTEXT",
                "--dataprism.security-policy.role-sources.investigator[0]=*",
                "--dataprism.privacy.profile=DEFAULT", "--dataprism.privacy.scope-lifetime=8h",
                "--dataprism.privacy.hmac-key.key-id=v1",
                "--dataprism.privacy.hmac-key.environment-variable=DATAPRISM_TASK57_TEST_KEY",
                "--dataprism.audit.sink=slf4j", "--dataprism.audit.writer-id=configuration-refusal-test",
                "--dataprism.metrics.sink=micrometer"));
        arguments.addAll(List.of(extra));
        return arguments;
    }

    @Test
    void packagedServerRefusesAJsonSourceWithNoTimeoutLikeAnyOtherRefusal() throws Exception {
        ProcessResult result = runWithJsonSources(jsonSources("""
                json-sources:
                  customers:
                    base-url: https://customers.example
                    path: /customers/{subject}
                    model-version: customer-v1
                    subject-json-path: id
                    fields:
                      id:
                        identifier: true
                """));

        assertThat(result.exitCode()).as("the child's output ends:%n%s", tail(result.output())).isNotZero();
        assertThat(result.output()).as("the child's output ends:%n%s", tail(result.output()))
                .contains("APPLICATION FAILED TO START")
                .contains("StartupRefusalException: JSON_SOURCE_TIMEOUT_INVALID")
                .contains("Where: customers timeout")
                .contains("https://aindriub.github.io/data-prism/configuration/#json_source_timeout_invalid")
                .doesNotContain("\tat io.github.aindriub.dataprism")
                .doesNotContain("\tat org.springframework");
    }

    /** A JSON source file is read before the context refresh, so only the block can carry the line or the key. */
    @Test
    void packagedServerNamesTheFileAndLineOfAYamlSyntaxErrorAndTheKeyOfADuplicate() throws Exception {
        Path first = jsonSources("""
                json-sources:
                  customers:
                    base-url: https://customers.example
                    path: /customers/{subject}
                    timeout: PT2S
                    model-version: customer-v1
                    subject-json-path: id
                    fields:
                      id:
                        identifier: true
                """);
        Path second = jsonSources("json-sources:\n  orders:\n    one: two: three\n");

        ProcessResult result = runWithJsonSources(first, second);

        assertThat(result.exitCode()).as("the child's output ends:%n%s", tail(result.output())).isNotZero();
        assertThat(result.output()).as("the child's output ends:%n%s", tail(result.output()))
                .contains("StartupRefusalException: JSON_SOURCE_CONFIG_INVALID")
                .containsPattern("Where: .*" + Pattern.quote(second.getFileName().toString())
                        + ".*, at or after line 3");

        Path duplicate = jsonSources("json-sources:\n  orders:\n    timeout: PT2S\n    timeout: PLANTED\n");

        ProcessResult twice = runWithJsonSources(first, duplicate);

        assertThat(twice.exitCode()).as("the child's output ends:%n%s", tail(twice.output())).isNotZero();
        assertThat(twice.output()).as("the child's output ends:%n%s", tail(twice.output()))
                .contains("StartupRefusalException: DUPLICATE_CONFIG_KEY")
                .containsPattern("Where: .*" + Pattern.quote(duplicate.getFileName().toString())
                        + ", key json-sources\\.orders\\.timeout\\R")
                .doesNotContain("PLANTED");
    }

    private Path jsonSources(String yaml) throws IOException {
        Path file = Files.createTempFile("task279-json-sources-", ".yaml");
        tempFiles.add(file);
        Files.writeString(file, yaml);
        return file;
    }

    private ProcessResult runWithJsonSources(Path... files) throws Exception {
        Path connector = Path.of("..", "data-prism-connectors-rest", "target",
                "data-prism-connectors-rest-" + VERSION + ".jar").toAbsolutePath().normalize();
        assertThat(connector).isRegularFile();
        List<String> jvm = new ArrayList<>(List.of("-Dloader.path=" + connector));
        for (int i = 0; i < files.length; i++) {
            jvm.add("-Ddataprism.json-sources.config-location[" + i + "]=file:" + files[i].toAbsolutePath());
        }
        return runPackagedServer(jvm);
    }

    private ProcessResult runPackagedServer(List<String> extraJvmArgs) throws Exception {
        return runPackagedServer(extraJvmArgs, List.of("--server.port=0", "--spring.main.banner-mode=off"));
    }

    private ProcessResult runPackagedServer(List<String> extraJvmArgs, List<String> programArgs)
            throws Exception {
        Path artifact = Path.of("target", "data-prism-server-" + VERSION + ".jar").toAbsolutePath();
        List<String> command = new ArrayList<>();
        command.add(javaCommand());
        command.addAll(extraJvmArgs);
        command.add("-jar");
        command.add(artifact.toString());
        command.addAll(programArgs);
        ProcessBuilder builder = new ProcessBuilder(command);
        builder.environment().put("DATAPRISM_TASK57_TEST_KEY",
                "configuration-refusal-test-key-material-longer-than-thirty-two-bytes");
        Path log = Files.createTempFile("configuration-refusal-", ".log");
        tempFiles.add(log);
        builder.redirectErrorStream(true);
        builder.redirectOutput(log.toFile());
        Process process = builder.start();
        boolean exited = process.waitFor(30, TimeUnit.SECONDS);
        if (!exited) {
            process.destroyForcibly().waitFor(10, TimeUnit.SECONDS);
        }
        String output = read(log);
        return new ProcessResult(exited, exited ? process.exitValue() : -1, output);
    }

    private static void writeIdentityResolverExtension(Path extension) throws IOException {
        writeExtension(extension, IdentityResolverExtension.class);
    }

    private static void writeExtension(Path extension, Class<?> configuration, Class<?>... others)
            throws IOException {
        try (JarOutputStream output = new JarOutputStream(Files.newOutputStream(extension))) {
            output.putNextEntry(new ZipEntry(
                    "META-INF/spring/org.springframework.boot.autoconfigure.AutoConfiguration.imports"));
            output.write((configuration.getName() + "\n").getBytes(StandardCharsets.UTF_8));
            output.closeEntry();
            addClass(output, configuration);
            for (Class<?> other : others) {
                addClass(output, other);
            }
        }
    }

    private static void addClass(JarOutputStream output, Class<?> type) throws IOException {
        String resource = type.getName().replace('.', '/') + ".class";
        output.putNextEntry(new ZipEntry(resource));
        try (var input = ConfigurationRefusalMessageIT.class.getClassLoader().getResourceAsStream(resource)) {
            if (input == null) {
                throw new IOException("missing test extension class " + resource);
            }
            input.transferTo(output);
        }
        output.closeEntry();
    }

    private static String javaCommand() {
        return Path.of(System.getProperty("java.home"), "bin", "java").toString();
    }

    @AutoConfiguration
    public static class IdentityResolverExtension {
        @Bean
        IdentityResolver identityResolver() {
            return new PassThroughIdentityResolver();
        }
    }

    /** Not {@code Files.readString}: the child may be halfway through a character, or not write UTF-8. */
    private static String read(Path log) throws IOException {
        return new String(Files.readAllBytes(log), StandardCharsets.UTF_8);
    }

    /** The last lines of a child's output, for a failure message. */
    private static String tail(String output) {
        List<String> lines = output.lines().toList();
        return String.join("\n", lines.subList(Math.max(0, lines.size() - 200), lines.size()));
    }

    /** A source adapter, so the shared budget bean exists. */
    public static class FixtureAdapter implements DataSourceAdapter<FixtureCustomer> {
        @Override public String sourceName() { return "customer"; }
        @Override public Class<FixtureCustomer> responseType() { return FixtureCustomer.class; }
        @Override public FixtureCustomer fetch(DataRequest request) {
            return new FixtureCustomer(request.subjectId(), "Fixture Person", "ACTIVE");
        }
    }

    @AutoConfiguration
    public static class ClusterExtension {
        @Bean
        IdentityResolver identityResolver() {
            return new PassThroughIdentityResolver();
        }

        @Bean
        FixtureAdapter fixtureAdapter() {
            return new FixtureAdapter();
        }
    }

    private record ProcessResult(boolean exited, int exitCode, String output) { }
}
