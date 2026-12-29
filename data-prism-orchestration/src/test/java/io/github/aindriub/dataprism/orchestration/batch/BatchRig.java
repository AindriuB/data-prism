package io.github.aindriub.dataprism.orchestration.batch;

import io.github.aindriub.dataprism.annotations.DataClassification;
import io.github.aindriub.dataprism.annotations.InternalIdentifier;
import io.github.aindriub.dataprism.annotations.LlmExposedModel;
import io.github.aindriub.dataprism.annotations.PrivacyAction;
import io.github.aindriub.dataprism.annotations.PrivacyNamespace;
import io.github.aindriub.dataprism.annotations.SensitiveData;
import io.github.aindriub.dataprism.audit.AuditChainMode;
import io.github.aindriub.dataprism.audit.AuditEvent;
import io.github.aindriub.dataprism.audit.AuditRecorder;
import io.github.aindriub.dataprism.core.engine.DefaultFieldMetadataResolver;
import io.github.aindriub.dataprism.core.limits.InMemoryScopeBudget;
import io.github.aindriub.dataprism.core.limits.ReadReservation;
import io.github.aindriub.dataprism.core.limits.RequestLimits;
import io.github.aindriub.dataprism.core.limits.ScopeBudget;
import io.github.aindriub.dataprism.core.metrics.Metric;
import io.github.aindriub.dataprism.core.metrics.PrivacyMetrics;
import io.github.aindriub.dataprism.core.model.InvestigationContext;
import io.github.aindriub.dataprism.core.model.PrivacyContext;
import io.github.aindriub.dataprism.core.model.PrivacyScopeType;
import io.github.aindriub.dataprism.core.model.PseudonymisationVersion;
import io.github.aindriub.dataprism.core.model.ScrubResult;
import io.github.aindriub.dataprism.core.model.SourceGrant;
import io.github.aindriub.dataprism.core.refusal.PrivacyRefusedException;
import io.github.aindriub.dataprism.core.spi.DataRequest;
import io.github.aindriub.dataprism.core.spi.DataSourceAdapter;
import io.github.aindriub.dataprism.core.spi.FieldMetadataResolver;
import io.github.aindriub.dataprism.core.spi.IdentityResolver;
import io.github.aindriub.dataprism.core.spi.ValueTokenSource;
import io.github.aindriub.dataprism.core.spi.PassThroughIdentityResolver;
import io.github.aindriub.dataprism.core.spi.ScrubbingEngine;
import io.github.aindriub.dataprism.orchestration.ContextRequest;
import io.github.aindriub.dataprism.orchestration.DefaultContextOrchestrator;
import io.github.aindriub.dataprism.orchestration.NamespaceCorrelationService;
import io.github.aindriub.dataprism.orchestration.OrchestrationOptions;
import io.github.aindriub.dataprism.orchestration.ParameterFingerprinter;
import io.github.aindriub.dataprism.orchestration.SourceAliasing;
import io.github.aindriub.dataprism.orchestration.SourceCircuitBreaker;
import io.github.aindriub.dataprism.orchestration.SourceFanOut;
import io.github.aindriub.dataprism.orchestration.SourceFanOutOptions;
import io.github.aindriub.dataprism.pseudonymisation.HmacValueTokenSource;
import io.github.aindriub.dataprism.pseudonymisation.StaticSecretKeyProvider;
import io.github.aindriub.dataprism.validation.LlmResponseValidator;
import io.github.aindriub.dataprism.validation.ValidationResult;
import io.github.aindriub.dataprism.validation.Violation;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BiConsumer;
import java.util.function.BinaryOperator;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.IntFunction;
import java.util.function.Predicate;

/**
 * A real orchestrator over invented sources. What a subject does is decided by its id: see {@link #scrub}.
 */
final class BatchRig {

    static final Instant START = Instant.parse("2026-01-01T00:00:00Z");

    /** A clock that moves only when a test moves it. */
    static final class SteppedClock extends Clock {
        private final AtomicReference<Instant> now = new AtomicReference<>(START);

        void advance(Duration by) {
            now.updateAndGet(at -> at.plus(by));
        }

        @Override
        public Instant instant() {
            return now.get();
        }

        @Override
        public ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return this;
        }
    }

    @LlmExposedModel
    record Thing(@InternalIdentifier String id, String value,
                 @SensitiveData(classifications = DataClassification.PII,
                         namespace = PrivacyNamespace.PERSON_NAME) String person) {
    }

    /** Records every reservation and release, and delegates to a real budget. */
    final class Budget implements ScopeBudget {
        final InMemoryScopeBudget delegate = new InMemoryScopeBudget();

        @Override
        public boolean tryRead(String scopeId, String subjectId, int budget) {
            return delegate.tryRead(scopeId, subjectId, budget);
        }

        @Override
        public int reads(String scopeId, String subjectId) {
            return delegate.reads(scopeId, subjectId);
        }

        @Override
        public void forget(String scopeId) {
            delegate.forget(scopeId);
        }

        @Override
        public ReadReservation reserve(String scopeId, String subjectId, int reads, int subjectBudget,
                                       int scopeTotalBudget) {
            journal.add("reserve " + subjectId + " " + reads);
            onReserve.accept(subjectId);
            return delegate.reserve(scopeId, subjectId, reads, subjectBudget, scopeTotalBudget);
        }

        @Override
        public void release(ReadReservation reservation, int unused) {
            delegate.release(reservation, unused);
        }

        @Override
        public int scopeReads(String scopeId) {
            return delegate.scopeReads(scopeId);
        }
    }

    static final class Source implements DataSourceAdapter<Thing> {
        private final String name;
        private final Function<String, Thing> answer;

        Source(String name, Function<String, Thing> answer) {
            this.name = name;
            this.answer = answer;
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
            return answer.apply(request.subjectId());
        }
    }

    final SteppedClock clock = new SteppedClock();
    final List<String> journal = Collections.synchronizedList(new ArrayList<>());
    final List<AuditEvent> events = new CopyOnWriteArrayList<>();
    final Map<Metric, AtomicInteger> metrics = new ConcurrentHashMap<>();
    final AtomicInteger synthetics = new AtomicInteger();
    final Budget budget = new Budget();

    /** Run on the source call's own thread, with source name and subject id, before it answers. */
    BiConsumer<String, String> onFetch = (source, id) -> { };
    Predicate<AuditEvent> auditFails = event -> false;
    /** Run when a source call's latency is recorded, after which its fan-out reads the clock no more. */
    Runnable onLatency = () -> { };
    /** Run when a subject's reads are reserved. */
    Consumer<String> onReserve = id -> { };
    /** The person a source's record names, by source and subject id. */
    BinaryOperator<String> person = (source, id) -> "Invented Person";
    IdentityResolver identities = new PassThroughIdentityResolver();
    /** What the field resolver throws on its n-th call after the first fetch, from 1; null for none. */
    IntFunction<RuntimeException> resolveFailure = call -> null;
    private final AtomicInteger resolves = new AtomicInteger();
    /** What source aliases are made of; null for the keyed default. */
    ValueTokenSource aliasTokens;
    /** Run when a subject's pseudonym is derived. */
    Consumer<String> onPseudonym = id -> { };
    List<String> sourceNames = List.of("alpha", "beta");
    List<LlmResponseValidator> validators = new ArrayList<>(List.of(BatchRig::refuseBadRecords));
    BatchSettings batch = BatchSettings.defaults();
    int maxSources = 8;
    int maxRecords = 500;
    int maxResponseBytes = 512 * 1024;
    int maxConcurrency = 4;
    int subjectBudget = 100;
    int scopeTotalBudget = 50_000;
    int unselectedLimit = 8;
    long maxAuditEntryBytes = 4L * 1024 * 1024;
    Duration perSourceTimeout = Duration.ofSeconds(10);
    Clock fanOutClock = clock;
    SourceCircuitBreaker breaker = SourceCircuitBreaker.disabled();
    private SourceFanOut fanOut;
    private DefaultContextOrchestrator orchestrator;

    static BatchRig rig(Consumer<BatchRig> setup) {
        BatchRig rig = new BatchRig();
        setup.accept(rig);
        return rig;
    }

    static BatchRig rig() {
        return rig(r -> { });
    }

    private static ValidationResult refuseBadRecords(tools.jackson.databind.JsonNode response, Set<String> prohibited,
                                                     Set<String> emitted, PrivacyContext context) {
        return response.toString().contains("forbidden-word")
                ? ValidationResult.failed(List.of(new Violation("$", "CUSTOM_RULE", "test")))
                : ValidationResult.ok();
    }

    /** The subject id's prefix says what the scrubbed record holds, or that scrubbing refuses or breaks. */
    private static ScrubResult scrub(Object record) {
        String id = ((Thing) record).id();
        if (id.startsWith("scrubrefused")) {
            throw new PrivacyRefusedException("UNCLASSIFIED_FIELD", "$", "refused");
        }
        if (id.startsWith("broken")) {
            throw new IllegalStateException("secret detail of " + id);
        }
        ObjectNode tree = JsonMapper.builder().build().createObjectNode();
        Set<String> emitted = new java.util.LinkedHashSet<>();
        Map<String, PrivacyAction> dispositions = new LinkedHashMap<>();
        dispositions.put("/value", PrivacyAction.PASS_THROUGH);
        if (id.startsWith("invalid")) {
            tree.put("value", "forbidden-word");
        } else if (id.startsWith("mail")) {
            // A synthetic address: it looks like an email, and only its being emitted lets it leave.
            tree.put("value", "synthetic@example.invalid");
            emitted.add("synthetic@example.invalid");
        } else if (id.startsWith("text-")) {
            // text-<length>-<any>: one value of that length, so a test knows what a scan reads.
            tree.put("value", "x".repeat(Integer.parseInt(id.split("-")[1])));
        } else if (id.startsWith("big")) {
            tree.put("value", "x".repeat(2000));
        } else if (id.startsWith("fat")) {
            tree.put("value", "kept-nowhere-" + id);
            for (int i = 0; i < 200; i++) {
                dispositions.put("/field" + i, PrivacyAction.REDACT);
            }
        } else if (id.startsWith("records")) {
            var array = tree.putArray("items");
            for (int i = 0; i < 20; i++) {
                array.addObject().put("n", i);
            }
        } else {
            tree.put("value", ((Thing) record).value());
        }
        return new ScrubResult(tree, emitted, dispositions);
    }

    DefaultContextOrchestrator orchestrator() {
        if (orchestrator != null) {
            return orchestrator;
        }
        List<DataSourceAdapter<?>> adapters = new ArrayList<>();
        for (String name : sourceNames) {
            adapters.add(new Source(name, id -> {
                journal.add("fetch " + name + " " + id);
                onFetch.accept(name, id);
                if (id.startsWith("nodata")) {
                    return null;
                }
                return new Thing(id, id.startsWith("leaks-") ? "clean" : "ok", person.apply(name, id));
            }));
        }
        FieldMetadataResolver declared = new DefaultFieldMetadataResolver();
        // Every record here is flat, so resolve is the only method the walk needs.
        FieldMetadataResolver resolver = type -> {
            RuntimeException broken = fetches() == 0 ? null : resolveFailure.apply(resolves.incrementAndGet());
            if (broken != null) {
                throw broken;
            }
            return declared.resolve(type);
        };
        StaticSecretKeyProvider keys = StaticSecretKeyProvider.of("development-only-key-not-for-any-real-data");
        ScrubbingEngine scrubber = (record, context) -> scrub(record);
        AuditRecorder recorder = new AuditRecorder(event -> {
            if (auditFails.test(event)) {
                throw new IllegalStateException("sink down at /var/operator/audit.log");
            }
            events.add(event);
        }, clock, "test-1", null, null, AuditChainMode.unkeyed(), maxAuditEntryBytes);
        PrivacyMetrics counting = new PrivacyMetrics() {
            @Override
            public void increment(Metric metric) {
                metrics.computeIfAbsent(metric, m -> new AtomicInteger()).incrementAndGet();
            }

            @Override
            public void increment(Metric metric, String sourceName) {
                increment(metric);
            }

            @Override
            public void record(Metric metric, String sourceName, Duration duration) {
                onLatency.run();
            }
        };
        RequestLimits limits = new RequestLimits(maxSources, maxRecords, maxResponseBytes, perSourceTimeout,
                maxConcurrency, subjectBudget, perSourceTimeout, scopeTotalBudget);
        fanOut = new SourceFanOut(breaker, fanOutClock, SourceFanOutOptions.defaults().withMetrics(counting));
        orchestrator = new DefaultContextOrchestrator(adapters, scrubber, resolver, validators,
                (subjectId, namespace, context) -> {
                    synthetics.incrementAndGet();
                    onPseudonym.accept(subjectId);
                    return "SUBJ-" + subjectId;
                },
                new ParameterFingerprinter(keys), recorder, identities, fanOut, budget, limits,
                new NamespaceCorrelationService(resolver),
                new SourceAliasing(aliasTokens != null ? aliasTokens : new HmacValueTokenSource(keys)),
                counting,
                OrchestrationOptions.defaults().withUnselectedSourceLimit(unselectedLimit).withBatch(batch));
        return orchestrator;
    }

    static PrivacyContext context(String scope) {
        return new PrivacyContext(scope, PrivacyScopeType.CASE, "DEFAULT", "test",
                Instant.parse("2030-01-01T00:00:00Z"), PseudonymisationVersion.HMAC_SHA256_V1);
    }

    static InvestigationContext caller() {
        return new InvestigationContext("investigator-1", "client-1", "CASE-1", Set.of(),
                SourceGrant.of(Set.of("*")));
    }

    static List<ContextRequest> items(String... ids) {
        return Arrays.stream(ids).map(id -> ContextRequest.of("THING", id)).toList();
    }

    BatchResponse run(List<ContextRequest> items) {
        return orchestrator().buildContexts(BatchRequest.of(items), context("S"), caller());
    }

    BatchResponse run(String... ids) {
        return run(items(ids));
    }

    int reads(String subject) {
        return budget.delegate.reads("S", subject);
    }

    int count(Metric metric) {
        AtomicInteger counter = metrics.get(metric);
        return counter == null ? 0 : counter.get();
    }

    long fetches() {
        synchronized (journal) {
            return journal.stream().filter(line -> line.startsWith("fetch ")).count();
        }
    }

    /** Each source's status by real source name is not visible to a caller, so the statuses alone. */
    static List<String> statuses(BatchResponse.ItemResult item) {
        return item.sources().values().stream().map(source -> source.status()).sorted().toList();
    }

    static List<String> outcomes(BatchResponse response) {
        return response.results().stream().map(item -> switch (item.outcome()) {
            case DONE -> "DONE";
            case REFUSED -> "REFUSED " + item.code();
            case DEFERRED -> "DEFERRED " + item.deferredBy();
        }).toList();
    }
}
