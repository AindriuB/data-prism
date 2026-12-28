package io.github.aindriub.dataprism.spring.boot;

import io.github.aindriub.dataprism.spring.boot.jwt.JwtDecoderSupport;
import jakarta.servlet.http.HttpServlet;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.WebApplicationContextRunner;
import org.springframework.boot.web.servlet.ServletRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import static org.assertj.core.api.Assertions.assertThat;

/** Start and stop without a client (task 362); the stop with one is timed in the server module. */
class McpStreamShutdownTest {

    private final WebApplicationContextRunner context = new WebApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(DataPrismAutoConfiguration.class, McpSecurityWiring.class,
                    JwtDecoderSupport.Configuration.class))
            .withUserConfiguration(DataPrismAutoConfigurationTest.ReviewedHttpIntegrations.class)
            .withPropertyValues(
                    "spring.security.oauth2.resourceserver.jwt.issuer-uri=https://issuer.example",
                    "spring.security.oauth2.resourceserver.jwt.audiences=mcp",
                    "spring.security.oauth2.resourceserver.jwt.jwk-set-uri=https://issuer.example/jwks",
                    "dataprism.security.caller-claims.principal=sub", "dataprism.security.caller-claims.roles=roles",
                    "dataprism.security.caller-claims.investigation=case_id",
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
                    "dataprism.sources.customer.timeout=2s");

    @Test
    void closingAContextWithNoClientStopsTheMount() {
        HttpServlet[] mount = new HttpServlet[1];
        context.run(result -> {
            McpStreamShutdown shutdown = result.getBean(McpStreamShutdown.class);
            assertThat(shutdown.isRunning()).isTrue();
            mount[0] = shutdown.getServlet();
            assertThat(status(mount[0])).isNotEqualTo(503);
        });
        assertThat(status(mount[0])).isEqualTo(503);
    }

    @Test
    void aStopThatMayBeFollowedByAStartLeavesTheMountServing() {
        context.run(result -> {
            result.getSourceApplicationContext().stop();
            result.getSourceApplicationContext().start();

            assertThat(status(result.getBean(McpStreamShutdown.class).getServlet())).isNotEqualTo(503);
        });
    }

    @Test
    void anApplicationThatMountsItsOwnServletStartsAndStopsAsBefore() {
        context.withUserConfiguration(OwnMount.class).run(result -> {
            assertThat(result).hasNotFailed();
            assertThat(result).doesNotHaveBean(McpStreamShutdown.class);
        });
    }

    private static int status(HttpServlet servlet) {
        MockHttpServletRequest request = new MockHttpServletRequest("DELETE", "/mcp");
        MockHttpServletResponse response = new MockHttpServletResponse();
        try {
            servlet.service(request, response);
        } catch (Exception e) {
            throw new AssertionError(e);
        }
        return response.getStatus();
    }

    @Configuration(proxyBeanMethods = false)
    static class OwnMount {
        @Bean
        ServletRegistrationBean<HttpServlet> dataPrismMcpServlet() {
            return new ServletRegistrationBean<>(new HttpServlet() { }, "/mcp");
        }
    }
}
