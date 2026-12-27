package io.github.aindriub.dataprism.spring.boot;

import tools.jackson.databind.node.ObjectNode;
import io.github.aindriub.dataprism.audit.AuditSink;
import io.github.aindriub.dataprism.core.spi.DataRequest;
import io.github.aindriub.dataprism.core.spi.DataSourceAdapter;
import io.github.aindriub.dataprism.core.engine.DefaultFieldMetadataResolver;
import io.github.aindriub.dataprism.core.spi.FieldMetadataResolver;
import io.github.aindriub.dataprism.core.spi.IdentityResolver;
import io.github.aindriub.dataprism.core.engine.JsonTreeScrubbingEngine;
import io.github.aindriub.dataprism.core.model.PrivacyContext;
import io.github.aindriub.dataprism.core.metrics.PrivacyMetrics;
import io.github.aindriub.dataprism.core.model.PrivacyScopeType;
import io.github.aindriub.dataprism.core.model.PseudonymisationVersion;
import io.github.aindriub.dataprism.core.descriptor.DescriptorFieldMetadataResolver;
import io.modelcontextprotocol.common.McpTransportContext;
import io.modelcontextprotocol.server.McpTransportContextExtractor;
import jakarta.servlet.http.HttpServletRequest;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.WebApplicationContextRunner;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Wires an optional {@code dataprism.privacy.descriptor-file} into the
 * {@link FieldMetadataResolver} bean. Unset, nothing changes; set, it must load
 * and validate eagerly, and any bad input refuses startup rather than silently
 * keeping the annotation-only resolver — see {@code PrivacyEngineWiring
 * #dataPrismFieldMetadataResolver}.
 */
class ModelDescriptorsConfigurationTest {

    private static final String PACKAGE = ModelDescriptorsConfigurationTest.class.getName();

    /** Stands in for a generated or third-party DTO: no annotations at all. */
    record DescriptorOnlyModel(String id, String name, String status) {
    }

    /**
     * Migrated from {@code ApplicationContextRunner} to {@link
     * WebApplicationContextRunner} (task 39): the new {@code
     * dataPrismMcpTransportPreflight} refuses a non-web context at the default
     * {@code dataprism.transport.mode=HTTP}. Every assertion below is unchanged;
     * only the runner type and the addition of {@link ReviewedIntegrations
     * #callerExtractor()} changed.
     */
    private final WebApplicationContextRunner context = new WebApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(DataPrismAutoConfiguration.class, McpSecurityWiring.class,
                        io.github.aindriub.dataprism.spring.boot.jwt.JwtDecoderSupport.Configuration.class))
            .withUserConfiguration(ReviewedIntegrations.class)
            .withPropertyValues(valid());

    @Test
    void unset_property_leaves_the_default_resolver_in_place() {
        context.run(result -> {
            assertThat(result).hasNotFailed();
            assertThat(result.getBean(FieldMetadataResolver.class))
                    .isExactlyInstanceOf(DefaultFieldMetadataResolver.class);
        });
    }

    @Test
    void a_readable_descriptor_file_wraps_the_default_resolver_and_scrubs_accordingly(@TempDir Path dir)
            throws IOException {
        Path file = dir.resolve("models.yaml");
        Files.writeString(file, """
                models:
                  %s$DescriptorOnlyModel:
                    exposed: true
                    undeclaredFields: DROP
                    fields:
                      id: { identifier: self }
                      name: { classifications: [CONFIDENTIAL] }
                      status: { nonSensitive: enumerated lifecycle state }
                """.formatted(PACKAGE));

        context.withPropertyValues("dataprism.privacy.descriptor-file=" + file)
                .run(result -> {
                    assertThat(result).hasNotFailed();
                    FieldMetadataResolver resolver = result.getBean(FieldMetadataResolver.class);
                    assertThat(resolver).isInstanceOf(DescriptorFieldMetadataResolver.class);

                    JsonTreeScrubbingEngine engine = result.getBean(JsonTreeScrubbingEngine.class);
                    PseudonymisationVersion version = result.getBean(PseudonymisationVersion.class);
                    ObjectNode out = engine.scrub(
                            new DescriptorOnlyModel("id-1", "confidential-name", "ACTIVE"),
                            new PrivacyContext("C-1", PrivacyScopeType.CASE, "DEFAULT", "test",
                                    Instant.parse("2030-01-01T00:00:00Z"), version)).tree();

                    assertThat(out.get("name").asString()).isEqualTo(JsonTreeScrubbingEngine.REDACTED);
                    assertThat(out.get("status").asString()).isEqualTo("ACTIVE");
                    assertThat(out.has("id")).isFalse();
                    assertThat(out.toString()).doesNotContain("confidential-name");
                });
    }

    @Test
    void refuses_a_descriptor_file_that_does_not_exist(@TempDir Path dir) {
        Path missing = dir.resolve("does-not-exist.yaml");
        fails("MODEL_DESCRIPTOR_FILE_NOT_FOUND", missing.toString());
    }

    @Test
    void refuses_a_descriptor_file_that_cannot_be_read_as_a_file(@TempDir Path dir) {
        // A directory is not a regular, readable file: this exercises the refusal
        // deterministically, without depending on filesystem permission support.
        fails("MODEL_DESCRIPTOR_FILE_UNREADABLE", dir.toString());
    }

    @Test
    void refuses_a_descriptor_file_with_no_models_section(@TempDir Path dir) throws IOException {
        Path file = dir.resolve("no-models.yaml");
        Files.writeString(file, "not-models: true\n");
        fails("INVALID_MODEL_DESCRIPTOR_FILE", file.toString());
    }

    @Test
    void refuses_a_descriptor_that_declares_undeclared_fields_non_sensitive(@TempDir Path dir) throws IOException {
        Path file = dir.resolve("unsafe.yaml");
        Files.writeString(file, """
                models:
                  %s$DescriptorOnlyModel:
                    exposed: true
                    undeclaredFields: NON_SENSITIVE
                """.formatted(PACKAGE));
        fails("UNSAFE_MODEL_DESCRIPTOR_UNDECLARED_FIELDS", file.toString());
    }

    @Test
    void chains_the_readers_code_onto_an_invalid_descriptor_refusal(@TempDir Path dir) throws IOException {
        Path file = dir.resolve("unknown-key.yaml");
        Files.writeString(file, """
                models:
                  %s$DescriptorOnlyModel:
                    exposed: true
                    surprise: true
                """.formatted(PACKAGE));
        context.withPropertyValues("dataprism.privacy.descriptor-file=" + file).run(result -> {
            assertThat(result).hasFailed();
            Throwable failure = result.getStartupFailure();
            while (!(failure instanceof DataPrismConfigurationException)) {
                failure = failure.getCause();
            }
            DataPrismConfigurationException refusal = (DataPrismConfigurationException) failure;
            assertThat(refusal.code()).isEqualTo("INVALID_MODEL_DESCRIPTOR_FILE");
            assertThat(refusal.getCause()).isNotNull();
            assertThat(refusal.getCause().getMessage()).startsWith("UNKNOWN_CONFIG_KEY");
            assertThat(refusal.getMessage()).doesNotContain(file.toString());
        });
    }

    @Test
    void does_not_chain_a_reader_message_that_carries_a_configured_value(@TempDir Path dir) throws IOException {
        Path file = dir.resolve("bad-enum.yaml");
        Files.writeString(file, """
                models:
                  %s$DescriptorOnlyModel:
                    exposed: true
                    fields:
                      name:
                        classifications: "hunter2-not-a-classification"
                """.formatted(PACKAGE));
        context.withPropertyValues("dataprism.privacy.descriptor-file=" + file).run(result -> {
            assertThat(result).hasFailed();
            for (Throwable t = result.getStartupFailure(); t != null; t = t.getCause()) {
                assertThat(String.valueOf(t.getMessage()).toLowerCase(java.util.Locale.ROOT)).doesNotContain("hunter2");
            }
        });
    }

    private void fails(String code, String descriptorFile) {
        context.withPropertyValues("dataprism.privacy.descriptor-file=" + descriptorFile).run(result -> {
            assertThat(result).hasFailed();
            String message = rootMessage(result.getStartupFailure());
            assertThat(message).contains(code);
            assertThat(message).doesNotContain(PACKAGE);
        });
    }

    private static String rootMessage(Throwable failure) {
        // The refusal itself, not what it chains: a descriptor refusal now carries the reader's code as its cause.
        Throwable current = failure;
        while (!(current instanceof DataPrismConfigurationException) && current.getCause() != null) {
            current = current.getCause();
        }
        return current.getMessage();
    }

    private static String[] valid() {
        return new String[] {
                "spring.security.oauth2.resourceserver.jwt.issuer-uri=https://issuer.example", "spring.security.oauth2.resourceserver.jwt.audiences=mcp",
                "spring.security.oauth2.resourceserver.jwt.jwk-set-uri=https://issuer.example/jwks",
                "dataprism.security.caller-claims.principal=sub", "dataprism.security.caller-claims.roles=roles",
                "dataprism.security.caller-claims.investigation=case_id",
                // A real deployment supplies a CaseAuthorizer bean and lists its allowed clients; this one trusts the token.
                "dataprism.security-policy.case-authorisation=token-trusted",
                "dataprism.security-policy.client-allowlist=unrestricted",
                "dataprism.security-policy.purposes[0]=investigation",
                "dataprism.security-policy.roles.investigator[0]=GET_ENTITY_CONTEXT",
                "dataprism.security-policy.role-sources.investigator[0]=*",
                "dataprism.privacy.profile=DEFAULT", "dataprism.privacy.scope-lifetime=8h",
                "dataprism.privacy.hmac-key.key-id=v1",
                "dataprism.privacy.hmac-key.environment-variable=DATAPRISM_HMAC_KEY_REF",
                "dataprism.audit.sink=approved-sink", "dataprism.audit.writer-id=test",
                "dataprism.metrics.sink=micrometer", "dataprism.hazelcast.topology=single-node",
                "dataprism.sources.customer.base-url=https://customer.example",
                "dataprism.sources.customer.timeout=2s" };
    }

    @Configuration(proxyBeanMethods = false)
    static class ReviewedIntegrations {
        @Bean
        DataSourceAdapter<TestPayload> customerAdapter() {
            return new DataSourceAdapter<>() {
                public String sourceName() {
                    return "customer";
                }

                public Class<TestPayload> responseType() {
                    return TestPayload.class;
                }

                public TestPayload fetch(DataRequest request) {
                    return null;
                }
            };
        }

        @Bean
        IdentityResolver identities() {
            return new io.github.aindriub.dataprism.core.spi.PassThroughIdentityResolver();
        }

        @Bean
        HmacKeyReferenceResolver keys() {
            return (id, reference) -> (reference + ":" + id + ":resolved-key-material").getBytes();
        }

        @Bean
        AuditSink audit() {
            return event -> {
            };
        }

        @Bean
        PrivacyMetrics metrics() {
            return PrivacyMetrics.none();
        }

        @Bean
        McpTransportContextExtractor<HttpServletRequest> callerExtractor() {
            return request -> McpTransportContext.EMPTY;
        }
    }
}
