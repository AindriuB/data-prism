package io.github.aindriub.dataprism.orchestration;

import io.github.aindriub.dataprism.orchestration.batch.BatchCap;
import io.github.aindriub.dataprism.orchestration.batch.BatchDispatch;
import io.github.aindriub.dataprism.orchestration.batch.BatchRequest;
import io.github.aindriub.dataprism.orchestration.batch.BatchResponse;
import io.github.aindriub.dataprism.orchestration.bulk.BulkFollowRequest;
import io.github.aindriub.dataprism.orchestration.bulk.BulkFollowResponse;
import io.github.aindriub.dataprism.orchestration.bulk.BulkTally;
import io.github.aindriub.dataprism.orchestration.links.CollectionPages;
import io.github.aindriub.dataprism.orchestration.truncation.SourceTruncation;
import io.github.aindriub.dataprism.orchestration.truncation.TruncationMarker;
import java.util.function.ObjIntConsumer;
import java.util.HashSet;
import java.util.Arrays;
import java.util.Collections;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.JsonNodeFactory;
import tools.jackson.databind.node.ObjectNode;
import io.github.aindriub.dataprism.annotations.PrivacyNamespace;
import io.github.aindriub.dataprism.audit.AuditEntry;
import io.github.aindriub.dataprism.audit.AuditEntryTooLargeException;
import io.github.aindriub.dataprism.audit.AuditEvent;
import io.github.aindriub.dataprism.audit.AuditRecorder;
import io.github.aindriub.dataprism.core.spi.RecordView;
import io.github.aindriub.dataprism.core.spi.ChainableView;
import io.github.aindriub.dataprism.core.spi.DataRequest;
import io.github.aindriub.dataprism.core.model.ConsistencyFinding;
import io.github.aindriub.dataprism.core.spi.DataSourceAdapter;
import io.github.aindriub.dataprism.core.spi.EngineReadRecord;
import io.github.aindriub.dataprism.core.spi.EntityCorrelationService;
import io.github.aindriub.dataprism.core.model.FieldMetadata;
import io.github.aindriub.dataprism.core.spi.FieldMetadataResolver;
import io.github.aindriub.dataprism.core.spi.IdentityResolver;
import io.github.aindriub.dataprism.core.model.Capability;
import io.github.aindriub.dataprism.core.model.InvestigationContext;
import io.github.aindriub.dataprism.core.metrics.Metric;
import io.github.aindriub.dataprism.core.model.ModelDescription;
import io.github.aindriub.dataprism.core.model.PrivacyContext;
import io.github.aindriub.dataprism.core.metrics.PrivacyMetrics;
import io.github.aindriub.dataprism.core.refusal.PrivacyRefusedException;
import io.github.aindriub.dataprism.core.refusal.RefusalCodes;
import io.github.aindriub.dataprism.core.refusal.RefusalPaths;
import io.github.aindriub.dataprism.core.spi.PassThroughIdentityResolver;
import io.github.aindriub.dataprism.core.limits.InMemoryScopeBudget;
import io.github.aindriub.dataprism.core.limits.ReadReservation;
import io.github.aindriub.dataprism.core.limits.RequestLimits;
import io.github.aindriub.dataprism.core.limits.ScopeBudget;
import io.github.aindriub.dataprism.core.model.ScrubResult;
import io.github.aindriub.dataprism.core.spi.ScrubbingEngine;
import io.github.aindriub.dataprism.core.spi.SourceCallContext;
import io.github.aindriub.dataprism.core.correlation.ExternalCorrelationId;
import io.github.aindriub.dataprism.core.engine.ComparableValues;
import io.github.aindriub.dataprism.core.engine.SourceTree;
import io.github.aindriub.dataprism.core.engine.SourceValues;
import io.github.aindriub.dataprism.core.spi.SyntheticValueSource;
import io.github.aindriub.dataprism.validation.LlmResponseValidator;
import io.github.aindriub.dataprism.validation.SensitivePatternValidator;
import io.github.aindriub.dataprism.validation.ValidationResult;
import io.github.aindriub.dataprism.validation.Violation;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import io.github.aindriub.dataprism.orchestration.catalog.SourceCatalog;
import io.github.aindriub.dataprism.orchestration.catalog.SourceLabels;
import io.github.aindriub.dataprism.orchestration.catalog.SourceSelection;
import io.github.aindriub.dataprism.orchestration.links.IssuedLink;
import io.github.aindriub.dataprism.orchestration.links.LinkBuilder;
import io.github.aindriub.dataprism.core.link.LinkBinding;
import io.github.aindriub.dataprism.core.link.LinkKeys;
import java.time.Duration;
import io.github.aindriub.dataprism.core.link.LinkReason;
import io.github.aindriub.dataprism.core.link.LinkRelation;
import io.github.aindriub.dataprism.core.spi.KeyNamespace;
import io.github.aindriub.dataprism.core.spi.ResolutionContext;
import io.github.aindriub.dataprism.audit.AuditedEntityTypes;
import io.github.aindriub.dataprism.orchestration.links.LinkFollower;
import io.github.aindriub.dataprism.orchestration.links.ResolverOutcome;

import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.stream.Collectors;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.Semaphore;
import java.util.function.Consumer;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The S0 pipeline, in order and without shortcuts.
 *
 * <p>Fetch, scrub, then validate against what the source actually held and
 * against what sensitive data looks like, then audit, then return. Every
 * validator runs and their violations are pooled, so one refusal does not hide
 * the rest. The validation step is not conditional and there is no path that
 * returns a response after it fails: a refusal is an exception, so there is
 * nothing for a caller to accidentally ignore.
 *
 * <p>Sources are called in parallel on virtual threads, under a bulkhead, a
 * per-source timeout and a circuit breaker. A source that fails or times out is
 * recorded as absent and the answer is built from the rest: failing the whole
 * request because one system is slow would make the platform less available
 * than the systems behind it, and the gap is stated in the response rather
 * than hidden.
 *
 * <p>Every call carries an {@link InvestigationContext}: who is actually asking,
 * never a constant. It decides whether source names are exposed and is what
 * every audit event is attributed to.
 */
public final class DefaultContextOrchestrator implements ContextOrchestrator {

    private static final Logger LOG = LoggerFactory.getLogger(DefaultContextOrchestrator.class);

    private static final String ENTRY_TOO_LARGE = "AUDIT_ENTRY_TOO_LARGE";
    private static final String BATCH_TOOL = "get_entity_contexts";
    private static final String BATCH_DEFERRED = "BATCH_DEFERRED";
    private static final String BULK_TOOL = "follow_bulk";
    private static final String BULK_DEFERRED = "BULK_DEFERRED";
    /** The longest a page link can be, as {@code CollectionPages} sizes a marker with it. */
    private static final int LONGEST_PAGE_LINK = 768;
    /** The start of a path into an assembled array. What follows is payload keys, which may hold a line break. */
    private static final Pattern TREE_INDEX = Pattern.compile("\\$\\[(\\d+)]");

    private final List<DataSourceAdapter<?>> adapters;
    private final int sourceCount;
    private final ScrubbingEngine scrubber;
    private final FieldMetadataResolver resolver;
    private final List<LlmResponseValidator> validators;
    private final SyntheticValueSource synthetics;
    private final ParameterFingerprinter fingerprinter;
    private final AuditRecorder audit;
    private final IdentityResolver identities;
    private final SourceFanOut fanOut;
    private final ScopeBudget budget;
    private final RequestLimits limits;
    private final EntityCorrelationService correlation;
    private final SourceAliasing aliasing;
    private final PrivacyMetrics metrics;
    private final OrchestrationOptions options;
    private final SourceCatalog catalog;
    private final LinkBuilder linkBuilder;
    private final LinkFollower follower;
    /** Null unless links can be both issued and followed: without that nothing is ever cut. */
    private final CollectionPages pages;
    /** The clock of link issuing, which follow shares; the system clock when links are off. */
    private final Clock clock;

    /**
     * The standard pipeline: the supplied comparison check, plus the pattern
     * scan. Pattern detection is not a caller's choice — a value that was never
     * in a classified field is invisible to any check that compares against the
     * source, and a deployment that simply forgot to wire the scan would look
     * exactly like one that is protected.
     */
    public DefaultContextOrchestrator(List<DataSourceAdapter<?>> adapters, ScrubbingEngine scrubber,
                                      FieldMetadataResolver resolver, LlmResponseValidator validator,
                                      SyntheticValueSource synthetics, ParameterFingerprinter fingerprinter,
                                      AuditRecorder audit, SourceAliasing aliasing) {
        this(adapters, scrubber, resolver,
                List.of(Objects.requireNonNull(validator, "validator"), new SensitivePatternValidator()),
                synthetics, fingerprinter, audit, new PassThroughIdentityResolver(),
                new SourceFanOut(SourceCircuitBreaker.disabled(), Clock.systemUTC(), SourceFanOutOptions.defaults()),
                new InMemoryScopeBudget(), RequestLimits.DEFAULT,
                new NamespaceCorrelationService(resolver), aliasing, PrivacyMetrics.none(), OrchestrationOptions.defaults());
    }

    /**
     * The full pipeline, with identity resolution, fan-out and limits supplied.
     *
     * <p>The shorter constructor above assumes every source shares a key and
     * that failures need no breaker, which is true of a single stub and of
     * very little else. A real deployment uses this one.
     *
     * @param options the catalog, visibility, real-names and selection settings; every later optional
     *                collaborator is added there, so this signature does not move again
     */
    public DefaultContextOrchestrator(List<DataSourceAdapter<?>> adapters, ScrubbingEngine scrubber,
                                      FieldMetadataResolver resolver,
                                      List<LlmResponseValidator> validators,
                                      SyntheticValueSource synthetics,
                                      ParameterFingerprinter fingerprinter, AuditRecorder audit,
                                      IdentityResolver identities, SourceFanOut fanOut,
                                      ScopeBudget budget, RequestLimits limits,
                                      EntityCorrelationService correlation,
                                      SourceAliasing aliasing, PrivacyMetrics metrics,
                                      OrchestrationOptions options) {
        this.adapters = List.copyOf(adapters);
        this.sourceCount = this.adapters.size();
        this.scrubber = Objects.requireNonNull(scrubber, "scrubber");
        this.resolver = Objects.requireNonNull(resolver, "resolver");
        this.validators = List.copyOf(validators);
        this.synthetics = Objects.requireNonNull(synthetics, "synthetics");
        this.fingerprinter = Objects.requireNonNull(fingerprinter, "fingerprinter");
        this.audit = Objects.requireNonNull(audit, "audit");
        this.identities = Objects.requireNonNull(identities, "identities");
        this.fanOut = Objects.requireNonNull(fanOut, "fanOut");
        this.budget = Objects.requireNonNull(budget, "budget");
        this.limits = Objects.requireNonNull(limits, "limits");
        this.aliasing = Objects.requireNonNull(aliasing, "aliasing");
        this.correlation = Objects.requireNonNull(correlation, "correlation");
        this.metrics = Objects.requireNonNull(metrics, "metrics");
        this.options = Objects.requireNonNull(options, "options");
        this.catalog = options.catalog().orElseGet(() -> SourceCatalog.build(this.adapters, Map.of()));
        this.linkBuilder = options.links()
                .map(l -> new LinkBuilder(l.codec(), l.maxPerResponse(), l.resolvers(), l.descriptors(), l.clock(),
                        scrubber::chainableView))
                .orElse(null);
        this.clock = options.links().map(OrchestrationOptions.LinkIssuing::clock).orElse(Clock.systemUTC());
        this.follower = options.follow()
                .map(f -> new LinkFollower(f.gate(), f.resolvers(), f.keys(), f.invoker(), f.maxTargets(),
                        f.resolverTimeout()))
                .orElse(null);
        this.pages = options.links().isPresent() && options.follow().isPresent()
                ? new CollectionPages(options.links().get().codec(), options.follow().get().keys(), this.clock)
                : null;
        if (this.validators.isEmpty()) {
            throw new IllegalArgumentException("at least one response validator is required");
        }
    }

    /**
     * How many sources this orchestrator serves, fixed at construction; calls no adapter method. {@code final}
     * on a {@code final} class over a {@code private final} field so that no subclass can under-report the
     * sources the identity-resolver startup guard counts.
     *
     * @since 0.9
     */
    public final int sourceCount() {
        return sourceCount;
    }

    @Override
    public ContextResponse buildContext(ContextRequest request, PrivacyContext context,
                                        InvestigationContext investigationContext) {
        Objects.requireNonNull(investigationContext, "investigationContext");
        if (!request.rejectedArguments().isEmpty()) {
            // Names only: request.rejectedArguments() is Set<String> of argument
            // names, never values, so there is nothing here for a value to leak
            // through even by accident.
            LOG.warn("caller supplied reserved argument name(s), ignored: {}",
                    request.rejectedArguments());
        }

        Read read = newRead(UUID.randomUUID().toString(), context, investigationContext);
        read.subjectToken = subjectToken(request, context);
        read.fingerprint = fingerprint(request, context);

        ContextResponse response;
        try {
            Selection selection = choose(request, context, investigationContext, read);
            Map<String, DataRequest> requests = requestsPerSource(request, selection.selected());
            Shaper shaper = shaperFor(request, context, investigationContext, selection.labels(), read);
            List<SourceFanOut.Fetched> fetched = fetchAll(request, context, selection.selected(), requests);
            response = answer(request, context, investigationContext, selection.labels(), requests, fetched,
                    shaper, read);
        } catch (RuntimeException failure) {
            if (failure instanceof PrivacyRefusedException) {
                metrics.increment(Metric.PRIVACY_FAILCLOSED);
                markRefused(read);
            }
            try {
                audit(request, read, context, investigationContext, denyDecision(failure));
            } catch (DenialAuditFailedException unrecorded) {
                throw unrecorded;
            } catch (RuntimeException auditFailure) {
                // Full detail, which can name the sink's own file path, stays in the server's log;
                // the exception that leaves here carries only its stable code.
                // The refusal's code is safe to log; its message can carry payload and is not.
                LOG.error("audit record failed for a denial with code {}; refusing the call without an "
                        + "audit event", denyCode(failure), auditFailure);
                throw new DenialAuditFailedException(auditFailure);
            }
            // The DENY event is written; hand its id to the caller so a refusal can
            // be joined to it. Still a PrivacyRefusedException, so existing catches hold.
            if (failure instanceof PrivacyRefusedException refused) {
                throw new AuditedRefusalException(refused, read.correlationId);
            }
            throw new AuditedRefusalException(failure, request.entityType(), read.correlationId);
        }

        requireAllowed(audit(request, read, context, investigationContext, "ALLOW"));
        // Everything below is counted after the write: a call refused by it released and withheld nothing.
        countReleased(read);
        return response;
    }

    /** What one read has gathered, so that its audit event can be written whether it answers or is refused. */
    private static final class Read {
        String correlationId;
        String subjectToken = "";
        String fingerprint = "";
        final List<SourceOutcome> sources = new ArrayList<>();
        final Set<String> prohibited = new LinkedHashSet<>();
        // Never logged and never audited: this is every synthetic value the
        // response contains, and it is only ever read by the validators.
        final Set<String> emitted = new LinkedHashSet<>();
        final Map<String, String> dispositions = new LinkedHashMap<>();
        // Every declared pointer any source reported: what a validator's path is
        // checked against before it is allowed into a refusal.
        final Set<String> declared = new LinkedHashSet<>();
        boolean allSourcesRefused;
        boolean selectionRefused;
        int issuedLinks;
        int omittedLinks;
        /** The trees the final check read, so that a batch can check them again as part of its own body. */
        ArrayNode assembled = JsonNodeFactory.instance.arrayNode();
    }

    /** The labels of this call and the sources it asks. */
    private record Selection(SourceLabels labels, List<DataSourceAdapter<?>> selected) {
    }

    private Read newRead(String correlationId, PrivacyContext context, InvestigationContext caller) {
        Read read = new Read();
        read.correlationId = correlationId;
        // The effective label setting, on every event of this call, a denial included (OD-C2 (a)).
        read.dispositions.put(AuditEvent.NAMES_KEY,
                SourceLabels.effectiveKind(options.realNames(), caller, context).name());
        return read;
    }

    private String subjectToken(ContextRequest request, PrivacyContext context) {
        return synthetics.syntheticValue(request.subjectId(), PrivacyNamespace.NONE, context);
    }

    private String fingerprint(ContextRequest request, PrivacyContext context) {
        return fingerprinter.fingerprint(request.entityType() + "/" + request.subjectId(), context);
    }

    private Selection choose(ContextRequest request, PrivacyContext context, InvestigationContext caller, Read read) {
        SourceLabels labels;
        try {
            labels = SourceLabels.forRequest(catalog, options.visibility(), aliasing, options.realNames(),
                    caller, context);
        } catch (SourceLabels.Collision collision) {
            // Both real names go to the audit trail; the client learns only the code.
            read.selectionRefused = true;
            collision.sources().forEach(name -> read.sources.add(
                    new SourceOutcome(name, SourceOutcome.Status.REFUSED, java.time.Duration.ZERO, null)));
            throw collision;
        }
        try {
            return new Selection(labels, select(request, labels));
        } catch (SourceSelection.Refusal refusal) {
            read.selectionRefused = true;
            if (refusal.auditReason() != null) {
                read.dispositions.put("catalog", "REFUSED:" + refusal.auditReason());
            }
            throw refusal;
        }
    }

    /** What is done with what was fetched: scrub, validate, correlate, assemble, check and measure. */
    private ContextResponse answer(ContextRequest request, PrivacyContext context, InvestigationContext caller,
                                   SourceLabels labels, Map<String, DataRequest> requests,
                                   List<SourceFanOut.Fetched> fetchedAll, Shaper shaper, Read read) {
        FetchOutcome fetched = scrubAndValidate(fetchedAll, requests, context, labels, read.sources,
                read.prohibited, read.dispositions, shaper);
        Map<String, ObjectNode> trees = fetched.trees();
        List<EntityCorrelationService.SourceRecord> raw = fetched.raw();
        Set<String> prohibited = read.prohibited;
        Set<String> emitted = read.emitted;
        emitted.addAll(fetched.emitted());
        read.declared.addAll(fetched.declared());

        // Before scrubbing, and it has to be: the pseudonym is keyed on the
        // subject, so once these records are scrubbed every source's version
        // of a name is the same string and there is nothing left to compare.
        // Only sources that were not refused: a refused source leaves no trace.
        List<ConsistencyFinding> findings = correlation.correlate(fetched.raw(), context);
        if (!request.includeAgreementFindings()) {
            // get_entity_context's response must not change: agreement
            // findings are for the comparison path only, asked for on the
            // request rather than inferred, so this filter is the one place
            // that decides and every caller of buildContext shares it.
            findings = findings.stream()
                    .filter(f -> f.kind() != ConsistencyFinding.Kind.CONSISTENT)
                    .toList();
        }

        if (trees.isEmpty()) {
            // Nothing left to return. A source that was refused takes the call with it,
            // with its code; the scrub code first, as when scrubbing was the only
            // stage that could refuse.
            if (!fetched.scrubRefusals().isEmpty()) {
                read.allSourcesRefused = true;
                throw fetched.scrubRefusals().get(0);
            }
            if (!fetched.validationRefusals().isEmpty()) {
                read.allSourcesRefused = true;
                throw fetched.validationRefusals().get(0);
            }
            if (!fetched.capRefusals().isEmpty()) {
                read.allSourcesRefused = true;
                throw fetched.capRefusals().get(0);
            }
            if (!fetched.preSendRefusals().isEmpty()) {
                read.allSourcesRefused = true;
                throw fetched.preSendRefusals().get(0);
            }
            throw new PrivacyRefusedException("NO_SOURCE_DATA", request.entityType(),
                    "no source returned a record for this subject");
        }

        // The final check, over everything that is about to leave, as ONE tree: an array of
        // the returned sources' trees in the response's own key order. A validator that refuses a
        // combination across sources sees it, and no source name or alias is a key it can see or
        // report in a path. The union of every returned source's emitted values applies.
        LinkBuilder.Result linkResult = issueLinks(request, context, caller, labels, trees,
                raw, fetched.shaped(), prohibited, emitted);
        // Only tokens the builder sealed are exempt from the key-shape scan; a token-shaped string
        // that came from a source record is not in this set and still fails.
        emitted.addAll(linkResult.tokens());
        fetched.shaped().values().forEach(shaped -> emitted.addAll(shaped.tokens()));
        // A marker's next is a sealed link too.
        read.issuedLinks = linkResult.issued()
                + fetched.shaped().values().stream().mapToInt(shaped -> shaped.markers().size()).sum();
        read.omittedLinks = linkResult.omitted();
        ArrayNode assembled = read.assembled;
        trees.entrySet().stream()
                .sorted(Map.Entry.comparingByKey(java.util.Comparator.comparing(
                        labels::labelOf)))
                .forEach(entry -> assembled.add(entry.getValue()));
        // The links are scanned too, after the trees so that no tree's index moves.
        linkResult.bySource().entrySet().stream()
                .sorted(Map.Entry.comparingByKey())
                .forEach(entry -> {
                    if (!entry.getValue().links().isEmpty()) {
                        assembled.add(linkNode(entry.getValue().links()));
                    }
                });
        fetched.shaped().entrySet().stream()
                .filter(entry -> !entry.getValue().markers().isEmpty())
                .sorted(Map.Entry.comparingByKey())
                .forEach(entry -> assembled.add(markerNode(entry.getValue().markers())));
        requireValid(assembled, prohibited, emitted, read.declared, context);
        ContextResponse response = withMarkers(ContextResponse.of(request.entityType(), read.subjectToken,
                read.sources, findings, trees, fieldsByNamespace(raw), labels, read.correlationId,
                linkResult.bySource()), fetched.shaped(), labels);
        if (ResponseSize.records(response) > limits.maxRecords()) {
            throw new PrivacyRefusedException("TOO_MANY_RECORDS", "$",
                    "response exceeds configured record limit " + limits.maxRecords());
        }
        if (ResponseSize.bytes(response, request.includeAgreementFindings()) > limits.maxResponseBytes()) {
            throw new PrivacyRefusedException("RESPONSE_TOO_LARGE", "$",
                    "response exceeds configured byte limit " + limits.maxResponseBytes());
        }
        return response;
    }

    /**
     * Refusal paths are built from payload keys, so none is ever recorded. Not when every source was refused:
     * each already has its own key and code.
     */
    private static void markRefused(Read read) {
        if (!read.allSourcesRefused && !read.selectionRefused) {
            read.dispositions.put("merged:<refused>", "REFUSED");
        }
    }

    /** The counts of a response that leaves: what was withheld from it, and the links it carries. */
    private void countReleased(Read read) {
        // A withheld source leaves no other trace on a dashboard when the call goes on to succeed.
        // failclosed counts refused calls only; this counts each source withheld from a returned response.
        read.sources.stream().filter(o -> o.status() == SourceOutcome.Status.REFUSED)
                .forEach(o -> metrics.increment(Metric.PRIVACY_SOURCE_WITHHELD));
        // Counted once the response is certain to leave: a refused call issued nothing.
        for (int i = 0; i < read.issuedLinks; i++) {
            metrics.increment(Metric.LINKS_ISSUED);
        }
        for (int i = 0; i < read.omittedLinks; i++) {
            metrics.increment(Metric.LINKS_OMITTED);
        }
    }

    private AuditEntry audit(ContextRequest request, Read read, PrivacyContext context,
                             InvestigationContext caller, String decision) {
        return audit(request.toolName(), request.auditedEntityType(), request.rejectedArguments(), request.approvalId(),
                request.approverId(), request.externalCorrelationId(), read.subjectToken, read.fingerprint, context,
                caller, decision, read.sources, read.correlationId, read.dispositions);
    }

    // ---- batch ----

    /**
     * One item of a batch: a whole single call, its three steps taken apart.
     *
     * <p>Invariants: a plan is executed or abandoned, so a breaker trial never stays held; a reservation is
     * settled once, by the fetch that used it or by {@link #giveBack}. An outcome moves one way only, and which
     * value is final when is:
     * <ul>
     * <li>{@code DEFERRED} by the deadline: at dispatch, and it never changes.</li>
     * <li>{@code REFUSED}: at preparation, fetch or evaluation; the cap or the final scan may still defer it.</li>
     * <li>{@code DONE}: not final until the final scan has passed. The cap or the scan may defer it, the scan
     *     may refuse it, and its audit event, if too large, refuses it.</li>
     * <li>After the final scan only that last step remains, and it only refuses, which makes the body
     *     smaller.</li>
     * </ul>
     * {@code DEFERRED} is a suffix: dispatch stops at the first item it does not start, and a cut of the cap or
     * of the scan takes every later item. The events, the summary and the metrics are all read from the outcomes
     * after the last change.
     *
     * <p>Raw values: what every record of every item holds is collected, all of it, before any item is
     * evaluated, so no refusal or failure of one item can leave a value out of the final scan. If that cannot
     * be done, a fetch that broke after reading included, the whole call is refused: after every item is
     * evaluated, so that its event has a single call's fields, and before the cap and the final scan. An item
     * refused before or during its evaluation keeps that code in its event, every other started one, a lost
     * one included, has the call's decision, and no item outcome is counted.
     */
    private final class Item implements BatchDispatch.Item, BatchCap.Entry {
        final int index;
        final ContextRequest request;
        final Read read;
        final PrivacyContext context;
        final InvestigationContext caller;
        Selection selection;
        Map<String, DataRequest> requests = Map.of();
        SourceFanOut.Plan plan;
        ReadReservation reservation;
        /** The plan and reservation are the fetch's to end once it has begun. */
        boolean fetchBegun;
        List<SourceFanOut.Fetched> fetched;
        RuntimeException failure;
        /** A fetch that broke: what its sources had read is gone, raw values included. */
        RuntimeException lost;
        ContextResponse response;
        boolean started;
        boolean cappedOff;

        Item(int index, ContextRequest request, Read read, PrivacyContext context, InvestigationContext caller) {
            this.index = index;
            this.request = request;
            this.read = read;
            this.context = context;
            this.caller = caller;
        }

        /** Selection and reservation, before any source of the batch is called. */
        void prepare() {
            try {
                selection = choose(request, context, caller, read);
                requests = requestsPerSource(request, selection.selected());
                plan = fanOut.plan(selection.selected(), requests, limits);
                reservation = reserveFor(plan, context, request.subjectId(), request.entityType());
            } catch (RuntimeException refused) {
                refuse(refused);
                // A refused reservation has already abandoned its plan.
                plan = null;
            }
        }

        @Override
        public boolean reads() {
            return failure == null && !plan.callable().isEmpty();
        }

        @Override
        public void start() {
            started = true;
            try {
                read.subjectToken = subjectToken(request, context);
                read.fingerprint = fingerprint(request, context);
            } catch (RuntimeException broken) {
                giveBack();
                refuse(broken);
            }
        }

        @Override
        public void fetch(Instant deadline, Semaphore permits, Runnable queued) {
            if (failure != null) {
                return;
            }
            Duration window = Duration.between(fanOut.now(), deadline);
            if (limits.requestTimeout().compareTo(window) < 0) {
                window = limits.requestTimeout();
            }
            fetchBegun = true;
            try {
                fetched = executePlanned(plan, reservation, window, permits, queued,
                        DefaultContextOrchestrator.this::settle);
            } catch (RuntimeException broken) {
                lost = broken;
            }
        }

        /**
         * Collects every raw value of every record this item read. Returns the first failure, which refuses
         * the call, or null if nothing is missing.
         */
        RuntimeException collectRawValues() {
            RuntimeException first = lost;
            if (fetched != null) {
                for (SourceFanOut.Fetched source : fetched) {
                    try {
                        if (source.record() != null) {
                            read.prohibited.addAll(
                                    prohibitedBy(source.outcome().sourceName(), source.record()));
                        }
                    } catch (RuntimeException broken) {
                        first = first == null ? broken : first;
                    }
                }
            }
            return first;
        }

        /** Gives back what an item that reads nothing holds: its breaker trial and its reserved reads. */
        void giveBack() {
            if (plan != null && !fetchBegun) {
                fanOut.abandon(plan);
                settle(reservation, plan.callable().size());
                plan = null;
            }
        }

        /** Scrubs, validates and assembles what a started item fetched. */
        void evaluate() {
            if (failure != null || lost != null) {
                return;
            }
            try {
                if (!fetchBegun) {
                    // No source to call: the fan-out only reports why.
                    fetchBegun = true;
                    fetched = executePlanned(plan, reservation, limits.requestTimeout(), null, () -> { },
                            DefaultContextOrchestrator.this::settle);
                }
                Shaper shaper = shaperFor(request, context, caller, selection.labels(), read);
                response = answer(request, context, caller, selection.labels(), requests, fetched, shaper, read);
            } catch (RuntimeException refused) {
                refuse(refused);
            }
        }

        void refuse(RuntimeException refused) {
            failure = refused;
            response = null;
            if (refused instanceof PrivacyRefusedException) {
                markRefused(read);
            }
        }

        boolean deferred() {
            return !started || cappedOff;
        }

        @Override
        public BatchResponse.Outcome outcome() {
            return deferred() ? BatchResponse.Outcome.DEFERRED
                    : failure != null ? BatchResponse.Outcome.REFUSED : BatchResponse.Outcome.DONE;
        }

        BatchResponse.ItemResult result() {
            return switch (outcome()) {
                case DONE -> BatchResponse.ItemResult.done(index, response.entityType(), response.subject(),
                        response.sources(), response.findings());
                case REFUSED -> BatchResponse.ItemResult.refused(index, denyCode(failure));
                case DEFERRED -> BatchResponse.ItemResult.deferred(index, deferredBy());
            };
        }

        private BatchResponse.DeferredBy deferredBy() {
            return started ? BatchResponse.DeferredBy.RESPONSE_CAP : BatchResponse.DeferredBy.DEADLINE;
        }

        @Override
        public long bytes() {
            if (deferred()) {
                return deferredBytes();
            }
            if (failure != null) {
                return ResponseSize.tree(entry(BatchResponse.Outcome.REFUSED).put("code", denyCode(failure)));
            }
            // The single call's body and this entry's two members, as one object.
            return ResponseSize.add(ResponseSize.bytes(response, false),
                    ResponseSize.tree(entry(BatchResponse.Outcome.DONE)) - 1);
        }

        @Override
        public long deferredBytes() {
            return ResponseSize.tree(entry(BatchResponse.Outcome.DEFERRED).put("deferredBy", deferredBy().name()));
        }

        private ObjectNode entry(BatchResponse.Outcome as) {
            ObjectNode node = JsonNodeFactory.instance.objectNode();
            node.put("index", index);
            node.put("outcome", as.name());
            return node;
        }

        @Override
        public void refuseTooLarge() {
            refuse(new PrivacyRefusedException("RESPONSE_TOO_LARGE", "$",
                    "response exceeds the batch response limit"));
        }
    }

    @Override
    public BatchResponse buildContexts(BatchRequest request, PrivacyContext context,
                                       InvestigationContext investigationContext) {
        Objects.requireNonNull(request, "request");
        Objects.requireNonNull(context, "context");
        Objects.requireNonNull(investigationContext, "investigationContext");
        Set<String> rejected = new LinkedHashSet<>(request.rejectedArguments());
        request.items().forEach(item -> rejected.addAll(item.rejectedArguments()));
        if (!rejected.isEmpty()) {
            LOG.warn("caller supplied reserved argument name(s), ignored: {}", rejected);
        }
        Read envelope = newRead(UUID.randomUUID().toString(), context, investigationContext);
        envelope.fingerprint = fingerprinter.fingerprint(BATCH_TOOL, context);

        // Before anything is resolved, reserved, called or derived.
        int batchSize = options.batch().sizeFor(context.scopeId());
        if (request.items().size() > batchSize) {
            throw refuseBatch(request, rejected, envelope, context, investigationContext, List.of(),
                    new PrivacyRefusedException("BATCH_TOO_LARGE", "items",
                            "a batch in this scope has at most " + batchSize + " items"));
        }

        List<Item> items = new ArrayList<>();
        for (ContextRequest asked : request.items()) {
            ContextRequest item = new ContextRequest(asked.entityType(), asked.subjectId(), asked.rejectedArguments(),
                    BATCH_TOOL, false, request.approvalId(), request.approverId(), request.externalCorrelationId(),
                    asked.auditedEntityType(), asked.targetSources());
            items.add(new Item(items.size(), item, newRead(envelope.correlationId, context, investigationContext),
                    context, investigationContext));
        }

        BatchResponse.Limits batchLimits = new BatchResponse.Limits(batchSize);
        RuntimeException uncollected = null;
        try {
            try {
                items.forEach(Item::prepare);
                new BatchDispatch(fanOut::now, options.batch().deadline(), limits.maxConcurrency()).run(items);
            } finally {
                // Every item that was not fetched: not started, refused after its plan, or nothing to call.
                items.stream().filter(item -> !item.started).forEach(Item::giveBack);
            }
            // All of them before any item is decided: see Item.
            for (Item item : items) {
                if (item.started) {
                    RuntimeException broken = item.collectRawValues();
                    uncollected = uncollected == null ? broken : uncollected;
                }
            }
            items.stream().filter(item -> item.started).forEach(Item::evaluate);
            if (uncollected != null) {
                throw uncollected;
            }
            applyCap(items, envelope.correlationId, batchLimits);
            scanBatch(items, context);
        } catch (RuntimeException failure) {
            throw refuseBatch(request, rejected, envelope, context, investigationContext, items, failure);
        } finally {
            items.forEach(Item::giveBack);
        }

        // Outcomes are final only here: an event that does not fit withholds its item.
        for (Item item : items) {
            String decision = item.deferred() ? "DENY:" + BATCH_DEFERRED
                    : item.failure != null ? denyDecision(item.failure) : "ALLOW";
            AuditEntry recorded = writeBatchEvent(item.request, item, decision);
            if ("ALLOW".equals(decision) && !"ALLOW".equals(recorded.policyDecision())) {
                item.refuse(new PrivacyRefusedException(ENTRY_TOO_LARGE, "$",
                        "the audit entry for this item is too large; it is withheld"));
            }
        }
        requireAllowed(writeEnvelope(request, rejected, envelope, context, investigationContext, "ALLOW"));

        items.forEach(this::countItem);
        List<BatchResponse.ItemResult> results = items.stream().map(Item::result).toList();
        return new BatchResponse(envelope.correlationId, batchLimits, summary(results), results);
    }

    private static BatchResponse.Summary summary(List<BatchResponse.ItemResult> results) {
        int done = (int) results.stream().filter(r -> r.outcome() == BatchResponse.Outcome.DONE).count();
        int refused = (int) results.stream().filter(r -> r.outcome() == BatchResponse.Outcome.REFUSED).count();
        return new BatchResponse.Summary(done, refused, results.size() - done - refused);
    }

    private void countItem(Item item) {
        switch (item.outcome()) {
            case DONE -> {
                metrics.increment(Metric.BATCH_ITEMS_DONE);
                countReleased(item.read);
            }
            case REFUSED -> {
                metrics.increment(Metric.BATCH_ITEMS_REFUSED);
                if (item.failure instanceof PrivacyRefusedException) {
                    metrics.increment(Metric.PRIVACY_FAILCLOSED);
                }
            }
            case DEFERRED -> metrics.increment(Metric.BATCH_ITEMS_DEFERRED);
        }
    }

    /** Defers, from the first item that would take the whole body over the cap, everything that follows. */
    private void applyCap(List<Item> items, String correlationId, BatchResponse.Limits batchLimits) {
        long cap = options.batch().maxResponseBytes().isPresent()
                ? options.batch().maxResponseBytes().getAsInt() : limits.maxResponseBytes();
        BatchCap.Envelope around = summary -> {
            ObjectNode body = JsonNodeFactory.instance.objectNode();
            body.put("correlationId", correlationId);
            body.putObject("limits").put("batchSize", batchLimits.batchSize());
            body.putObject("summary").put("done", summary.done()).put("refused", summary.refused())
                    .put("deferred", summary.deferred());
            body.putArray("results");
            return ResponseSize.tree(body);
        };
        int cut = BatchCap.cut(items, around, cap).orElseThrow(() -> new PrivacyRefusedException(
                "RESPONSE_TOO_LARGE", "$", "response exceeds the batch response limit " + cap));
        cutFrom(items, cut);
    }

    /** Defers the item at {@code from} and every later one. One never started stays deferred by the deadline. */
    private static void cutFrom(List<Item> items, int from) {
        items.subList(from, items.size()).forEach(item -> item.cappedOff = true);
    }

    /**
     * The final scan: the validators once more, over the trees of every item that is still {@code DONE}, as one
     * flat array in the single call's shape. It returns only when one complete run without a violation covered
     * them all. Otherwise the first of these applies, and the run is repeated:
     * <ol>
     * <li>a violation of no single item, other than an incomplete scan, refuses the call;</li>
     * <li>a violation in an item refuses that item;</li>
     * <li>an incomplete scan of two or more items defers the last of them and every item after it;</li>
     * <li>an incomplete scan of one item refuses it.</li>
     * </ol>
     * Each repeat has at least one item fewer, so there are at most one more runs than items, and the items that
     * stay are the longest prefix that is scanned completely. A cut here keeps the body within the cap: the cap
     * was checked for every prefix with the later items deferred, and a refusal only makes an entry smaller.
     * The raw values of every item that was read are prohibited in every run.
     */
    private void scanBatch(List<Item> items, PrivacyContext context) {
        Set<String> prohibited = new LinkedHashSet<>();
        Set<String> emitted = new LinkedHashSet<>();
        items.forEach(item -> {
            prohibited.addAll(item.read.prohibited);
            emitted.addAll(item.read.emitted);
        });
        while (true) {
            ArrayNode body = JsonNodeFactory.instance.arrayNode();
            List<Item> owners = new ArrayList<>();
            for (Item item : items) {
                if (item.outcome() == BatchResponse.Outcome.DONE) {
                    item.read.assembled.forEach(tree -> {
                        body.add(tree);
                        owners.add(item);
                    });
                }
            }
            if (owners.isEmpty()) {
                return;
            }
            List<Violation> violations = new ArrayList<>();
            for (LlmResponseValidator validator : validators) {
                violations.addAll(validator.validate(body, prohibited, emitted, context).violations());
            }
            if (violations.isEmpty()) {
                return;
            }
            List<Violation> found = violations.stream().filter(v -> !incompleteScan(v)).toList();
            if (found.isEmpty()) {
                Item last = owners.get(owners.size() - 1);
                if (owners.get(0) != last) {
                    cutFrom(items, last.index);
                } else {
                    violations.forEach(v -> metrics.increment(Metric.PRIVACY_VALIDATION_FAILURES));
                    last.refuseTooLarge();
                }
                continue;
            }
            Map<Item, Violation> refused = new LinkedHashMap<>();
            for (Violation violation : found) {
                Matcher index = TREE_INDEX.matcher(violation.path() == null ? "" : violation.path());
                if (!index.lookingAt() || index.group(1).length() > 9
                        || Integer.parseInt(index.group(1)) >= owners.size()) {
                    violations.forEach(v -> metrics.increment(Metric.PRIVACY_VALIDATION_FAILURES));
                    throw new PrivacyRefusedException("VALIDATION_FAILED", "$",
                            "a violation of the whole batch, " + violation.code() + "; response withheld");
                }
                refused.putIfAbsent(owners.get(Integer.parseInt(index.group(1))), violation);
            }
            found.forEach(v -> metrics.increment(Metric.PRIVACY_VALIDATION_FAILURES));
            refused.forEach((item, violation) -> item.refuse(new PrivacyRefusedException("VALIDATION_FAILED", "$",
                    "violation " + violation.code() + " by " + violation.detectionMethod() + "; item withheld")));
        }
    }

    /** The validators' report that they stopped before the end, which names no item. */
    private static boolean incompleteScan(Violation violation) {
        return SensitivePatternValidator.SCAN_INCOMPLETE.equals(violation.code()) && "$".equals(violation.path());
    }

    /**
     * A refusal of the whole call: what was read is audited item by item, each as denied, then the envelope.
     * Returns what to throw.
     */
    private RuntimeException refuseBatch(BatchRequest request, Set<String> rejected, Read envelope,
                                         PrivacyContext context, InvestigationContext caller, List<Item> items,
                                         RuntimeException failure) {
        return refuseWhole(BATCH_TOOL, failure, envelope.correlationId, decision -> {
            for (Item item : items) {
                writeBatchEvent(item.request, item,
                        item.deferred() ? "DENY:" + BATCH_DEFERRED
                                : item.failure != null ? denyDecision(item.failure) : decision);
            }
            writeEnvelope(request, rejected, envelope, context, caller, decision);
        });
    }

    /** A many-item call refused whole: {@code events} writes every event under the call's decision. */
    private RuntimeException refuseWhole(String tool, RuntimeException failure, String correlationId,
                                         Consumer<String> events) {
        if (failure instanceof PrivacyRefusedException) {
            metrics.increment(Metric.PRIVACY_FAILCLOSED);
        }
        events.accept(denyDecision(failure));
        if (failure instanceof PrivacyRefusedException refused) {
            return new AuditedRefusalException(refused, correlationId);
        }
        return new AuditedRefusalException(failure, tool, correlationId);
    }

    /**
     * An item's event. An item never started has no subject and no sources (OD-341-1): nothing was read, and no
     * pseudonym was derived.
     */
    private AuditEntry writeBatchEvent(ContextRequest request, Item item, String decision) {
        try {
            Read read = item.read;
            if (!item.started) {
                read = newRead(item.read.correlationId, item.context, item.caller);
                read.fingerprint = fingerprint(request, item.context);
            }
            return audit(request, read, item.context, item.caller, decision);
        } catch (RuntimeException failure) {
            throw unwritten(failure);
        }
    }

    private AuditEntry writeEnvelope(BatchRequest request, Set<String> rejected, Read envelope,
                                     PrivacyContext context, InvestigationContext caller, String decision) {
        return writeEnvelope(BATCH_TOOL, rejected, request.approvalId(), request.approverId(),
                request.externalCorrelationId(), envelope, context, caller, decision);
    }

    /** The one event of a many-item call as a whole: no subject and no sources. */
    private AuditEntry writeEnvelope(String tool, Set<String> rejected, String approvalId, String approverId,
                                     Optional<ExternalCorrelationId> externalId, Read envelope,
                                     PrivacyContext context, InvestigationContext caller, String decision) {
        try {
            return audit(tool, AuditedEntityTypes.UNREGISTERED, rejected, approvalId, approverId, externalId, "",
                    envelope.fingerprint, context, caller, decision, List.of(), envelope.correlationId,
                    envelope.dispositions);
        } catch (RuntimeException failure) {
            throw unwritten(failure);
        }
    }

    /** An event of a many-item call that could not be written: the call is refused and nothing is returned. */
    private static DenialAuditFailedException unwritten(RuntimeException failure) {
        if (failure instanceof DenialAuditFailedException already) {
            return already;
        }
        LOG.error("an audit event of a many-item call could not be written; refusing the call", failure);
        return new DenialAuditFailedException(failure);
    }

    /**
     * The final check over everything that is about to leave, as one tree. Every validator runs; a violation
     * refuses, named by classification and path and never by value. The validators walk the trees, which can
     * hold payload keys the model never declared, so the path is checked against what was declared.
     */
    private void requireValid(ArrayNode assembled, Set<String> prohibited, Set<String> emitted,
                              Set<String> declared, PrivacyContext context) {
        List<Violation> violations = new ArrayList<>();
        for (LlmResponseValidator validator : validators) {
            violations.addAll(validator.validate(assembled, prohibited, emitted, context).violations());
        }
        if (!violations.isEmpty()) {
            violations.forEach(v -> metrics.increment(Metric.PRIVACY_VALIDATION_FAILURES));
            throw new PrivacyRefusedException("VALIDATION_FAILED",
                    RefusalPaths.redact(withoutSourceIndex(violations.get(0).path()), declared),
                    violations.size() + " violation(s), first " + violations.get(0).code()
                            + " by " + violations.get(0).detectionMethod() + "; response withheld");
        }
    }

    /**
     * Issues the sealed links of the sources that answered, or nothing: links off, a comparison (which carries
     * no links), no answered source, or any failure. Reads declarations and the raw records only; calls no
     * resolver and no adapter.
     */
    private LinkBuilder.Result issueLinks(ContextRequest request, PrivacyContext context,
                                          InvestigationContext caller, SourceLabels labels,
                                          Map<String, ObjectNode> trees,
                                          List<EntityCorrelationService.SourceRecord> raw,
                                          Map<String, CollectionPages.Shaped> shaped,
                                          Set<String> prohibited, Set<String> emitted) {
        if (linkBuilder == null || request.includeAgreementFindings()) {
            return LinkBuilder.Result.NONE;
        }
        try {
            Map<String, Object> recordByLabel = new LinkedHashMap<>();
            raw.forEach(source -> recordByLabel.put(source.sourceName(), source.record()));
            List<LinkBuilder.Origin> origins = new ArrayList<>();
            for (String name : trees.keySet()) {
                String label = labels.labelOf(name);
                Object record = recordByLabel.get(label);
                if (record != null) {
                    origins.add(new LinkBuilder.Origin(name, label, record, shaped.get(name).kept()));
                }
            }
            return buildLinks(origins, labels, context, caller, prohibited, emitted);
        } catch (RuntimeException failure) {
            // Fail closed to no links. The class only: the message could name a value.
            LOG.warn("links not issued: {}", failure.getClass().getSimpleName());
            return LinkBuilder.Result.NONE;
        }
    }

    /** Builds the links of the given answered origins, or none when the scope has no known end. */
    private LinkBuilder.Result buildLinks(List<LinkBuilder.Origin> origins, SourceLabels labels,
                                          PrivacyContext context, InvestigationContext caller,
                                          Set<String> prohibited, Set<String> emitted) {
        Instant scopeExpiry = context.expiresAt();
        if (linkBuilder == null || scopeExpiry == null) {
            return LinkBuilder.Result.NONE; // fail closed: a link with no known end is not issued
        }
        // The scope's end already includes the token's (ScopeResolver), so it binds both.
        LinkBinding binding = new LinkBinding(context.scopeId(), caller.principalId(), scopeExpiry, scopeExpiry);
        return linkBuilder.build(origins, labels, binding, name -> nameIsSafe(name, prohibited, emitted, context));
    }

    /** Whether a declared field name may appear in output: every validator accepts it as a lone string. */
    private boolean nameIsSafe(String name, Set<String> prohibited, Set<String> emitted, PrivacyContext context) {
        ObjectNode probe = JsonNodeFactory.instance.objectNode().put("field", name);
        for (LlmResponseValidator validator : validators) {
            if (!validator.validate(probe, prohibited, emitted, context).violations().isEmpty()) {
                return false;
            }
        }
        return true;
    }

    private static ObjectNode linkNode(List<IssuedLink> links) {
        ArrayNode array = JsonNodeFactory.instance.arrayNode();
        for (IssuedLink link : links) {
            ObjectNode node = array.addObject();
            node.put("rel", link.rel());
            node.put("target", link.target());
            node.put("field", link.field());
            node.put("namespace", link.namespace());
            if (link.toNamespace() != null) {
                node.put("toNamespace", link.toNamespace());
            }
            node.put("link", link.link());
            node.put("expiresAt", link.expiresAt());
        }
        ObjectNode holder = JsonNodeFactory.instance.objectNode();
        holder.set("_links", array);
        return holder;
    }

    /** The markers' strings for the final check; their counts are this class's own and hold no source value. */
    private static ObjectNode markerNode(List<TruncationMarker> markers) {
        ObjectNode holder = JsonNodeFactory.instance.objectNode();
        ArrayNode array = holder.putArray("_truncated");
        for (TruncationMarker marker : markers) {
            ObjectNode node = array.addObject();
            node.put("path", marker.path());
            node.put("reason", marker.reason().name());
            ObjectNode next = node.putObject("next");
            next.put("rel", marker.next().rel());
            next.put("target", marker.next().target());
            next.put("field", marker.next().field());
            next.put("link", marker.next().link());
            next.put("expiresAt", marker.next().expiresAt());
        }
        return holder;
    }

    private static ContextResponse withMarkers(ContextResponse response,
                                               Map<String, CollectionPages.Shaped> shaped, SourceLabels labels) {
        Map<String, SourceResult> results = new LinkedHashMap<>(response.sources());
        shaped.forEach((name, source) -> {
            if (!source.markers().isEmpty()) {
                results.computeIfPresent(labels.labelOf(name), (label, result) -> new SourceResult(result.status(),
                        result.entity(), result.links(), result.linksOmitted(), List.of(), null, source.markers(),
                        null));
            }
        });
        return new ContextResponse(response.entityType(), response.subject(), results, response.findings(),
                response.fieldsByNamespace(), response.correlationId());
    }

    /** The per-source caps, with the rule for which array paths this record may show. */
    private CollectionPages.Caps caps(ScrubResult result, Set<String> prohibited, PrivacyContext context) {
        Set<String> declared = result.dispositions().keySet();
        return new CollectionPages.Caps(limits.maxRecordsPerSource(), limits.maxSourceResponseBytes(), path -> {
            String dotted = "$." + path;
            if (!RefusalPaths.redact(dotted, declared).equals(dotted.replaceAll("\\[\\d+]", "[*]"))) {
                return false;
            }
            for (String segment : path.split("\\.")) {
                if (!nameIsSafe(segment.replaceAll("\\[\\d+]", ""), prohibited, result.emitted(), context)) {
                    return false;
                }
            }
            return true;
        });
    }

    /** The raw tree a record's chainable fields are declared against, as the link builder reads it. */
    private JsonNode rawTree(String sourceName, Object record) {
        return scrubber.chainableView(sourceName, record).map(ChainableView::tree)
                .orElseGet(() -> SourceTree.of(record));
    }

    private LinkBinding pageBinding(PrivacyContext context, InvestigationContext caller) {
        Instant end = context.expiresAt();
        return end == null ? null : new LinkBinding(context.scopeId(), caller.principalId(), end, end);
    }

    /**
     * A final-pass path starts with the index of the source's tree in the assembled array
     * ({@code $[1].name}). The index says which source, and says nothing a reader needs, so it is
     * dropped before the path is checked against the declared fields: {@code $.name}.
     */
    private static String withoutSourceIndex(String path) {
        return path != null && path.matches("\\$\\[\\d+\\].*") ? "$" + path.substring(path.indexOf(']') + 1) : path;
    }

    /**
     * For each source key, the serialised field name(s) each namespace appears under at the root:
     * namespaced, non-identifier root fields that belong to that record's own subject, read from the same
     * raw records {@code correlate} reads. Names only, so {@code compare_entity_sources} can find the node a
     * namespace-compared finding is about without ever reading a raw value itself.
     */
    private Map<String, Map<PrivacyNamespace, List<String>>> fieldsByNamespace(
            List<EntityCorrelationService.SourceRecord> raw) {
        Map<String, Map<PrivacyNamespace, List<String>>> out = new LinkedHashMap<>();
        for (EntityCorrelationService.SourceRecord source : raw) {
            Optional<RecordView> view = source.view();
            List<FieldMetadata> fields = ComparableValues.ownRootFields(
                    () -> view.map(RecordView::tree).orElseGet(() -> SourceTree.of(source.record())),
                    view.<Class<?>>map(RecordView::type).orElseGet(() -> source.record().getClass()),
                    view.map(RecordView::resolver).orElse(resolver),
                    view.flatMap(RecordView::subject),
                    source.requestedId());
            for (FieldMetadata field : fields) {
                if (field.namespace() == PrivacyNamespace.NONE || field.identifier()) {
                    continue;
                }
                List<String> names = out.computeIfAbsent(source.sourceName(), key -> new LinkedHashMap<>())
                        .computeIfAbsent(field.namespace(), namespace -> new ArrayList<>());
                if (!names.contains(field.fieldName())) {
                    names.add(field.fieldName());
                }
            }
        }
        return out;
    }

    /**
     * The audited decision for a failed call: {@code DENY:<code>}, the form
     * the re-identification service writes. A code that is not a plain token
     * is never copied into the operator-facing audit file.
     */
    private static String denyDecision(RuntimeException failure) {
        return "DENY:" + denyCode(failure);
    }

    private static String denyCode(RuntimeException failure) {
        if (failure instanceof PrivacyRefusedException refused) {
            return RefusalCodes.sanitise(refused.code());
        }
        return AuditedRefusalException.REQUEST_FAILED;
    }

    /**
     * What {@link #scrubAndValidate} produces: the raw records {@code correlate} needs,
     * the scrubbed tree of every source that was not refused, and what was refused.
     */
    private record FetchOutcome(List<EntityCorrelationService.SourceRecord> raw, Map<String, ObjectNode> trees,
                                Set<String> emitted, Set<String> declared,
                                List<PrivacyRefusedException> scrubRefusals,
                                List<PrivacyRefusedException> validationRefusals,
                                List<PrivacyRefusedException> preSendRefusals,
                                List<PrivacyRefusedException> capRefusals,
                                Map<String, CollectionPages.Shaped> shaped) {
    }

    /** What happens to a source's scrubbed record once it has passed validation: kept, cut, paged or refused. */
    @FunctionalInterface
    private interface Shaper {
        CollectionPages.Shaped shape(String sourceName, Object record, ScrubResult result);
    }

    /** One source's scrub, held until it has been validated. */
    private record Scrubbed(int index, SourceOutcome outcome, Object record, ScrubResult result) {
    }

    /**
     * What a root read does with each source's scrubbed record: kept whole for a comparison, otherwise cut to
     * its limits, with a link to the next page where one can be issued. A caller without {@code FOLLOW} could
     * not open that link, so no per-source cap applies to it, only the whole-call ones (OD-345-1).
     */
    private Shaper shaperFor(ContextRequest request, PrivacyContext context, InvestigationContext caller,
                             SourceLabels labels, Read read) {
        if (request.includeAgreementFindings()) {
            return (name, record, result) -> CollectionPages.Shaped.whole(result.tree());
        }
        if (pages == null || !caller.has(Capability.FOLLOW)) {
            return wholeCallCaps();
        }
        LinkBinding binding = pageBinding(context, caller);
        return (name, record, result) -> pages.cut(result.tree(), () -> rawTree(name, record),
                new CollectionPages.Reread(labels.labelOf(name), request.entityType(), request.subjectId(), ""),
                binding, caps(result, read.prohibited, context));
    }

    /**
     * The raw values of one record that no answer of the call may show: what its class classifies, and what the
     * engine says for the source, asked by its real name. Every read collects through this method only.
     */
    private Set<String> prohibitedBy(String sourceName, Object record) {
        Set<String> out = new LinkedHashSet<>(SourceValues.prohibited(record, resolver));
        Optional<Set<String>> said = scrubber.prohibitedValues(sourceName, record);
        if (said.isPresent()) {
            out.addAll(said.get());
        } else if (record instanceof EngineReadRecord) {
            throw new PrivacyRefusedException("RAW_VALUES_UNKNOWN", "$",
                    "the scrubbing engine does not say which values of a record are sensitive");
        }
        return out;
    }

    /**
     * The scrub and validate steps over what was fetched, shared by every read: a record is scrubbed, then
     * validated on its own against every value the other answers hold; a refusal drops that answer whole.
     *
     * <p>A source whose scrub or validation refuses is marked {@code REFUSED} and dropped whole: no
     * field, no tree, no raw record for correlation, no synthetic value in {@code emitted}. Its raw values
     * stay in {@code prohibited}, so no other source can carry them out either. Its refusal is kept, and
     * is thrown by the caller only if no source is left. The audit disposition is a fixed key from the
     * declared source name with the sanitised code; the refusal path may carry payload keys and is not recorded.
     *
     * <p>A source's raw record is captured for {@code correlate} before it is
     * scrubbed, because correlation compares what each source actually said;
     * once scrubbed, every source's version of a name is the same pseudonym
     * and there is nothing left to compare.
     * {@code requests} is what each source was asked, by real name: its key is compared as the record's own.
     */
    private FetchOutcome scrubAndValidate(List<SourceFanOut.Fetched> fetchedAll, Map<String, DataRequest> requests,
                                          PrivacyContext context, SourceLabels labels, List<SourceOutcome> sources,
                                          Set<String> prohibited, Map<String, String> dispositions, Shaper shaper) {
        List<PrivacyRefusedException> scrubRefusals = new ArrayList<>();
        List<PrivacyRefusedException> preSendRefusals = new ArrayList<>();
        List<Scrubbed> scrubbed = new ArrayList<>();
        for (SourceFanOut.Fetched fetched : fetchedAll) {
            Object record = fetched.record();
            if (record == null) {
                sources.add(fetched.outcome());
                if (fetched.outcome().status() == SourceOutcome.Status.REFUSED) {
                    // The adapter refused before sending: its code is the outcome's detail. Nothing to scrub.
                    String code = RefusalCodes.sanitise(fetched.outcome().detail());
                    dispositions.put(fetched.outcome().sourceName() + ":<refused>", "REFUSED:" + code);
                    preSendRefusals.add(new PrivacyRefusedException(code, "$", "source refused the call"));
                }
                continue;
            }
            // Before the scrub and outside its catch: a refused source's values stay prohibited, and a set that
            // cannot be completed refuses the whole call.
            prohibited.addAll(prohibitedBy(fetched.outcome().sourceName(), record));
            ScrubResult result;
            try {
                result = scrubber.scrub(record, context);
            } catch (PrivacyRefusedException refused) {
                sources.add(fetched.outcome().refused());
                dispositions.put(fetched.outcome().sourceName() + ":<refused>",
                        "REFUSED:" + RefusalCodes.sanitise(refused.code()));
                scrubRefusals.add(refused);
                continue;
            }
            metrics.increment(Metric.PRIVACY_TRANSFORMATIONS);
            scrubbed.add(new Scrubbed(sources.size(), fetched.outcome(), record, result));
            sources.add(fetched.outcome());
        }

        List<EntityCorrelationService.SourceRecord> raw = new ArrayList<>();
        Map<String, ObjectNode> trees = new LinkedHashMap<>();
        Set<String> emitted = new LinkedHashSet<>();
        Set<String> declared = new LinkedHashSet<>();
        List<PrivacyRefusedException> validationRefusals = new ArrayList<>();
        List<PrivacyRefusedException> capRefusals = new ArrayList<>();
        Map<String, CollectionPages.Shaped> shapes = new LinkedHashMap<>();
        for (Scrubbed s : scrubbed) {
            // Every source's raw values are known by now, so a value that crossed from another source is caught.
            List<Violation> violations = new ArrayList<>();
            for (LlmResponseValidator validator : validators) {
                violations.addAll(validator.validate(s.result().tree(), prohibited, s.result().emitted(), context)
                        .violations());
            }
            String sourceName = s.outcome().sourceName();
            if (!violations.isEmpty()) {
                violations.forEach(v -> metrics.increment(Metric.PRIVACY_VALIDATION_FAILURES));
                sources.set(s.index(), s.outcome().refused());
                dispositions.put(sourceName + ":<refused>", "REFUSED:VALIDATION_FAILED");
                validationRefusals.add(new PrivacyRefusedException("VALIDATION_FAILED",
                        RefusalPaths.redact(violations.get(0).path(), s.result().dispositions().keySet()),
                        violations.size() + " violation(s), first " + violations.get(0).code()
                                + " by " + violations.get(0).detectionMethod() + "; response withheld"));
                continue;
            }
            CollectionPages.Shaped shaped = shaper.shape(sourceName, s.record(), s.result());
            shapes.put(sourceName, shaped);
            if (shaped.refusal() != null) {
                sources.set(s.index(), s.outcome().refused());
                dispositions.put(sourceName + ":<refused>", "REFUSED:" + shaped.refusal());
                capRefusals.add(new PrivacyRefusedException(shaped.refusal(), "$",
                        "source is over its limits and cannot be continued"));
                continue;
            }
            if (shaped.drift()) {
                continue;
            }
            // The view is asked for by the real source name; the record is compared under its label.
            raw.add(new EntityCorrelationService.SourceRecord(
                    labels.labelOf(sourceName), s.record(), scrubber.recordView(sourceName, s.record()),
                    Optional.ofNullable(requests.get(sourceName)).map(DataRequest::subjectId)));
            emitted.addAll(s.result().emitted());
            // Real source name, never the alias: the audit trail is operator-facing.
            s.result().dispositions().forEach((pointer, action) ->
                    dispositions.put(sourceName + ":" + pointer, action.name()));
            declared.addAll(s.result().dispositions().keySet());
            trees.put(sourceName, shaped.entity());
        }
        return new FetchOutcome(raw, trees, emitted, declared, scrubRefusals, validationRefusals,
                preSendRefusals, capRefusals, shapes);
    }

    /**
     * Calls the sources, charging the read budget first and once.
     *
     * <p>The fan-out decides which sources it will call (and refuses a selection that
     * is too large, before anything is reserved); one read per such source is then
     * reserved against the subject and the scope total in a single call, and nothing
     * is called if that is refused. Reads for sources the deadline passed before
     * they started are given back: they never happened. Refused rather than
     * throttled: a banded value narrows under repeated asking and every individual
     * answer looks correct, so there is nothing later in the pipeline that could
     * notice.
     */
    private List<SourceFanOut.Fetched> fetchAll(ContextRequest request, PrivacyContext context,
                                                List<DataSourceAdapter<?>> selected,
                                                Map<String, DataRequest> requests) {
        SourceFanOut.Plan plan = fanOut.plan(selected, requests, limits);
        return fetchPlanned(plan, context, request.subjectId(), request.entityType(), null);
    }

    /**
     * Charges and runs a plan: one read per callable source is reserved against {@code idOrKey} and the
     * scope total, and nothing is called if that is refused. {@code path} names the entity type in a refusal.
     * With a {@code deadline} (a follow's), the reservation may take time: if the deadline has passed when it
     * returns, the reservation is released, nothing is called and the answer is null; otherwise the reads are
     * bound by the time left, not by a fresh request timeout.
     */
    private List<SourceFanOut.Fetched> fetchPlanned(SourceFanOut.Plan plan, PrivacyContext context,
                                                    String idOrKey, String path, Instant deadline) {
        return fetchReserved(plan, reserveFor(plan, context, idOrKey, path), deadline, null, () -> { }, () -> { },
                this::settle);
    }

    /**
     * As {@link #fetchPlanned} once the reads are granted, on shared {@code permits} (see
     * {@link SourceFanOut#execute}). {@code reserved} runs before any source is called. {@code ending} is told
     * once, on every exit, how many of the reservation's reads were not made.
     */
    private List<SourceFanOut.Fetched> fetchReserved(SourceFanOut.Plan plan, ReadReservation reservation,
                                                     Instant deadline, Semaphore permits, Runnable queued,
                                                     Runnable reserved, ObjIntConsumer<ReadReservation> ending) {
        boolean executing = false;
        try {
            reserved.run();
            Duration window = limits.requestTimeout();
            if (deadline != null) {
                window = Duration.between(clock.instant(), deadline);
                if (window.isNegative() || window.isZero()) {
                    // The reservation outlasted the deadline: nothing is called, and every unused read goes back.
                    return null;
                }
            }
            executing = true;
            return executePlanned(plan, reservation, window, permits, queued, ending);
        } finally {
            if (!executing) {
                fanOut.abandon(plan);
                ending.accept(reservation, reservation == null ? 0 : reservation.reads());
            }
        }
    }

    /**
     * Reserves a plan's reads, one per callable source, or abandons the plan and refuses. Null when the plan
     * calls nothing.
     */
    private ReadReservation reserveFor(SourceFanOut.Plan plan, PrivacyContext context, String idOrKey, String path) {
        if (plan.callable().isEmpty()) {
            return null;
        }
        ReadReservation reservation;
        try {
            reservation = reserve(context, idOrKey, plan.callable().size());
        } catch (RuntimeException failure) {
            fanOut.abandon(plan);
            throw failure;
        }
        if (!reservation.granted()) {
            fanOut.abandon(plan);
            throw budgetRefusal(reservation, path);
        }
        return reservation;
    }

    private PrivacyRefusedException budgetRefusal(ReadReservation refused, String path) {
        return new PrivacyRefusedException("SCOPE_READ_BUDGET", path,
                refused.refusedBy() == ReadReservation.Refusal.SCOPE_TOTAL
                        ? "this scope has reached its read total of " + limits.scopeTotalReadBudget()
                        : "this subject would pass " + limits.scopeReadBudget() + " source reads in this scope");
    }

    /**
     * Runs a reserved plan and ends the reservation through {@code ending}: the reads of sources never called
     * are unused. A reservation may hold more reads than the plan calls (a bulk link's does).
     */
    private List<SourceFanOut.Fetched> executePlanned(SourceFanOut.Plan plan, ReadReservation reservation,
                                                      Duration window, Semaphore permits, Runnable queued,
                                                      ObjIntConsumer<ReadReservation> ending) {
        int uncalled = reservation == null ? 0 : reservation.reads() - plan.callable().size();
        int unused = 0;
        try {
            SourceFanOut.Execution execution = fanOut.execute(plan, limits, window, permits, queued);
            unused = uncalled + execution.notStarted();
            return execution.results();
        } catch (SourceFanOut.ExecutionFailure failure) {
            // Cancelled and its trials handed back by the fan-out; the sources it never called go back too.
            unused = uncalled + failure.notStarted();
            throw failure.failure();
        } finally {
            ending.accept(reservation, unused);
        }
    }

    /**
     * Ends a reservation: the reads of sources never called go back, the rest were used and stay charged.
     * The used reads are forfeited from the reservation itself, so that a budget that tracks its reservations
     * can drop this one; without that, every request's reservation would stay tracked until its scope ends.
     */
    private void settle(ReadReservation reservation, int unused) {
        if (reservation == null) {
            return;
        }
        try {
            if (unused > 0) {
                budget.release(reservation, unused);
            }
        } catch (RuntimeException e) {
            // The reads stay charged: stricter, never looser. Nothing to refuse for.
            LOG.warn("could not give back {} unused read(s): {}", unused, e.getClass().getSimpleName());
        }
        try {
            reservation.takeUnused(reservation.reads());
            budget.release(reservation, 0);
        } catch (RuntimeException e) {
            LOG.warn("could not settle a read reservation: {}", e.getClass().getSimpleName());
        }
    }

    // ---- follow ----

    /** What one follow call has done so far, so that a refusal can audit it. */
    private static final class FollowState {
        String subject = "";
        final Map<String, String> dispositions = new LinkedHashMap<>();
        final List<SourceOutcome> sources = new ArrayList<>();
        boolean refusalAudited;
        int issuedLinks;
        int omittedLinks;
    }

    /**
     * What a follow has decided to answer with, before the finishing step has validated, measured and audited it.
     * {@code followChecked} can return nothing else, so no path can leave without that step.
     */
    private record FollowPending(String entityType, String label, SourceResult result, ArrayNode assembled,
                                 Set<String> prohibited, Set<String> emitted, Set<String> declared) {
        /** An answer that is a status alone: no tree, so nothing for the validators to read. */
        static FollowPending statusOnly(String entityType, String label, SourceResult result) {
            return new FollowPending(entityType, label, result, JsonNodeFactory.instance.arrayNode(),
                    Set.of(), Set.of(), Set.of());
        }
    }

    /** One key's read: its position in the fingerprint order, its outcome, and the scrubbed tree if it answered. */
    private record FollowItem(int index, SourceOutcome outcome, ObjectNode tree, Object record,
                              CollectionPages.Shaped shaped) {
    }

    @Override
    public ContextResponse follow(FollowRequest request, PrivacyContext context,
                                  InvestigationContext investigationContext) {
        Objects.requireNonNull(request, "request");
        Objects.requireNonNull(context, "context");
        Objects.requireNonNull(investigationContext, "investigationContext");
        String correlationId = UUID.randomUUID().toString();
        String fingerprint = fingerprinter.fingerprint(request.toolName(), context);
        FollowState state = new FollowState();
        state.dispositions.put(AuditEvent.NAMES_KEY,
                SourceLabels.effectiveKind(options.realNames(), investigationContext, context).name());
        ContextResponse response;
        try {
            FollowPending pending = followChecked(request, context, investigationContext, correlationId, state);
            // The one successful exit: every answer, whatever its status, is validated and measured here.
            response = followFinish(pending, context, correlationId, state);
        } catch (RuntimeException failure) {
            if (failure instanceof PrivacyRefusedException) {
                metrics.increment(Metric.PRIVACY_FAILCLOSED);
                if (!state.refusalAudited) {
                    state.dispositions.put("merged:<refused>", "REFUSED");
                }
            }
            try {
                auditFollow(request, state, fingerprint, context, investigationContext, denyDecision(failure),
                        correlationId);
            } catch (DenialAuditFailedException unrecorded) {
                throw unrecorded;
            } catch (RuntimeException auditFailure) {
                LOG.error("audit record failed for a denial with code {}; refusing the call without an "
                        + "audit event", denyCode(failure), auditFailure);
                throw new DenialAuditFailedException(auditFailure);
            }
            if (failure instanceof PrivacyRefusedException refused) {
                throw new AuditedRefusalException(refused, correlationId);
            }
            throw new AuditedRefusalException(failure, request.toolName(), correlationId);
        }
        requireAllowed(auditFollow(request, state, fingerprint, context, investigationContext, "ALLOW",
                correlationId));
        state.sources.stream().filter(o -> o.status() == SourceOutcome.Status.REFUSED)
                .forEach(o -> metrics.increment(Metric.PRIVACY_SOURCE_WITHHELD));
        for (int i = 0; i < state.issuedLinks; i++) {
            metrics.increment(Metric.LINKS_ISSUED);
        }
        for (int i = 0; i < state.omittedLinks; i++) {
            metrics.increment(Metric.LINKS_OMITTED);
        }
        return response;
    }

    private AuditEntry auditFollow(FollowRequest request, FollowState state, String fingerprint, PrivacyContext context,
                             InvestigationContext investigationContext, String decision, String correlationId) {
        return audit(request.toolName(), AuditedEntityTypes.UNREGISTERED, request.rejectedArguments(), request.approvalId(),
                request.approverId(), request.externalCorrelationId(), state.subject, fingerprint, context,
                investigationContext, decision, state.sources, correlationId, state.dispositions);
    }

    /** The refusal for a link, with the real reason set aside for the audit. */
    private static PrivacyRefusedException followRefusal(FollowState state, LinkFollower.Refused refused) {
        state.dispositions.put("link", refused.auditValue());
        state.refusalAudited = true;
        return new PrivacyRefusedException(refused.clientCode(), "link", refused.message());
    }

    private FollowPending followChecked(FollowRequest request, PrivacyContext context,
                                          InvestigationContext caller, String correlationId, FollowState state) {
        if (follower == null) {
            throw followRefusal(state, LinkFollower.refused(LinkReason.RELATION_UNDECLARED));
        }
        Instant scopeExpiry = context.expiresAt();
        if (scopeExpiry == null) {
            throw followRefusal(state, LinkFollower.refused(LinkReason.MALFORMED));
        }
        // The scope's end already includes the token's (ScopeResolver), so it binds both.
        LinkBinding binding = new LinkBinding(context.scopeId(), caller.principalId(), scopeExpiry, scopeExpiry);
        LinkFollower.Verdict verdict = follower.authorise(request.link(), binding, () -> SourceLabels.forRequest(
                catalog, options.visibility(), aliasing, options.realNames(), caller, context));
        if (verdict instanceof LinkFollower.Paged paged) {
            return followPage(request, context, caller, binding, paged, state);
        }
        if (!(verdict instanceof LinkFollower.Authorised target)) {
            throw followRefusal(state, (LinkFollower.Refused) verdict);
        }
        // A synthetic value, like any subject token; never the key.
        state.subject = synthetics.syntheticValue(target.key(), PrivacyNamespace.NONE, context);
        String name = target.target().name();
        DataSourceAdapter<?> adapter = adapters.stream().filter(a -> a.sourceName().equals(name)).findFirst()
                .orElseThrow(() -> followRefusal(state, LinkFollower.refused(LinkReason.TARGET_NOT_PERMITTED)));
        String entityType = target.entityType();
        boolean direct = target.relation() == LinkRelation.DIRECT;
        SourceLabels labels = target.labels();
        String label = target.label();

        List<String> keys;
        boolean truncated = false;
        // One deadline for the whole follow: the resolver and every read after it.
        Instant deadline = clock.instant().plus(limits.requestTimeout());
        if (direct) {
            keys = List.of(target.key());
        } else {
            Translation translation = translate(target, context, caller, deadline, () -> { });
            if (translation.ended() != null) {
                state.sources.add(new SourceOutcome(name, translation.ended(), Duration.ZERO, null));
                return FollowPending.statusOnly(entityType, label, SourceResult.of(translation.ended()));
            }
            keys = translation.keys();
            truncated = translation.more();
        }

        KeyReads reads = readKeys(target, adapter, keys, truncated, deadline, context,
                request.externalCorrelationId(),
                (i, key, plan) -> fetchPlanned(plan, context, key, entityType, direct ? null : deadline),
                prohibited -> {
                    // A direct read is cut like any other; a page link would have to seal a key the resolver returned.
                    if (pages == null) {
                        return wholeCallCaps();
                    }
                    if (!direct) {
                        return sourceCaps();
                    }
                    return (source, record, scrubbed) -> pages.cut(scrubbed.tree(), () -> rawTree(source, record),
                            new CollectionPages.Reread(label, entityType, target.key(),
                                    target.targetNamespace().value()),
                            binding, caps(scrubbed, prohibited, context));
                }, state);
        if (reads.timedOut()) {
            return FollowPending.statusOnly(entityType, label,
                    SourceResult.ofItems(SourceOutcome.Status.TIMED_OUT, List.of(), true));
        }
        List<FollowItem> items = reads.items();
        Set<String> prohibited = reads.prohibited();
        Set<String> emitted = reads.emitted();
        Set<String> declared = reads.declared();

        List<LinkBuilder.Origin> origins = new ArrayList<>();
        for (FollowItem item : items) {
            if (item.tree() != null && item.record() != null) {
                origins.add(new LinkBuilder.Origin(name, originLabel(direct, label, item), item.record(),
                        item.shaped().kept()));
            }
        }
        LinkBuilder.Result linkResult = origins.isEmpty() ? LinkBuilder.Result.NONE
                : quietLinks(origins, labels, context, caller, prohibited, emitted);
        // Only tokens the builder sealed are exempt from the key-shape scan.
        emitted.addAll(linkResult.tokens());
        state.omittedLinks = linkResult.omitted();

        ArrayNode assembled = JsonNodeFactory.instance.arrayNode();
        items.stream().filter(item -> item.tree() != null).forEach(item -> assembled.add(item.tree()));
        linkResult.bySource().entrySet().stream().sorted(Map.Entry.comparingByKey()).forEach(entry -> {
            if (!entry.getValue().links().isEmpty()) {
                assembled.add(linkNode(entry.getValue().links()));
            }
        });
        // Only a direct read is ever cut, so there is at most one item with markers.
        List<TruncationMarker> markers = new ArrayList<>();
        items.stream().filter(item -> item.shaped() != null).forEach(item -> {
            markers.addAll(item.shaped().markers());
            emitted.addAll(item.shaped().tokens());
        });
        if (!markers.isEmpty()) {
            assembled.add(markerNode(markers));
        }
        // A marker's next is a sealed link too.
        state.issuedLinks = linkResult.issued() + markers.size();

        SourceResult result = resultOf(direct, label, reads, linkResult, markers);
        return new FollowPending(entityType, label, result, assembled, prohibited, emitted, declared);
    }

    /** The one source entry of a follow's answer: the record of a direct read, or the items of a translated one. */
    private static SourceResult resultOf(boolean direct, String label, KeyReads reads, LinkBuilder.Result linkResult,
                                         List<TruncationMarker> markers) {
        List<SourceResult.Item> resultItems = new ArrayList<>();
        List<String> statuses = new ArrayList<>();
        for (FollowItem item : reads.items()) {
            if (item.outcome().status() == SourceOutcome.Status.REFUSED) {
                continue; // omitted (D-070-2); audited under <target>[<i>]:<refused>
            }
            String status = item.outcome().status().name();
            statuses.add(status);
            if (item.tree() == null) {
                resultItems.add(new SourceResult.Item(status, null, List.of(), null));
                continue;
            }
            LinkBuilder.Linked linked = linkResult.bySource().get(originLabel(direct, label, item));
            List<IssuedLink> links = linked == null ? List.of() : linked.links();
            int omitted = linked == null ? 0 : linked.omitted();
            resultItems.add(new SourceResult.Item(status, item.tree(), links, omitted > 0 ? omitted : null));
        }
        if (direct) {
            SourceResult.Item only = resultItems.get(0);
            return only.entity() == null ? SourceResult.of(SourceOutcome.Status.valueOf(only.status()))
                    : new SourceResult(only.status(), only.entity(), only.links(), only.linksOmitted(), List.of(),
                            null, markers, null);
        }
        return SourceResult.ofItems(SourceOutcome.Status.valueOf(LinkFollower.outerStatus(statuses)),
                resultItems, reads.truncated());
    }

    /** The keys a translated link reads; or, when the resolver gave none, the status the link ends with. */
    private record Translation(List<String> keys, boolean more, SourceOutcome.Status ended) {
    }

    /** Charges and calls the resolver of a translated link; {@code charged} runs once it is paid for. */
    private Translation translate(LinkFollower.Authorised target, PrivacyContext context, InvestigationContext caller,
                                  Instant deadline, Runnable charged) {
        LinkKeys.ScopeKeys scopeKeys = follower.scopeKeys(context.scopeId());
        chargeResolver(context, target.key(), target.entityType());
        charged.run();
        ResolutionContext resolution = new ResolutionContext(context.scopeId(), caller.principalId(),
                context.purpose(), deadline);
        ResolverOutcome outcome = follower.resolve(target, resolution);
        if (outcome instanceof ResolverOutcome.Keys resolved) {
            return new Translation(LinkFollower.ordered(scopeKeys, resolved.keys()), resolved.more(), null);
        }
        // A failure never falls back to a direct read, another resolver or the untranslated key.
        return new Translation(List.of(), false, outcome instanceof ResolverOutcome.Empty
                ? SourceOutcome.Status.NO_DATA : SourceOutcome.Status.RESOLVER_FAILED);
    }

    /** Charges and runs the read of one key; null when the deadline left no time to start it. */
    @FunctionalInterface
    private interface KeyFetch {
        List<SourceFanOut.Fetched> fetch(int index, String key, SourceFanOut.Plan plan);
    }

    /** The shaper of the keys' reads, given the set their raw values are collected in. */
    @FunctionalInterface
    private interface KeyShaper {
        Shaper with(Set<String> prohibited);
    }

    /** What the reads of a link's keys gave. {@code timedOut}: the deadline passed before the first one. */
    private record KeyReads(List<FollowItem> items, Set<String> prohibited, Set<String> emitted, Set<String> declared,
                            boolean truncated, boolean timedOut) {
    }

    private Shaper wholeCallCaps() {
        return (source, record, scrubbed) -> CollectionPages.limit(scrubbed.tree(), limits.maxRecords(),
                limits.maxResponseBytes());
    }

    private Shaper sourceCaps() {
        return (source, record, scrubbed) -> CollectionPages.limit(scrubbed.tree(), limits.maxRecordsPerSource(),
                limits.maxSourceResponseBytes());
    }

    /**
     * The read step of a follow, shared with {@code follow_bulk}: each key is read, scrubbed and validated in
     * order, its outcome and dispositions go to {@code state}, and a link with nothing but refusals is refused.
     */
    private KeyReads readKeys(LinkFollower.Authorised target, DataSourceAdapter<?> adapter, List<String> keys,
                              boolean truncated, Instant deadline, PrivacyContext context,
                              Optional<ExternalCorrelationId> externalId, KeyFetch fetch, KeyShaper shaping,
                              FollowState state) {
        String name = target.target().name();
        boolean direct = target.relation() == LinkRelation.DIRECT;
        Set<String> prohibited = new LinkedHashSet<>();
        // The chained key and every key the resolver returned are raw values a target record must not echo.
        SourceValues.addForms(target.key(), prohibited);
        keys.forEach(key -> SourceValues.addForms(key, prohibited));
        Set<String> emitted = new LinkedHashSet<>();
        Set<String> declared = new LinkedHashSet<>();
        List<FollowItem> items = new ArrayList<>();
        PrivacyRefusedException firstRefusal = null;
        for (int i = 0; i < keys.size(); i++) {
            if (!direct && !clock.instant().isBefore(deadline)) {
                // Past the follow's deadline no further read is started.
                if (i == 0) {
                    // Nothing was read, so this is not NO_DATA: the client sees the timeout the fan-out reports.
                    state.sources.add(new SourceOutcome(name, SourceOutcome.Status.TIMED_OUT, Duration.ZERO, null));
                    return new KeyReads(items, prohibited, emitted, declared, true, true);
                }
                truncated = true;
                break;
            }
            DataRequest read = DataRequest.of(target.entityType(), keys.get(i))
                    .withContext(new SourceCallContext(externalId))
                    .withKeyNamespace(target.targetNamespace());
            List<SourceFanOut.Fetched> fetched;
            try {
                // Charged to the key's own subject counter and to the scope total, before the read.
                fetched = fetch.fetch(i, keys.get(i), fanOut.plan(List.of(adapter), Map.of(name, read), limits));
            } catch (PrivacyRefusedException refused) {
                if (i > 0 && "SCOPE_READ_BUDGET".equals(refused.code())) {
                    truncated = true;
                    break;
                }
                throw refused;
            }
            if (fetched == null) {
                // The reservation took the rest of the follow's time; no read was started.
                if (i == 0) {
                    state.sources.add(new SourceOutcome(name, SourceOutcome.Status.TIMED_OUT, Duration.ZERO, null));
                    return new KeyReads(items, prohibited, emitted, declared, true, true);
                }
                truncated = true;
                break;
            }
            List<SourceOutcome> itemSources = new ArrayList<>();
            Map<String, String> itemDispositions = new LinkedHashMap<>();
            FetchOutcome done = scrubAndValidate(fetched, Map.of(name, read), context, target.labels(),
                    itemSources, prohibited, itemDispositions, shaping.with(prohibited));
            String auditName = direct ? name : name + "[" + i + "]";
            itemDispositions.forEach((path, action) -> state.dispositions.put(
                    path.equals(name + ":<refused>") ? auditName + ":<refused>" : path, action));
            SourceOutcome outcome = itemSources.get(0);
            state.sources.add(outcome);
            if (outcome.status() == SourceOutcome.Status.REFUSED && firstRefusal == null) {
                firstRefusal = firstRefusal(done);
            }
            items.add(new FollowItem(i, outcome, done.trees().get(name),
                    done.raw().isEmpty() ? null : done.raw().get(0).record(), done.shaped().get(name)));
            emitted.addAll(done.emitted());
            declared.addAll(done.declared());
        }
        if (items.stream().noneMatch(item -> item.outcome().answered()) && firstRefusal != null) {
            // Every answer there was is refused: the call is refused, with the first code (D-070-2).
            state.refusalAudited = true;
            throw firstRefusal;
        }
        return new KeyReads(items, prohibited, emitted, declared, truncated, false);
    }

    private static PrivacyRefusedException firstRefusal(FetchOutcome done) {
        return !done.scrubRefusals().isEmpty() ? done.scrubRefusals().get(0)
                : !done.validationRefusals().isEmpty() ? done.validationRefusals().get(0)
                : !done.capRefusals().isEmpty() ? done.capRefusals().get(0)
                : done.preSendRefusals().get(0);
    }

    /**
     * One ordinary read, charged and audited as the read it repeats: the whole record is scrubbed and validated
     * again, and only then is the page taken from it.
     */
    private FollowPending followPage(FollowRequest request, PrivacyContext context, InvestigationContext caller,
                                     LinkBinding binding, LinkFollower.Paged paged, FollowState state) {
        LinkFollower.Authorised target = paged.read();
        String key = target.key();
        state.subject = synthetics.syntheticValue(key, PrivacyNamespace.NONE, context);
        String name = target.target().name();
        String entityType = target.entityType();
        String label = target.label();
        SourceLabels labels = target.labels();
        DataSourceAdapter<?> adapter = adapters.stream().filter(a -> a.sourceName().equals(name)).findFirst()
                .orElseThrow(() -> followRefusal(state, LinkFollower.refused(LinkReason.TARGET_NOT_PERMITTED)));
        if (pages == null) {
            throw followRefusal(state, LinkFollower.refused(LinkReason.RELATION_UNDECLARED));
        }

        KeyNamespace namespace = target.targetNamespace();
        Map<String, DataRequest> requests = new LinkedHashMap<>();
        if (namespace == null) {
            // A root read: the key is the subject id, and the resolver says again what this source is asked.
            identities.expand(new IdentityResolver.CanonicalId(key), List.of(name)).stream()
                    .filter(ref -> ref.sourceName().equals(name))
                    .forEach(ref -> requests.put(name, DataRequest.of(entityType, ref.key())
                            .withContext(new SourceCallContext(request.externalCorrelationId()))));
        } else {
            requests.put(name, DataRequest.of(entityType, key)
                    .withContext(new SourceCallContext(request.externalCorrelationId()))
                    .withKeyNamespace(namespace));
        }
        Set<String> prohibited = new LinkedHashSet<>();
        if (namespace != null) {
            // As the read it repeats: a chained key is a raw value, a root read's subject id is not added.
            SourceValues.addForms(key, prohibited);
        }
        List<SourceFanOut.Fetched> fetched = fetchPlanned(fanOut.plan(List.of(adapter), requests, limits), context,
                key, entityType, null);
        CollectionPages.Reread reread = new CollectionPages.Reread(label, entityType, key,
                namespace == null ? "" : namespace.value());
        List<SourceOutcome> itemSources = new ArrayList<>();
        Map<String, String> itemDispositions = new LinkedHashMap<>();
        FetchOutcome done = scrubAndValidate(fetched, requests, context, labels, itemSources, prohibited,
                itemDispositions, (source, record, scrubbed) -> pages.page(scrubbed.tree(),
                        () -> rawTree(source, record), reread, binding, caps(scrubbed, prohibited, context),
                        paged.page(), paged.keyId()));
        state.dispositions.putAll(itemDispositions);
        state.sources.addAll(itemSources);

        CollectionPages.Shaped shaped = done.shaped().get(name);
        SourceOutcome.Status status = itemSources.isEmpty() ? SourceOutcome.Status.NO_DATA
                : itemSources.get(0).status();
        // A record that is gone has lost its boundary; a fingerprint of zeros stands for none.
        boolean gone = status == SourceOutcome.Status.NO_DATA
                && !Arrays.equals(paged.page().boundaryFingerprint(), new byte[12]);
        if (gone || shaped != null && shaped.drift()) {
            throw followRefusal(state, LinkFollower.refused(LinkReason.ORIGIN_DRIFT));
        }
        if (status == SourceOutcome.Status.REFUSED) {
            state.refusalAudited = true;
            throw firstRefusal(done);
        }
        if (shaped == null) {
            return FollowPending.statusOnly(entityType, label, SourceResult.of(status));
        }

        Set<String> emitted = new LinkedHashSet<>(done.emitted());
        LinkBuilder.Result linkResult = quietLinks(
                List.of(new LinkBuilder.Origin(name, label, done.raw().get(0).record(), shaped.kept())),
                labels, context, caller, prohibited, emitted);
        emitted.addAll(linkResult.tokens());
        emitted.addAll(shaped.tokens());
        state.issuedLinks = linkResult.issued() + shaped.markers().size();
        state.omittedLinks = linkResult.omitted();
        LinkBuilder.Linked linked = linkResult.bySource().get(label);
        List<IssuedLink> links = linked == null ? List.of() : linked.links();
        Integer omitted = linked == null || linked.omitted() == 0 ? null : linked.omitted();

        ArrayNode assembled = JsonNodeFactory.instance.arrayNode();
        assembled.add(shaped.entity());
        if (!links.isEmpty()) {
            assembled.add(linkNode(links));
        }
        if (!shaped.markers().isEmpty()) {
            assembled.add(markerNode(shaped.markers()));
        }
        SourceResult result = new SourceResult(status.name(), shaped.entity(), links, omitted, List.of(), null,
                shaped.markers(), shaped.page());
        return new FollowPending(entityType, label, result, assembled, prohibited, emitted, done.declared());
    }

    /**
     * The finishing step of every successful follow, in this order: the final validation, then the record and
     * byte limits on the response that leaves (with its real label). A refusal here is audited as a denial by
     * {@link #follow}; the allow audit follows in the same exit.
     */
    private ContextResponse followFinish(FollowPending pending, PrivacyContext context, String correlationId,
                                         FollowState state) {
        requireValid(pending.assembled(), pending.prohibited(), pending.emitted(), pending.declared(), context);
        ContextResponse measured = new ContextResponse(pending.entityType(), state.subject,
                Map.of(pending.label(), pending.result()), List.of(), Map.of(), correlationId);
        if (ResponseSize.records(measured) > limits.maxRecords()) {
            throw new PrivacyRefusedException("TOO_MANY_RECORDS", "$",
                    "response exceeds configured record limit " + limits.maxRecords());
        }
        if (ResponseSize.bytes(measured, false) > limits.maxResponseBytes()) {
            throw new PrivacyRefusedException("RESPONSE_TOO_LARGE", "$",
                    "response exceeds configured byte limit " + limits.maxResponseBytes());
        }
        return measured;
    }

    private static String originLabel(boolean direct, String label, FollowItem item) {
        return direct ? label : Integer.toString(item.index());
    }

    /** As {@link #buildLinks}, failing closed to no links. The class only is logged. */
    private LinkBuilder.Result quietLinks(List<LinkBuilder.Origin> origins, SourceLabels labels,
                                          PrivacyContext context, InvestigationContext caller,
                                          Set<String> prohibited, Set<String> emitted) {
        try {
            return buildLinks(origins, labels, context, caller, prohibited, emitted);
        } catch (RuntimeException failure) {
            LOG.warn("links not issued: {}", failure.getClass().getSimpleName());
            return LinkBuilder.Result.NONE;
        }
    }

    // ---- follow in bulk ----

    /**
     * One link of a bulk call: a whole {@code follow} without its links and markers, the record dropped.
     *
     * <p>Invariants: a link is evaluated alone, against its own raw values only, so its status is what a single
     * follow reports. A deferred link holds nothing. Dispatch starts a link only once the one before holds its
     * permits, and a link reserves every read, in key order, before it makes one, whatever the state of its
     * source; what it does not read is given back only after the dispatch has ended ({@link #giveBack}). So
     * which link gets {@code SCOPE_READ_BUDGET} depends on the request, the budget and the resolvers' keys, not
     * on timing. No record is held after {@link #fetch} returns. The fields are read only after dispatch has
     * joined the link's thread.
     */
    private final class BulkLink implements BatchDispatch.Item {
        final int index;
        final String link;
        final PrivacyContext context;
        final InvestigationContext caller;
        final String correlationId;
        final Optional<ExternalCorrelationId> externalId;
        final FollowState state = new FollowState();
        /** Set once the link passed every check; null for an invalid one. */
        LinkFollower.Authorised target;
        DataSourceAdapter<?> adapter;
        /** Why an invalid link is one; null for a valid link, and for one never decided. */
        LinkFollower.Refused invalid;
        RuntimeException failure;
        boolean started;
        boolean overBudget;
        /** A translated link's key was read, so it is counted by item. */
        boolean expanded;
        /** A follow of this link would say {@code itemsTruncated}. */
        boolean cutShort;
        /** Set while the keys are read, so a failure there leaves it set. */
        private boolean reading;
        /** One read for each key that fits, in key order. */
        private final List<ReadReservation> reserved = new ArrayList<>();
        /** Those whose read was made: they stay charged. */
        private final Set<ReadReservation> made = new HashSet<>();

        BulkLink(int index, String link, BulkFollowRequest request, PrivacyContext context,
                 InvestigationContext caller, String correlationId, Map<String, String> callDispositions) {
            this.index = index;
            this.link = link;
            this.context = context;
            this.caller = caller;
            this.correlationId = correlationId;
            this.externalId = request.externalCorrelationId();
            state.dispositions.putAll(callDispositions);
        }

        void invalidate(LinkFollower.Refused refused) {
            invalid = refused;
            state.dispositions.put("link", refused.auditValue());
        }

        @Override
        public boolean reads() {
            return true;
        }

        @Override
        public void start() {
            started = true;
        }

        /** The reservation of the first key that did not fit, if one did not. */
        private ReadReservation unaffordable;

        /** Reserves one read per key until one does not fit; a first key not fitting refuses the link. */
        private void reserveKeys(List<String> keys, String path) {
            for (String key : keys) {
                ReadReservation reservation = reserve(context, key, 1);
                if (!reservation.granted()) {
                    unaffordable = reservation;
                    if (reserved.isEmpty()) {
                        throw budgetRefusal(reservation, path);
                    }
                    return;
                }
                reserved.add(reservation);
            }
        }

        /** Ends this link's reservations; called once no link can reserve any more. */
        void giveBack() {
            reserved.forEach(reservation -> settle(reservation, made.contains(reservation) ? 0 : 1));
        }

        @Override
        public void fetch(Instant deadline, Semaphore permits, Runnable queued) {
            try {
                Duration window = Duration.between(fanOut.now(), deadline);
                if (limits.requestTimeout().compareTo(window) < 0) {
                    window = limits.requestTimeout();
                }
                read(clock.instant().plus(window), permits, queued);
            } catch (RuntimeException refused) {
                failure = refused;
                if (refused instanceof PrivacyRefusedException privacy && !state.refusalAudited) {
                    if ("SCOPE_READ_BUDGET".equals(privacy.code())) {
                        overBudget = true;
                    } else {
                        state.dispositions.put("merged:<refused>", "REFUSED");
                    }
                }
            }
        }

        private void read(Instant deadline, Semaphore permits, Runnable queued) {
            String name = target.target().name();
            String entityType = target.entityType();
            String label = target.label();
            boolean direct = target.relation() == LinkRelation.DIRECT;
            Runnable derive = () -> {
                if (state.subject.isEmpty()) {
                    state.subject = synthetics.syntheticValue(target.key(), PrivacyNamespace.NONE, context);
                }
            };
            List<String> keys = List.of(target.key());
            boolean truncated = false;
            if (!direct) {
                Translation translation = translate(target, context, caller, deadline, derive);
                if (translation.ended() != null) {
                    state.sources.add(new SourceOutcome(name, translation.ended(), Duration.ZERO, null));
                    finish(FollowPending.statusOnly(entityType, label, SourceResult.of(translation.ended())));
                    return;
                }
                keys = translation.keys();
                truncated = translation.more();
            }
            reserveKeys(keys, entityType);
            int last = keys.size() - 1;
            reading = true;
            KeyReads reads = readKeys(target, adapter, keys, truncated, deadline, context, externalId,
                    // Only the last read lets the next link start, so permits go in input order.
                    (i, key, plan) -> {
                        if (i >= reserved.size()) {
                            fanOut.abandon(plan);
                            // The refusal of a later key only cuts the link short.
                            throw budgetRefusal(unaffordable, entityType);
                        }
                        List<SourceFanOut.Fetched> fetched = fetchReserved(plan, reserved.get(i), deadline, permits,
                                i == last ? queued : () -> { }, derive, (reservation, unused) -> {
                                    if (unused == 0) {
                                        made.add(reservation);
                                    }
                                });
                        expanded |= !direct && fetched != null;
                        return fetched;
                    },
                    prohibited -> {
                        if (pages == null) {
                            return wholeCallCaps();
                        }
                        return direct ? cutUnsealed(label, prohibited, context) : sourceCaps();
                    }, state);
            reading = false;
            if (reads.timedOut()) {
                cutShort = !direct;
                return;
            }
            ArrayNode assembled = JsonNodeFactory.instance.arrayNode();
            reads.items().stream().filter(item -> item.tree() != null).forEach(item -> assembled.add(item.tree()));
            finish(new FollowPending(entityType, label,
                    resultOf(direct, label, reads, LinkBuilder.Result.NONE, List.of()), assembled,
                    reads.prohibited(), reads.emitted(), reads.declared()));
            // Only once it is answered: a follow that is refused says nothing of items.
            cutShort = !direct && reads.truncated();
        }

        /** The single follow's finishing step, for its refusals alone: the response is dropped. */
        private void finish(FollowPending pending) {
            followFinish(pending, context, correlationId, state);
        }

        /** The budget refusal and the deferral of a link have no subject and no disposition of their own. */
        AuditEntry writeEvent(BulkFollowRequest request, String fingerprint, String decision) {
            FollowState audited = state;
            if (overBudget || !started && invalid == null) {
                audited = new FollowState();
                audited.dispositions.put(AuditEvent.NAMES_KEY, state.dispositions.get(AuditEvent.NAMES_KEY));
            }
            try {
                return audit(BULK_TOOL, AuditedEntityTypes.UNREGISTERED, Set.of(), request.approvalId(),
                        request.approverId(), externalId, audited.subject, fingerprint, context, caller, decision,
                        audited.sources, correlationId, audited.dispositions);
            } catch (RuntimeException broken) {
                throw unwritten(broken);
            }
        }

        /** This link's decision in a call that returns. */
        String decision() {
            if (invalid != null) {
                return "DENY:" + invalid.clientCode();
            }
            if (!started) {
                return "DENY:" + BULK_DEFERRED;
            }
            return failure != null ? denyDecision(failure) : "ALLOW";
        }

        /** What the link counts as: one status per key read, or the one status of a link that read none. */
        List<String> statuses() {
            if (!started) {
                return List.of(BulkTally.DEFERRED);
            }
            if (overBudget) {
                return List.of(BulkTally.SCOPE_READ_BUDGET);
            }
            // A link whose every answer is refused keeps each item's status; any other failure refuses them all.
            if (failure != null && !(state.refusalAudited && !state.sources.isEmpty())) {
                // A read that broke has no outcome for its key, so there the keys to be read are counted.
                int refused = reading ? reserved.size() : state.sources.size();
                return Collections.nCopies(Math.max(1, refused), SourceOutcome.Status.REFUSED.name());
            }
            if (state.sources.isEmpty()) {
                return List.of(SourceOutcome.Status.NO_DATA.name());
            }
            return state.sources.stream().map(source -> source.status().name()).toList();
        }
    }

    /**
     * A direct read of a bulk call: a record over its caps is answered if a follow could page it, though no
     * page link is sealed here.
     */
    private Shaper cutUnsealed(String label, Set<String> prohibited, PrivacyContext context) {
        return (source, record, scrubbed) -> {
            CollectionPages.Caps caps = caps(scrubbed, prohibited, context);
            SourceTruncation.Result cut = SourceTruncation.cut(scrubbed.tree(), new SourceTruncation.Bounds(
                    caps.maxRecords(), caps.maxBytes(), label, LONGEST_PAGE_LINK, caps.mayShow()));
            if (cut instanceof SourceTruncation.CannotCut cannot) {
                return CollectionPages.Shaped.refused(cannot.code());
            }
            return CollectionPages.Shaped.whole(cut instanceof SourceTruncation.Truncated truncated
                    ? truncated.entity() : scrubbed.tree());
        };
    }

    @Override
    public BulkFollowResponse followBulk(BulkFollowRequest request, PrivacyContext context,
                                         InvestigationContext investigationContext) {
        Objects.requireNonNull(request, "request");
        Objects.requireNonNull(context, "context");
        Objects.requireNonNull(investigationContext, "investigationContext");
        if (!request.rejectedArguments().isEmpty()) {
            LOG.warn("caller supplied reserved argument name(s), ignored: {}", request.rejectedArguments());
        }
        Read envelope = newRead(UUID.randomUUID().toString(), context, investigationContext);
        envelope.fingerprint = fingerprinter.fingerprint(BULK_TOOL, context);

        List<BulkLink> links = new ArrayList<>();
        try {
            Instant scopeExpiry = context.expiresAt();
            LinkBinding binding = follower == null || scopeExpiry == null ? null : new LinkBinding(
                    context.scopeId(), investigationContext.principalId(), scopeExpiry, scopeExpiry);
            admit(request, binding);
            verify(request, context, investigationContext, envelope, binding, links);
            try {
                new BatchDispatch(fanOut::now, options.bulk().deadline(), limits.maxConcurrency())
                        .run(links.stream().filter(link -> link.invalid == null).toList());
            } finally {
                links.forEach(BulkLink::giveBack);
            }
        } catch (RuntimeException failure) {
            throw refuseWhole(BULK_TOOL, failure, envelope.correlationId, decision -> {
                for (BulkLink link : links) {
                    link.writeEvent(request, envelope.fingerprint,
                            link.invalid != null ? "DENY:" + link.invalid.clientCode()
                                    : link.failure != null ? denyDecision(link.failure) : decision);
                }
                writeBulkEnvelope(request, envelope, context, investigationContext, decision);
            });
        }

        // An event that does not fit refuses its link, as it refuses a single follow: count after this.
        for (BulkLink link : links) {
            String decision = link.decision();
            AuditEntry recorded = link.writeEvent(request, envelope.fingerprint, decision);
            if ("ALLOW".equals(decision) && !"ALLOW".equals(recorded.policyDecision())) {
                link.failure = new PrivacyRefusedException(ENTRY_TOO_LARGE, "$",
                        "the audit entry for this link is too large; it is refused");
            }
        }
        requireAllowed(writeBulkEnvelope(request, envelope, context, investigationContext, "ALLOW"));

        BulkTally tally = new BulkTally(request.exceptionStatuses());
        links.forEach(link -> count(link, tally));
        return tally.answer(envelope.correlationId, request.links().size(), options.bulk().maxExceptionLinks());
    }

    /** A locked caller first, then the size: nothing has been looked at yet. */
    private void admit(BulkFollowRequest request, LinkBinding binding) {
        if (binding != null) {
            follower.lockRefusal(binding).ifPresent(refused -> {
                throw new PrivacyRefusedException(refused.clientCode(), "link", refused.message());
            });
        }
        if (request.links().size() > options.bulk().maxLinks()) {
            throw new PrivacyRefusedException("BULK_TOO_LARGE", "links",
                    "a bulk follow has at most " + options.bulk().maxLinks() + " links");
        }
    }

    /**
     * Every link through the gate, in input order, before anything is read. Each link looked at is added to
     * {@code links}; a gate that refuses the caller refuses the call.
     */
    private void verify(BulkFollowRequest request, PrivacyContext context, InvestigationContext caller,
                        Read envelope, LinkBinding binding, List<BulkLink> links) {
        for (String token : request.links()) {
            BulkLink link = new BulkLink(links.size(), token, request, context, caller, envelope.correlationId,
                    envelope.dispositions);
            links.add(link);
            if (binding == null) {
                link.invalidate(LinkFollower.refused(
                        follower == null ? LinkReason.RELATION_UNDECLARED : LinkReason.MALFORMED));
                continue;
            }
            LinkFollower.Verdict verdict = follower.authoriseFollow(token, binding, () -> SourceLabels.forRequest(
                    catalog, options.visibility(), aliasing, options.realNames(), caller, context));
            if (verdict instanceof LinkFollower.Refused refused) {
                link.invalidate(refused);
                if (refused.exhausted()) {
                    // Whatever its client code: the gate will answer no further link.
                    throw new PrivacyRefusedException(refused.clientCode(), "link", refused.message());
                }
                continue;
            }
            LinkFollower.Authorised target = (LinkFollower.Authorised) verdict;
            Optional<DataSourceAdapter<?>> adapter = adapters.stream()
                    .filter(a -> a.sourceName().equals(target.target().name())).findFirst();
            if (adapter.isEmpty()) {
                link.invalidate(LinkFollower.refused(LinkReason.TARGET_NOT_PERMITTED));
                continue;
            }
            link.target = target;
            link.adapter = adapter.get();
        }
    }

    private AuditEntry writeBulkEnvelope(BulkFollowRequest request, Read envelope, PrivacyContext context,
                                         InvestigationContext caller, String decision) {
        return writeEnvelope(BULK_TOOL, request.rejectedArguments(), request.approvalId(), request.approverId(),
                request.externalCorrelationId(), envelope, context, caller, decision);
    }

    /** The counts and metrics of one link of a response that leaves. */
    private void count(BulkLink link, BulkTally tally) {
        if (link.invalid != null) {
            tally.invalid();
            metrics.increment(Metric.BULK_LINKS_INVALID);
            return;
        }
        if (link.failure instanceof PrivacyRefusedException) {
            metrics.increment(Metric.PRIVACY_FAILCLOSED);
        } else if (link.failure == null) {
            link.state.sources.stream().filter(o -> o.status() == SourceOutcome.Status.REFUSED)
                    .forEach(o -> metrics.increment(Metric.PRIVACY_SOURCE_WITHHELD));
        }
        // A follow leaves a refused item out of its items, and a refused follow has no items and says nothing of them.
        int position = 0;
        for (String status : link.statuses()) {
            metrics.increment(Metric.valueOf("BULK_LINKS_" + status));
            Integer item = link.expanded && link.failure == null && !SourceOutcome.Status.REFUSED.name().equals(status)
                    ? position++ : null;
            tally.add(link.index, item, status, link.target.label(), link.link, link.target.expiry().toString());
        }
        if (link.cutShort && link.failure == null) {
            tally.truncated(link.target.label());
        }
    }

    /** The one charge to the read budget: every spelling of a decimal id or key is one subject. */
    private ReadReservation reserve(PrivacyContext context, String idOrKey, int reads) {
        return budget.reserve(context.scopeId(), SourceValues.chargedSubject(idOrKey), reads,
                limits.scopeReadBudget(), limits.scopeTotalReadBudget());
    }

    /** Charges one resolver call to the chained key's own counter and the scope total; refuses if unaffordable. */
    private void chargeResolver(PrivacyContext context, String key, String path) {
        int cost = options.follow().orElseThrow().budgetCost();
        ReadReservation reservation = reserve(context, key, cost);
        if (!reservation.granted()) {
            throw new PrivacyRefusedException("SCOPE_READ_BUDGET", path,
                    reservation.refusedBy() == ReadReservation.Refusal.SCOPE_TOTAL
                            ? "this scope has reached its read total of " + limits.scopeTotalReadBudget()
                            : "this subject would pass " + limits.scopeReadBudget() + " source reads in this scope");
        }
        settle(reservation, 0);
    }

    /** Describes the named source through this orchestrator's own scrubber, the one that scrubs it. */
    @Override
    public Optional<ModelDescription> describe(String sourceName, PrivacyContext context, boolean linksEnabled) {
        Objects.requireNonNull(sourceName, "sourceName");
        return adapters.stream().filter(adapter -> adapter.sourceName().equals(sourceName)).findFirst()
                .flatMap(adapter -> scrubber.describe(sourceName, adapter.responseType(), context, linksEnabled));
    }

    /**
     * Which adapters this call asks, decided before the budget is touched: the ones the caller chose
     * by label, or, with no choice, the permitted sources that serve the entity type or declare none, if
     * there are few enough of them. A source
     * the catalog does not hold is never asked.
     */
    private List<DataSourceAdapter<?>> select(ContextRequest request, SourceLabels labels) {
        java.util.Set<String> names = request.targetSources().isPresent()
                ? SourceSelection.targeted(labels, request.targetSources().get(), request.entityType(),
                        limits.maxSources())
                : SourceSelection.unselected(labels, request.entityType(), options.unselectedSourceLimit());
        return adapters.stream().filter(adapter -> names.contains(adapter.sourceName())).toList();
    }

    /**
     * What to ask each source for.
     *
     * <p>The identity resolver decides, because a source keyed by its own
     * reference needs that reference rather than the canonical id. A source
     * the resolver leaves out is not called at all, which keeps a subject
     * that only some systems know from producing a row of misleading
     * no-data outcomes.
     */
    private Map<String, DataRequest> requestsPerSource(ContextRequest request,
                                                       List<DataSourceAdapter<?>> selected) {
        List<String> names = selected.stream().map(DataSourceAdapter::sourceName).toList();
        Map<String, DataRequest> requests = new LinkedHashMap<>();
        for (IdentityResolver.SourceRef ref : identities.expand(
                new IdentityResolver.CanonicalId(request.subjectId()), names)) {
            requests.put(ref.sourceName(), DataRequest.of(request.entityType(), ref.key())
                    .withContext(new SourceCallContext(request.externalCorrelationId())));
        }
        return requests;
    }

    private AuditEntry audit(String toolName, String auditedEntityType, Set<String> rejectedArguments,
                       String approvalId, String approverId, Optional<ExternalCorrelationId> externalId,
                       String subjectToken, String fingerprint, PrivacyContext context,
                       InvestigationContext investigationContext, String decision, List<SourceOutcome> sources,
                       String correlationId, Map<String, String> dispositions) {
        // Name and status only, and always the real source name: the audit trail
        // is an operational record for an operator, not a view a caller sees, so
        // it is never subject to SourceAliasing's capability check.
        Set<String> names = sources.stream()
                .map(outcome -> outcome.sourceName() + ":" + outcome.status())
                .collect(Collectors.toCollection(LinkedHashSet::new));
        return record(new AuditEntry(investigationContext.principalId(), investigationContext.clientId(),
                toolName, auditedEntityType, subjectToken, fingerprint,
                context.redactionProfile(), context.scopeId(), context.purpose(),
                investigationContext.caseId(), decision, names, rejectedArguments,
                correlationId, dispositions, approvalId, approverId,
                externalId.map(ExternalCorrelationId::value).orElse("")));
    }

    /**
     * Writes the entry, or, when it is over the recorder's cap, the reduced one in its place, and says what was
     * recorded. The reduced entry drops every field key and keeps a denial's own code; an allowed call's becomes
     * a denial.
     *
     * @throws DenialAuditFailedException if the reduced entry cannot be written
     */
    private AuditEntry record(AuditEntry entry) {
        try {
            audit.record(entry);
            return entry;
        } catch (AuditEntryTooLargeException tooLarge) {
            LOG.warn("{}: the audit entry is {} bytes, over the cap of {} bytes; writing a reduced entry, "
                    + "correlationId {}", ENTRY_TOO_LARGE, tooLarge.size(), tooLarge.cap(), entry.correlationId());
            AuditEntry reduced = reduce(entry);
            try {
                audit.record(reduced);
            } catch (RuntimeException failure) {
                LOG.error("the reduced audit entry could not be written; refusing the call without an audit event, "
                        + "correlationId {}", entry.correlationId(), failure);
                throw new DenialAuditFailedException(failure);
            }
            metrics.increment(Metric.AUDIT_ENTRY_TOO_LARGE);
            return reduced;
        }
    }

    private static AuditEntry reduce(AuditEntry entry) {
        Map<String, String> kept = new LinkedHashMap<>();
        entry.fieldDispositions().forEach((key, value) -> {
            // Field keys are <source>:<pointer>; the keys of the whole call have no colon.
            if (key.indexOf(':') < 0 || key.endsWith(":<refused>")) {
                kept.put(key, value);
            }
        });
        kept.put("entry", "REFUSED:" + ENTRY_TOO_LARGE);
        String decision = "ALLOW".equals(entry.policyDecision()) ? "DENY:" + ENTRY_TOO_LARGE : entry.policyDecision();
        return new AuditEntry(entry.principalId(), entry.clientId(), entry.tool(), entry.entityType(),
                entry.subjectPseudonym(), entry.parameterFingerprint(), entry.privacyProfile(), entry.scopeId(),
                entry.purpose(), entry.caseId(), decision, entry.sourceSystems(), entry.rejectedArguments(),
                entry.correlationId(), kept, entry.approvalId(), entry.approverId(), entry.externalCorrelationId());
    }

    /** Refuses a call that was about to be allowed and whose entry was recorded as a denial. */
    private void requireAllowed(AuditEntry recorded) {
        if (!"ALLOW".equals(recorded.policyDecision())) {
            metrics.increment(Metric.PRIVACY_FAILCLOSED);
            throw new AuditedRefusalException(new PrivacyRefusedException(ENTRY_TOO_LARGE, "$",
                    "the audit entry for this call is too large; the response is withheld"), recorded.correlationId());
        }
    }
}
