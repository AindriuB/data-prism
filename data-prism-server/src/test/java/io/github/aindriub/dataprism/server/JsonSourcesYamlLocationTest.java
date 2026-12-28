package io.github.aindriub.dataprism.server;

import io.github.aindriub.dataprism.audit.AuditSink;
import io.github.aindriub.dataprism.core.metrics.PrivacyMetrics;
import io.github.aindriub.dataprism.core.spi.IdentityResolver;
import io.github.aindriub.dataprism.core.spi.PassThroughIdentityResolver;
import io.github.aindriub.dataprism.spring.boot.DataPrismProperties;
import io.github.aindriub.dataprism.spring.boot.HmacKeyReferenceResolver;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.context.ConfigurableApplicationContext;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * With the connector on the classpath, {@code dataprism.json-sources.config-location} given in a YAML
 * configuration file registers the configured sources, as one value and as a list. Fixture values are invented.
 */
class JsonSourcesYamlLocationTest {

    @TempDir
    Path dir;

    private Path sourceFile(String fileName, String sourceName) throws Exception {
        Path file = dir.resolve(fileName);
        Files.createDirectories(file.getParent());
        Files.writeString(file, """
                json-sources:
                  %s:
                    base-url: https://upstream.example.invalid
                    path: /records/{subject}
                    timeout: PT2S
                    model-version: yaml-location-v1
                    subject-json-path: id
                    fields:
                      id:
                        identifier: true
                      tier:
                        nonSensitive: "enumerated service tier, reviewed as inert"
                """.formatted(sourceName));
        return file;
    }

    private ConfigurableApplicationContext start(String applicationYaml) throws Exception {
        Path yaml = dir.resolve("config/application.yaml");
        Files.createDirectories(yaml.getParent());
        Files.writeString(yaml, applicationYaml);
        return new SpringApplicationBuilder(DataPrismServerApplication.class)
                .web(WebApplicationType.SERVLET)
                .logStartupInfo(false)
                .initializers(context -> {
                    var beans = context.getBeanFactory();
                    beans.registerSingleton("testKeys", (HmacKeyReferenceResolver) (keyId, reference) ->
                            "task-277-test-only-key-material-longer-than-thirty-two-bytes"
                                    .getBytes(StandardCharsets.UTF_8));
                    beans.registerSingleton("testAudit", (AuditSink) event -> { });
                    beans.registerSingleton("testMetrics", PrivacyMetrics.none());
                    beans.registerSingleton("testIdentityResolver", (IdentityResolver) new PassThroughIdentityResolver());
                })
                .run("--spring.config.additional-location=file:" + yaml,
                        "--server.port=0", "--server.address=127.0.0.1", "--spring.main.banner-mode=off",
                        "--spring.security.oauth2.resourceserver.jwt.issuer-uri=https://issuer.example",
                        "--spring.security.oauth2.resourceserver.jwt.audiences=mcp",
                        "--spring.security.oauth2.resourceserver.jwt.jwk-set-uri=https://issuer.example/jwks",
                        "--dataprism.security.caller-claims.principal=sub",
                        "--dataprism.security.caller-claims.roles=roles",
                        "--dataprism.security.caller-claims.investigation=case_id",
                        // A real deployment supplies a CaseAuthorizer bean and lists its allowed clients.
                        "--dataprism.security-policy.case-authorisation=token-trusted",
                        "--dataprism.security-policy.client-allowlist=unrestricted",
                        "--dataprism.security-policy.purposes[0]=investigation",
                        "--dataprism.security-policy.roles.investigator[0]=GET_ENTITY_CONTEXT",
                        "--dataprism.security-policy.role-sources.investigator[0]=*",
                        "--dataprism.privacy.profile=DEFAULT", "--dataprism.privacy.scope-lifetime=8h",
                        "--dataprism.privacy.hmac-key.key-id=v1",
                        "--dataprism.privacy.hmac-key.environment-variable=test-key",
                        "--dataprism.audit.sink=approved-sink", "--dataprism.audit.writer-id=test-server",
                        "--dataprism.metrics.sink=micrometer", "--dataprism.hazelcast.topology=single-node");
    }

    @Test
    @DisplayName("a single value in application.yaml registers the configured source")
    void singleValue() throws Exception {
        Path one = sourceFile("one.yaml", "yaml-one");
        try (ConfigurableApplicationContext context = start("""
                dataprism:
                  json-sources:
                    config-location: file:%s
                """.formatted(one))) {
            assertThat(context.containsBean("dataPrismConfiguredJsonSource_yaml-one")).isTrue();
        }
    }

    @Test
    @DisplayName("a list in application.yaml registers the sources of both files")
    void list() throws Exception {
        Path one = sourceFile("one.yaml", "yaml-one");
        Path two = sourceFile("two.yaml", "yaml-two");
        try (ConfigurableApplicationContext context = start("""
                dataprism:
                  json-sources:
                    config-location:
                      - file:%s
                      - file:%s
                """.formatted(one, two))) {
            assertThat(context.containsBean("dataPrismConfiguredJsonSource_yaml-one")).isTrue();
            assertThat(context.containsBean("dataPrismConfiguredJsonSource_yaml-two")).isTrue();
        }
    }

    @Test
    @DisplayName("a path with a comma is one location, and the bound value holds one entry")
    void commaIsNotASeparator() throws Exception {
        Path one = sourceFile("with,comma/one.yaml", "yaml-comma");
        try (ConfigurableApplicationContext context = start("""
                dataprism:
                  json-sources:
                    config-location: file:%s
                """.formatted(one))) {
            assertThat(context.containsBean("dataPrismConfiguredJsonSource_yaml-comma")).isTrue();
            assertThat(context.getBean(DataPrismProperties.class).getJsonSources().getConfigLocation())
                    .containsExactly("file:" + one);
        }
    }
}
