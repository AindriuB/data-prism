package io.github.aindriub.dataprism.spring.boot;

import io.github.aindriub.dataprism.audit.verify.AuditChainVerifier;
import io.github.aindriub.dataprism.audit.AuditRecorder;
import io.github.aindriub.dataprism.audit.AuditSink;
import io.github.aindriub.dataprism.audit.sink.FileAuditSink;
import io.github.aindriub.dataprism.core.spi.DataSourceAdapter;
import io.github.aindriub.dataprism.core.spi.IdentityResolver;
import io.github.aindriub.dataprism.core.spi.PassThroughIdentityResolver;
import io.github.aindriub.dataprism.core.metrics.PrivacyMetrics;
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
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Proves the end of task 67's wiring, not just that a bean is created: a real
 * {@link AuditRecorder} obtained from a context configured with {@code
 * dataprism.audit.sink=hash-chained} writes to the configured file, and the
 * chain that file holds is intact — verified by task 66's own {@link
 * AuditChainVerifier}, the reader the task file names, rather than by
 * replaying the chain by hand.
 */
class HashChainedAuditSinkTest {

    @Test
    void a_context_configured_with_hash_chained_writes_a_file_with_an_intact_chain(@TempDir Path tempDir)
            throws IOException {
        Path file = tempDir.resolve("audit.log");

        new WebApplicationContextRunner()
                .withConfiguration(AutoConfigurations.of(DataPrismAutoConfiguration.class, McpSecurityWiring.class,
                        io.github.aindriub.dataprism.spring.boot.jwt.JwtDecoderSupport.Configuration.class))
                .withUserConfiguration(ReviewedHttpIntegrationsWithoutAudit.class)
                .withPropertyValues(valid())
                .withPropertyValues("dataprism.audit.sink=hash-chained", "dataprism.audit.file-path=" + file)
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    assertThat(context.getBean(AuditSink.class)).isInstanceOf(FileAuditSink.class);

                    AuditRecorder recorder = context.getBean(AuditRecorder.class);
                    for (int i = 0; i < 3; i++) {
                        recorder.record("principal-" + i, "client", "get_entity_context", "CUSTOMER",
                                "pseudonym-" + i, "fingerprint", "DEFAULT", "scope-" + i, "investigation",
                                "case-1", "ALLOW", Set.of("customer"), Set.of(), "correlation-" + i);
                    }
                });

        assertThat(Files.readAllLines(file, StandardCharsets.UTF_8)).hasSize(3);

        AuditChainVerifier.VerificationReport report = AuditChainVerifier.verify(file);

        assertThat(report.hasBreak()).as("chain must verify intact, no break").isFalse();
        assertThat(report.hasStructuralAnomaly()).as("chain must verify intact, no structural anomaly").isFalse();
        assertThat(report.writers()).hasSize(1);
        assertThat(report.writers().get(0).sequenceCount()).isEqualTo(3);
        assertThat(report.writers().get(0).broken()).isFalse();
    }

    /**
     * {@link io.github.aindriub.dataprism.audit.AuditRecorder} appends {@code
     * "/" + <per-boot suffix>} to build its {@code instanceId}, so a configured writer-id
     * already containing {@code '/'} would make that split ambiguous. Refused here, at
     * property-validation time, with the named {@code INVALID_AUDIT_WRITER} code -- before
     * an {@code AuditRecorder} bean is ever constructed.
     */
    @Test
    void a_writer_id_containing_the_instance_id_separator_is_refused_at_startup() {
        new WebApplicationContextRunner()
                .withConfiguration(AutoConfigurations.of(DataPrismAutoConfiguration.class, McpSecurityWiring.class,
                        io.github.aindriub.dataprism.spring.boot.jwt.JwtDecoderSupport.Configuration.class))
                .withUserConfiguration(ReviewedHttpIntegrationsWithoutAudit.class)
                .withPropertyValues(valid())
                .withPropertyValues("dataprism.audit.sink=slf4j", "dataprism.audit.writer-id=host/1")
                .run(context -> {
                    assertThat(context).hasFailed();
                    Throwable failure = context.getStartupFailure();
                    while (failure.getCause() != null) {
                        failure = failure.getCause();
                    }
                    assertThat(failure.getMessage()).contains("INVALID_AUDIT_WRITER");
                });
    }

    /**
     * A blank writer-id is refused at property-validation time with the
     * named {@code MISSING_AUDIT_WRITER} code, before an {@code AuditRecorder}
     * bean is ever constructed.
     */
    @Test
    void a_blank_writer_id_is_refused_at_startup() {
        new WebApplicationContextRunner()
                .withConfiguration(AutoConfigurations.of(DataPrismAutoConfiguration.class, McpSecurityWiring.class,
                        io.github.aindriub.dataprism.spring.boot.jwt.JwtDecoderSupport.Configuration.class))
                .withUserConfiguration(ReviewedHttpIntegrationsWithoutAudit.class)
                .withPropertyValues(valid())
                .withPropertyValues("dataprism.audit.sink=slf4j", "dataprism.audit.writer-id=")
                .run(context -> {
                    assertThat(context).hasFailed();
                    Throwable failure = context.getStartupFailure();
                    while (failure.getCause() != null) {
                        failure = failure.getCause();
                    }
                    assertThat(failure.getMessage()).contains("MISSING_AUDIT_WRITER");
                });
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
                "dataprism.audit.writer-id=test", "dataprism.metrics.sink=micrometer",
                "dataprism.hazelcast.topology=single-node",
                "dataprism.sources.customer.base-url=https://customer.example",
                "dataprism.sources.customer.timeout=2s"};
    }

    /**
     * Mirrors {@link DataPrismAutoConfigurationTest.ReviewedHttpIntegrationsWithoutAudit}:
     * every reviewed integration except {@code AuditSink}, so the sink actually
     * exercised is the one {@code dataprism.audit.sink=hash-chained} produces.
     */
    @Configuration(proxyBeanMethods = false)
    static class ReviewedHttpIntegrationsWithoutAudit {
        @Bean
        DataSourceAdapter<TestPayload> customerAdapter() {
            return new DataSourceAdapter<>() {
                @Override public String sourceName() { return "customer"; }
                @Override public Class<TestPayload> responseType() { return TestPayload.class; }
                @Override public TestPayload fetch(io.github.aindriub.dataprism.core.spi.DataRequest request) { return null; }
            };
        }

        @Bean
        IdentityResolver identities() {
            return new PassThroughIdentityResolver();
        }

        @Bean
        HmacKeyReferenceResolver keys() {
            return (id, reference) -> (reference + ":" + id + ":resolved-key-material").getBytes(StandardCharsets.UTF_8);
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
