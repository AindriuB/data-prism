package io.github.aindriub.dataprism.spring.boot;

import io.github.aindriub.dataprism.spring.boot.validation.DataPrismContractValidator;
import com.hazelcast.cluster.MembershipEvent;
import com.hazelcast.cluster.MembershipListener;
import com.hazelcast.core.Hazelcast;
import io.github.aindriub.dataprism.core.model.InvestigationContext;
import io.github.aindriub.dataprism.core.model.PrivacyContext;
import io.github.aindriub.dataprism.core.model.PrivacyScopeType;
import io.github.aindriub.dataprism.core.model.PseudonymisationVersion;
import io.github.aindriub.dataprism.core.model.SourceGrant;
import io.github.aindriub.dataprism.orchestration.ContextOrchestrator;
import io.github.aindriub.dataprism.orchestration.ContextRequest;
import io.github.aindriub.dataprism.orchestration.batch.BatchRequest;
import io.github.aindriub.dataprism.orchestration.batch.BatchResponse;
import io.github.aindriub.dataprism.core.spi.DataRequest;
import io.github.aindriub.dataprism.core.spi.DataSourceAdapter;
import io.github.aindriub.dataprism.core.spi.IdentityResolver;
import io.github.aindriub.dataprism.core.limits.InMemoryScopeBudget;
import io.github.aindriub.dataprism.core.spi.PassThroughIdentityResolver;
import io.github.aindriub.dataprism.core.metrics.PrivacyMetrics;
import io.github.aindriub.dataprism.core.limits.ScopeBudget;
import io.github.aindriub.dataprism.hazelcast.HazelcastScopeBudget;
import io.github.aindriub.dataprism.hazelcast.PrivacyCluster;
import io.modelcontextprotocol.common.McpTransportContext;
import io.modelcontextprotocol.server.McpTransportContextExtractor;
import jakarta.servlet.http.HttpServletRequest;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.FilteredClassLoader;
import org.springframework.boot.test.context.assertj.AssertableWebApplicationContext;
import org.springframework.boot.test.context.runner.WebApplicationContextRunner;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.Instant;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.IntStream;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * {@code dataprism.hazelcast.topology} is a choice with two real, distinct
 * consequences, not a label read by nothing:
 *
 * <ul>
 *   <li>{@code embedded} must produce a {@link ScopeBudget} that is actually
 *       shared across the cluster ({@link HazelcastScopeBudget} over a
 *       {@link PrivacyCluster}), never the per-process {@link InMemoryScopeBudget}
 *       silently standing in for it;
 *   <li>{@code embedded} with the optional {@code data-prism-hazelcast}
 *       dependency absent must refuse startup with a stable code, never fall
 *       back to an unshared budget that looks the same as the shared one;
 *   <li>{@code single-node} must produce the per-process budget, honestly.
 * </ul>
 */
class SharedReadBudgetTest {

    @AfterEach
    void shutDownEveryClusterMemberThisTestStarted() {
        // The auto-configuration builds a PrivacyCluster from the dataprism.hazelcast
        // cluster settings, which this test never gets a handle to directly — the
        // bean is a ScopeBudget, not a PrivacyCluster. Hazelcast.shutdownAll()
        // is the only way to stop the embedded member(s) a test below started,
        // rather than leaking them into every later test in this JVM.
        Hazelcast.shutdownAll();
    }

    @Test
    void embedded_topology_produces_a_cluster_backed_budget() {
        runner("embedded").run(result -> {
            assertThat(result).hasNotFailed();
            assertThat(result.getBean(ScopeBudget.class)).isInstanceOf(HazelcastScopeBudget.class);
        });
    }

    @Test
    void embedded_topology_honours_reidentification_enabled() {
        runner("embedded", "dataprism.hazelcast.reidentification-enabled=true",
                "dataprism.hazelcast.reidentification-controls-reference=REVIEWED_REIDENTIFICATION_CONTROLS")
                .run(result -> {
            assertThat(result).hasNotFailed();
            ScopeBudget budget = result.getBean(ScopeBudget.class);
            PrivacyCluster cluster = (PrivacyCluster) ReflectionTestUtils.getField(budget, "cluster");
            assertThat(cluster.reidentificationEnabled()).isTrue();
        });
    }

    @Test
    void single_node_topology_produces_the_per_process_budget() {
        runner("single-node").run(result -> {
            assertThat(result).hasNotFailed();
            assertThat(result.getBean(ScopeBudget.class)).isInstanceOf(InMemoryScopeBudget.class);
        });
    }

    /**
     * The one most at risk of a cannot-fail assertion: if the classloader below
     * did not really remove Hazelcast from view, this context would boot with a
     * {@link HazelcastScopeBudget} and the assertion on the refusal code would
     * simply never run against the path it claims to. Proven by mutation instead
     * of trusted on sight — see this task's close-out for both observations.
     */
    @Test
    void embedded_topology_without_hazelcast_on_the_classpath_refuses_startup() {
        runner("embedded")
                .withClassLoader(new FilteredClassLoader("com.hazelcast"))
                .run(result -> {
                    assertThat(result).hasFailed();
                    assertThat(rootMessage(result.getStartupFailure())).contains("MISSING_SHARED_BUDGET");
                });
    }

    /**
     * Every other test in this class configures {@code dataprism.audit.sink=approved-sink}
     * (see {@link #runner}) alongside an {@code AuditSink} bean, so none of them ever
     * drives {@link DataPrismContractValidator} far enough to notice whether an absent
     * bean still refuses -- the shared-budget outcome they assert is unrelated. Task 73:
     * pin that explicitly, with the bean withheld, rather than leave the gap.
     */
    @Test
    void approvedAuditSinkWithNoAuditSinkBeanRefusesAtTheContractValidator() {
        WebApplicationContextRunner runner = new WebApplicationContextRunner()
                .withConfiguration(AutoConfigurations.of(DataPrismAutoConfiguration.class, McpSecurityWiring.class,
                        io.github.aindriub.dataprism.spring.boot.jwt.JwtDecoderSupport.Configuration.class))
                .withUserConfiguration(ReviewedHttpIntegrationsWithoutAudit.class)
                .withPropertyValues(
                        "spring.security.oauth2.resourceserver.jwt.issuer-uri=https://issuer.example",
                        "spring.security.oauth2.resourceserver.jwt.audiences=mcp",
                        "spring.security.oauth2.resourceserver.jwt.jwk-set-uri=https://issuer.example/jwks",
                        "dataprism.security.caller-claims.principal=sub",
                        "dataprism.security.caller-claims.roles=roles",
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
                        "dataprism.metrics.sink=micrometer",
                        "dataprism.sources.customer.base-url=https://customer.example",
                        "dataprism.sources.customer.timeout=2s",
                        "dataprism.hazelcast.topology=single-node");

        runner.run(result -> {
            assertThat(result).hasFailed();
            String message = rootMessage(result.getStartupFailure());
            assertThat(message).contains("AUDIT_SINK_BEAN_REQUIRED");
            assertThat(message).contains("dataprism.audit.sink=approved-sink");
        });
    }

    @Configuration(proxyBeanMethods = false)
    static class ReviewedHttpIntegrationsWithoutAudit {
        @Bean DataSourceAdapter<TestPayload> customerAdapter() {
            return new DataSourceAdapter<>() {
                @Override public String sourceName() { return "customer"; }
                @Override public Class<TestPayload> responseType() { return TestPayload.class; }
                @Override public TestPayload fetch(DataRequest request) { throw new UnsupportedOperationException(); }
            };
        }
        @Bean IdentityResolver identities() { return new PassThroughIdentityResolver(); }
        @Bean HmacKeyReferenceResolver keys() {
            return (id, reference) -> (reference + ":" + id + ":resolved-key-material").getBytes();
        }
        @Bean PrivacyMetrics metrics() { return PrivacyMetrics.none(); }
        @Bean McpTransportContextExtractor<HttpServletRequest> callerExtractor() {
            return request -> McpTransportContext.EMPTY;
        }
    }

    /**
     * Migrated from {@code ApplicationContextRunner} to {@link
     * WebApplicationContextRunner} (task 39): the new {@code
     * dataPrismMcpTransportPreflight} refuses a non-web context at the default
     * {@code dataprism.transport.mode=HTTP}. Every assertion in this class is
     * unchanged; only the runner type and the fixture — {@code ReviewedIntegrations}
     * swapped for {@code ReviewedHttpIntegrations}, which adds the caller-context
     * extractor the HTTP transport requires — changed.
     */
    private static WebApplicationContextRunner runner(String topology, String... extra) {
        WebApplicationContextRunner runner = new WebApplicationContextRunner()
                .withConfiguration(AutoConfigurations.of(DataPrismAutoConfiguration.class, McpSecurityWiring.class,
                        io.github.aindriub.dataprism.spring.boot.jwt.JwtDecoderSupport.Configuration.class))
                .withUserConfiguration(DataPrismAutoConfigurationTest.ReviewedHttpIntegrations.class)
                .withPropertyValues(
                        "spring.security.oauth2.resourceserver.jwt.issuer-uri=https://issuer.example",
                        "spring.security.oauth2.resourceserver.jwt.audiences=mcp",
                        "spring.security.oauth2.resourceserver.jwt.jwk-set-uri=https://issuer.example/jwks",
                        "dataprism.security.caller-claims.principal=sub",
                        "dataprism.security.caller-claims.roles=roles",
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
                        "dataprism.metrics.sink=micrometer",
                        "dataprism.sources.customer.base-url=https://customer.example",
                        "dataprism.sources.customer.timeout=2s",
                        "dataprism.hazelcast.topology=" + topology);
        if ("embedded".equals(topology)) {
            runner = runner.withPropertyValues(ClusterConfigurationTest.singleMember());
        }
        return extra.length == 0 ? runner : runner.withPropertyValues(extra);
    }

    /**
     * Two members of one cluster run a batch of eight subjects each at the same time, under one scope total of
     * six: every granted read is made once, so together they make exactly six.
     */
    @Test
    void batches_run_at_the_same_time_on_two_contexts_cannot_together_pass_the_scope_total() {
        String name = ClusterConfigurationTest.uniqueName();
        int portA = ClusterConfigurationTest.freePort();
        int portB = ClusterConfigurationTest.freePort();
        CountingSource.READS.set(0);
        member(name, portA, portA, portB).run(first -> member(name, portB, portA, portB).run(second -> {
            assertThat(first).hasNotFailed();
            assertThat(second).hasNotFailed();
            awaitTwoMembers(first.getBean(PrivacyCluster.class));
            awaitTwoMembers(second.getBean(PrivacyCluster.class));

            CyclicBarrier together = new CyclicBarrier(2);
            ExecutorService both = Executors.newFixedThreadPool(2);
            try {
                Future<BatchResponse> one = both.submit(() -> batchOfEight(first, "a", together));
                Future<BatchResponse> two = both.submit(() -> batchOfEight(second, "b", together));
                int done = one.get(30, TimeUnit.SECONDS).summary().done()
                        + two.get(30, TimeUnit.SECONDS).summary().done();

                assertThat(done).isEqualTo(6);
                assertThat(CountingSource.READS).hasValue(6);
            } finally {
                both.shutdownNow();
            }
        }));
    }

    private static WebApplicationContextRunner member(String name, int port, int portA, int portB) {
        return runner("single-node", "dataprism.hazelcast.topology=embedded",
                "dataprism.hazelcast.cluster-name=" + name, "dataprism.hazelcast.join.mode=tcp-ip",
                "dataprism.hazelcast.join.members[0]=127.0.0.1:" + portA,
                "dataprism.hazelcast.join.members[1]=127.0.0.1:" + portB,
                "dataprism.hazelcast.member.port=" + port, "dataprism.hazelcast.member.interface=127.0.0.1",
                "dataprism.hazelcast.trusted-network=true", "dataprism.limits.scope-total-read-budget=6",
                "dataprism.batch.default-size=8")
                .withPropertyValues(ClusterConfigurationTest.KEYS)
                .withAllowBeanDefinitionOverriding(true)
                .withUserConfiguration(CountingSource.class);
    }

    private static BatchResponse batchOfEight(AssertableWebApplicationContext context, String member,
                                              CyclicBarrier together) throws Exception {
        ContextOrchestrator orchestrator = context.getBean(ContextOrchestrator.class);
        PrivacyContext scope = new PrivacyContext("CASE-1", PrivacyScopeType.CASE, "DEFAULT", "test",
                Instant.parse("2090-01-01T00:00:00Z"), context.getBean(PseudonymisationVersion.class));
        InvestigationContext caller = new InvestigationContext("investigator-1", "client-1", "CASE-1", Set.of(),
                SourceGrant.of(Set.of("*")));
        BatchRequest request = BatchRequest.of(IntStream.range(0, 8)
                .mapToObj(i -> ContextRequest.of("PARCEL", "subject-" + member + i)).toList());
        together.await(30, TimeUnit.SECONDS);
        return orchestrator.buildContexts(request, scope, caller);
    }

    /** Told by a membership event and not by polling. */
    private static void awaitTwoMembers(PrivacyCluster cluster) throws InterruptedException {
        CountDownLatch settled = new CountDownLatch(1);
        var members = cluster.instance().getCluster();
        UUID registration = members.addMembershipListener(new MembershipListener() {
            @Override
            public void memberAdded(MembershipEvent event) {
                if (event.getMembers().size() == 2) {
                    settled.countDown();
                }
            }

            @Override
            public void memberRemoved(MembershipEvent event) {
            }
        });
        try {
            if (members.getMembers().size() == 2) {
                settled.countDown();
            }
            assertThat(settled.await(30, TimeUnit.SECONDS)).as("a cluster of two formed").isTrue();
        } finally {
            members.removeMembershipListener(registration);
        }
    }

    /** Replaces the fixture's source with one that answers and counts its reads. */
    @Configuration(proxyBeanMethods = false)
    static class CountingSource {
        static final AtomicInteger READS = new AtomicInteger();

        @Bean
        DataSourceAdapter<BatchAndBulkConfigurationTest.Parcel> customerAdapter() {
            return new DataSourceAdapter<>() {
                @Override public String sourceName() { return "customer"; }
                @Override public Class<BatchAndBulkConfigurationTest.Parcel> responseType() {
                    return BatchAndBulkConfigurationTest.Parcel.class;
                }
                @Override public BatchAndBulkConfigurationTest.Parcel fetch(DataRequest request) {
                    READS.incrementAndGet();
                    return new BatchAndBulkConfigurationTest.Parcel(java.util.List.of());
                }
            };
        }
    }

    private static String rootMessage(Throwable failure) {
        Throwable current = failure;
        while (current.getCause() != null) current = current.getCause();
        return current.getMessage();
    }
}
