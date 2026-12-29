package io.github.aindriub.dataprism.orchestration;

import io.github.aindriub.dataprism.annotations.InternalIdentifier;
import io.github.aindriub.dataprism.annotations.LlmExposedModel;
import io.github.aindriub.dataprism.audit.AuditRecorder;
import io.github.aindriub.dataprism.core.engine.DefaultFieldMetadataResolver;
import io.github.aindriub.dataprism.core.limits.InMemoryScopeBudget;
import io.github.aindriub.dataprism.core.limits.RequestLimits;
import io.github.aindriub.dataprism.core.metrics.PrivacyMetrics;
import io.github.aindriub.dataprism.core.model.InvestigationContext;
import io.github.aindriub.dataprism.core.model.PrivacyContext;
import io.github.aindriub.dataprism.core.model.PrivacyScopeType;
import io.github.aindriub.dataprism.core.model.PseudonymisationVersion;
import io.github.aindriub.dataprism.core.model.ScrubResult;
import io.github.aindriub.dataprism.core.model.SourceGrant;
import io.github.aindriub.dataprism.core.spi.DataRequest;
import io.github.aindriub.dataprism.core.spi.DataSourceAdapter;
import io.github.aindriub.dataprism.core.spi.PassThroughIdentityResolver;
import io.github.aindriub.dataprism.core.spi.ScrubbingEngine;
import io.github.aindriub.dataprism.pseudonymisation.HmacValueTokenSource;
import io.github.aindriub.dataprism.pseudonymisation.StaticSecretKeyProvider;
import io.github.aindriub.dataprism.validation.LlmResponseValidator;
import io.github.aindriub.dataprism.validation.ValidationResult;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Two sources and one call slot: an aborted or interrupted request gives back the read of the call that never
 * started, and only that one.
 */
class SourceFanOutAbortChargeTest {

    private static final Clock CLOCK = Clock.fixed(Instant.parse("2026-01-01T00:00:00Z"), ZoneOffset.UTC);
    private static final StaticSecretKeyProvider KEYS =
            StaticSecretKeyProvider.of("development-only-key-not-for-any-real-data");

    @LlmExposedModel
    record Thing(@InternalIdentifier String id) {
    }

    /** Who was called and interrupted, and whose call threads have ended. */
    private final BlockingQueue<String> called = new LinkedBlockingQueue<>();
    private final CountDownLatch interrupted = new CountDownLatch(1);
    private final Map<String, CountDownLatch> ended = new ConcurrentHashMap<>(
            Map.of("one", new CountDownLatch(1), "two", new CountDownLatch(1)));
    private final CountDownLatch release = new CountDownLatch(1);
    private final InMemoryScopeBudget budget = new InMemoryScopeBudget();
    private final SourceFanOut fanOut =
            new SourceFanOut(SourceCircuitBreaker.disabled(), Clock.systemUTC(), SourceFanOutOptions.defaults());

    @AfterEach
    void letCallsGo() {
        release.countDown();
    }

    /** Ignores its interrupt, so that it keeps the one slot and the queued call cannot end by getting it. */
    private final class Stubborn implements DataSourceAdapter<Thing> {
        private final String name;

        Stubborn(String name) {
            this.name = name;
        }

        @Override
        public String sourceName() {
            return name;
        }

        @Override
        public Class<Thing> responseType() {
            return Thing.class;
        }

        @Override
        public Thing fetch(DataRequest request) {
            called.add(name);
            while (release.getCount() > 0) {
                try {
                    release.await();
                } catch (InterruptedException e) {
                    interrupted.countDown();
                }
            }
            return new Thing("1");
        }
    }

    private DefaultContextOrchestrator orchestrator() {
        fanOut.callEndObserver(name -> ended.get(name).countDown());
        var resolver = new DefaultFieldMetadataResolver();
        ScrubbingEngine scrubber = (source, ctx) ->
                new ScrubResult(JsonMapper.builder().build().createObjectNode(), Set.of());
        LlmResponseValidator pass = (response, prohibited, emitted, ctx) -> ValidationResult.ok();
        RequestLimits limits = TestLimits.defaults().maxConcurrency(1)
                .perSourceTimeout(Duration.ofMinutes(5)).requestTimeout(Duration.ofMinutes(5)).build();
        return new DefaultContextOrchestrator(
                List.of(new Stubborn("one"), new Stubborn("two")), scrubber, resolver, List.of(pass),
                (subjectId, namespace, ctx) -> "SUBJ-1",
                new ParameterFingerprinter(KEYS),
                new AuditRecorder(event -> { }, CLOCK, "test-1"),
                new PassThroughIdentityResolver(), fanOut, budget, limits,
                new NamespaceCorrelationService(resolver),
                new SourceAliasing(new HmacValueTokenSource(KEYS)),
                PrivacyMetrics.none(), OrchestrationOptions.defaults());
    }

    private static void request(DefaultContextOrchestrator orchestrator) {
        orchestrator.buildContext(ContextRequest.of("THING", "1"),
                new PrivacyContext("S", PrivacyScopeType.CASE, "DEFAULT", "test",
                        Instant.parse("2030-01-01T00:00:00Z"), PseudonymisationVersion.HMAC_SHA256_V1),
                new InvestigationContext("investigator-1", "client-1", "CASE-1", Set.of(),
                        SourceGrant.of(Set.of("*"))));
    }

    /** {@code running} is the call that got the slot; the other one was queued behind it. */
    private void assertOnlyTheRunningReadIsCharged(String running) throws InterruptedException {
        String queued = running.equals("one") ? "two" : "one";
        assertThat(budget.reads("S", "1")).as("two reserved, the unstarted one given back").isEqualTo(1);
        assertThat(budget.scopeReads("S")).isEqualTo(1);
        assertThat(interrupted.await(10, TimeUnit.SECONDS)).as("the running call is interrupted").isTrue();
        assertThat(ended.get(queued).await(10, TimeUnit.SECONDS))
                .as("the queued call is interrupted, while the running one still holds the slot").isTrue();
        release.countDown();
        assertThat(ended.get(running).await(10, TimeUnit.SECONDS)).isTrue();
        assertThat(called).as("the queued source is never called").isEmpty();
    }

    @Test
    @DisplayName("an aborted request charges one read, interrupts the running call and never calls the queued one")
    void anAbortedRequestChargesOnlyTheCallThatStarted() throws Exception {
        var orchestrator = orchestrator();
        fanOut.tickObserver(now -> {
            if (!called.isEmpty()) {
                throw new IllegalStateException("abort");
            }
        });

        assertThatThrownBy(() -> TestAsync.run(() -> request(orchestrator)).get(20, TimeUnit.SECONDS))
                .hasRootCauseMessage("abort");

        assertOnlyTheRunningReadIsCharged(called.poll());
    }

    @Test
    @DisplayName("an interrupted caller charges one read, interrupts the running call and never calls the queued one")
    void anInterruptedCallerChargesOnlyTheCallThatStarted() throws Exception {
        var orchestrator = orchestrator();
        var returned = new CountDownLatch(1);
        Thread caller = Thread.ofPlatform().daemon().start(() -> {
            try {
                request(orchestrator);
            } finally {
                returned.countDown();
            }
        });
        String running = called.poll(10, TimeUnit.SECONDS);
        assertThat(running).isNotNull();

        caller.interrupt();

        assertThat(returned.await(20, TimeUnit.SECONDS)).isTrue();
        assertOnlyTheRunningReadIsCharged(running);
    }
}
