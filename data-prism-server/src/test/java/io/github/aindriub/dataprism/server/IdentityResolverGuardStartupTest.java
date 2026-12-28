package io.github.aindriub.dataprism.server;

import io.github.aindriub.dataprism.audit.AuditSink;
import io.github.aindriub.dataprism.core.metrics.PrivacyMetrics;
import io.github.aindriub.dataprism.core.spi.DataRequest;
import io.github.aindriub.dataprism.core.spi.DataSourceAdapter;
import io.github.aindriub.dataprism.core.spi.IdentityResolver;
import io.github.aindriub.dataprism.spring.boot.DataPrismConfigurationException;
import io.github.aindriub.dataprism.spring.boot.HmacKeyReferenceResolver;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.autoconfigure.condition.ConditionEvaluationReport;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.web.server.context.WebServerInitializedEvent;
import org.springframework.boot.web.server.servlet.context.ServletWebServerApplicationContext;
import org.springframework.context.ApplicationListener;
import org.springframework.context.ConfigurableApplicationContext;

import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;

/**
 * The identity-resolver guard decides before the web server binds its port. A real server starts on a real
 * port with a defaulted resolver, and the sources are registered by the real {@code ConfiguredJsonSourcesInitializer}.
 * Where a refusal is expected the test holds the configured port itself, so a guard that ran after the server
 * started would fail with a port in use, not with {@code MISSING_IDENTITY_RESOLVER}.
 */
class IdentityResolverGuardStartupTest {
    private static final String CONFIG_LOCATION = "dataprism.json-sources.config-location";

    @TempDir
    Path directory;

    private final List<Object> serverEvents = Collections.synchronizedList(new ArrayList<>());

    @Test
    void one_json_source_starts_and_the_port_accepts_a_connection() throws Exception {
        Path sources = catalogue("alpha-api");
        try (ConfigurableApplicationContext context = start(sources, false, 0)) {
            int port = ((ServletWebServerApplicationContext) context).getWebServer().getPort();
            try (Socket socket = new Socket(InetAddress.getLoopbackAddress(), port)) {
                assertThat(socket.isConnected()).isTrue();
            }
            assertThat(context.getBean(IdentityResolver.class).getClass().getSimpleName())
                    .isEqualTo("DefaultedPassThroughIdentityResolver");
            assertThat(serverEvents).hasSize(1);
        }
    }

    @Test
    void the_decoder_configuration_is_loaded_from_the_imports_file_by_the_real_start_up() throws Exception {
        try (ConfigurableApplicationContext context = start(catalogue("alpha-api"), false, 0)) {
            var outcomes = ConditionEvaluationReport.get(context.getBeanFactory()).getConditionAndOutcomesBySource();
            var decoder = outcomes.get("io.github.aindriub.dataprism.spring.boot.jwt.JwtDecoderSupport$Configuration");
            assertThat(decoder).as("the nested class is an auto-configuration entry").isNotNull();
            assertThat(decoder.isFullMatch()).isTrue();
        }
    }

    @Test
    void two_json_sources_refuse_before_the_port_is_bound() throws Exception {
        assertRefusedBeforeBinding(catalogue("alpha-api", "beta-api"), false);
    }

    @Test
    void one_json_source_and_one_adapter_bean_refuse_before_the_port_is_bound() throws Exception {
        assertRefusedBeforeBinding(catalogue("alpha-api"), true);
    }

    private void assertRefusedBeforeBinding(Path sources, boolean withAdapterBean) throws Exception {
        try (ServerSocket held = new ServerSocket(0, 1, InetAddress.getLoopbackAddress())) {
            Throwable failure = catchThrowable(() -> {
                try (var ignored = start(sources, withAdapterBean, held.getLocalPort())) { }
            });
            Throwable cursor = failure;
            while (cursor != null && cursor.getCause() != null) {
                cursor = cursor.getCause();
            }
            assertThat(cursor).isInstanceOf(DataPrismConfigurationException.class)
                    .hasMessageStartingWith("MISSING_IDENTITY_RESOLVER:")
                    .hasMessageContaining("2 sources")
                    .hasMessageNotContaining("alpha-api").hasMessageNotContaining("beta-api");
            assertThat(serverEvents).isEmpty();
        }
    }

    private ConfigurableApplicationContext start(Path sources, boolean withAdapterBean, int port) {
        ApplicationListener<WebServerInitializedEvent> recorder = serverEvents::add;
        String[] args = Stream.concat(Stream.of(configuration(withAdapterBean)), Stream.of(
                        "--server.port=" + port))
                .toArray(String[]::new);
        // A system property: the starter binds every other dataprism.* key strictly and does not know this one.
        System.setProperty(CONFIG_LOCATION, "file:" + sources.toAbsolutePath());
        try {
            return run(args, withAdapterBean, recorder);
        } finally {
            System.clearProperty(CONFIG_LOCATION);
        }
    }

    private static ConfigurableApplicationContext run(String[] args, boolean withAdapterBean,
            ApplicationListener<WebServerInitializedEvent> recorder) {
        return new SpringApplicationBuilder(DataPrismServerApplication.class)
                .web(WebApplicationType.SERVLET)
                .logStartupInfo(false)
                .listeners(recorder)
                .initializers(context -> {
                    var beans = context.getBeanFactory();
                    beans.registerSingleton("testKeys", (HmacKeyReferenceResolver) (keyId, reference) ->
                            "task-273-test-only-key-material-longer-than-thirty-two-bytes"
                                    .getBytes(StandardCharsets.UTF_8));
                    beans.registerSingleton("testAudit", (AuditSink) event -> { });
                    beans.registerSingleton("testMetrics", PrivacyMetrics.none());
                    if (withAdapterBean) {
                        beans.registerSingleton("testCustomerAdapter", adapter());
                    }
                })
                .run(args);
    }

    private Path catalogue(String... names) throws Exception {
        StringBuilder yaml = new StringBuilder("json-sources:\n");
        for (String name : names) {
            yaml.append("""
                      %s:
                        base-url: https://%s.example
                        path: /customers/{subject}
                        timeout: PT2S
                        model-version: customer-v1
                        subject-json-path: id
                        fields:
                          id:
                            identifier: true
                          name:
                            classifications: [PII]
                            namespace: PERSON_NAME
                            action: SYNTHESIZE
                    """.formatted(name, name));
        }
        Path file = directory.resolve(String.join("-", names) + ".yaml");
        Files.writeString(file, yaml.toString());
        return file;
    }

    private static DataSourceAdapter<TestPayload> adapter() {
        return new DataSourceAdapter<>() {
            @Override public String sourceName() { return "customer"; }
            @Override public Class<TestPayload> responseType() { return TestPayload.class; }
            @Override public TestPayload fetch(DataRequest request) { return null; }
        };
    }

    /** No identity resolver and (unless an adapter bean is supplied) no {@code dataprism.sources} entry. */
    private static String[] configuration(boolean withAdapterBean) {
        List<String> args = new ArrayList<>(List.of(
                "--server.address=127.0.0.1", "--spring.main.banner-mode=off",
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
                "--dataprism.privacy.hmac-key.key-id=v1",
                "--dataprism.privacy.hmac-key.environment-variable=test-key",
                "--dataprism.audit.sink=approved-sink",
                "--dataprism.audit.writer-id=test-server",
                "--dataprism.metrics.sink=micrometer"));
        if (withAdapterBean) {
            args.add("--dataprism.sources.customer.base-url=https://customer.example");
            args.add("--dataprism.sources.customer.timeout=2s");
        }
        return args.toArray(String[]::new);
    }
}
