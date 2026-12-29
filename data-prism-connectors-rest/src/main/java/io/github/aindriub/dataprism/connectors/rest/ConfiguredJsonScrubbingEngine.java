package io.github.aindriub.dataprism.connectors.rest;

import io.github.aindriub.dataprism.annotations.PrivacyAction;
import io.github.aindriub.dataprism.annotations.PrivacyNamespace;
import io.github.aindriub.dataprism.core.spi.ChainableField;
import io.github.aindriub.dataprism.core.spi.ChainableView;
import io.github.aindriub.dataprism.core.engine.JsonTreeScrubbingEngine;
import io.github.aindriub.dataprism.core.engine.NumberText;
import io.github.aindriub.dataprism.core.engine.SourceTree;
import io.github.aindriub.dataprism.core.model.FieldMetadata;
import io.github.aindriub.dataprism.connectors.rest.jsonpath.JsonPathCoverage;
import io.github.aindriub.dataprism.core.model.FieldProtection;
import io.github.aindriub.dataprism.core.model.FieldProtection.Protection;
import io.github.aindriub.dataprism.core.model.ModelDescription;
import io.github.aindriub.dataprism.core.model.PrivacyContext;
import io.github.aindriub.dataprism.core.policy.EffectivePrivacyPolicy;
import io.github.aindriub.dataprism.core.spi.FieldMetadataResolver;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.DecimalNode;
import tools.jackson.databind.node.ObjectNode;
import io.github.aindriub.dataprism.core.refusal.PrivacyRefusedException;
import io.github.aindriub.dataprism.core.refusal.RefusalPaths;
import io.github.aindriub.dataprism.core.spi.RecordView;
import io.github.aindriub.dataprism.core.model.ScrubResult;
import io.github.aindriub.dataprism.core.spi.ScrubbingEngine;
import io.github.aindriub.dataprism.core.engine.SourceValues;
import io.github.aindriub.dataprism.core.spi.SyntheticValueSource;
import io.github.aindriub.dataprism.core.spi.ValueTokenSource;
import io.github.aindriub.dataprism.core.policy.PrivacyPolicyResolver;
import io.github.aindriub.dataprism.validation.RawValueLeakValidator;
import io.github.aindriub.dataprism.validation.ValidationResult;
import io.github.aindriub.dataprism.validation.Violation;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.regex.Pattern;

/**
 * The one {@link ScrubbingEngine} a deployment that mixes Java-first and
 * configuration-driven JSON sources actually installs.
 *
 * <p>It does not reimplement scrubbing. A {@link ConfiguredJsonPayload} is
 * routed to a plain {@link JsonTreeScrubbingEngine} built for that one source —
 * the identical class that scrubs every Java-first model in this platform,
 * constructed with a {@link ConfiguredJsonFieldMetadataResolver} instead of one
 * backed by annotations. Anything else is a Java-first result and goes to the
 * delegate engine unchanged. Either way, every field decision still passes
 * through the same {@link PrivacyPolicyResolver}, the same {@link
 * SyntheticValueSource} and the same {@link ValueTokenSource} the deployment
 * wired up once: this class only chooses which catalogue applies, never what a
 * classified field's value becomes.
 *
 * <p>The class of a {@link ConfiguredJsonPayload} is one wrapper shared by every configured source, so it
 * cannot say which values are sensitive. {@link #prohibitedValues} says it from the source's own catalogue, and
 * the orchestrator keeps those values out of every answer of the call, this source's included. A configured
 * result also gets its own raw-value leak check in {@link #scrub}, for a caller that runs no other.
 */
public final class ConfiguredJsonScrubbingEngine implements ScrubbingEngine {

    private final ScrubbingEngine javaFirst;
    private final Map<String, JsonTreeScrubbingEngine> engines;
    private final Map<String, ConfiguredJsonFieldMetadataResolver> resolvers;
    private final Map<String, ConfiguredJsonSource> sources;
    private final RawValueLeakValidator leakCheck = new RawValueLeakValidator();
    private final PrivacyPolicyResolver policy;
    private final SyntheticValueSource synthetics;
    private final ValueTokenSource tokens;

    /** Stands for the enclosing record's subject when a nested catalogue is described on its own. */
    private static final String SUBJECT_STAND_IN = "$subject";

    public ConfiguredJsonScrubbingEngine(ScrubbingEngine javaFirst,
                                         Map<String, ConfiguredJsonSource> sources,
                                         PrivacyPolicyResolver policy,
                                         SyntheticValueSource synthetics,
                                         ValueTokenSource tokens) {
        this.javaFirst = Objects.requireNonNull(javaFirst, "javaFirst");
        this.policy = policy;
        this.synthetics = synthetics;
        this.tokens = tokens;
        Objects.requireNonNull(sources, "sources");
        Objects.requireNonNull(policy, "policy");
        Objects.requireNonNull(synthetics, "synthetics");
        Objects.requireNonNull(tokens, "tokens");

        Map<String, JsonTreeScrubbingEngine> builtEngines = new LinkedHashMap<>();
        Map<String, ConfiguredJsonFieldMetadataResolver> builtResolvers = new LinkedHashMap<>();
        for (Map.Entry<String, ConfiguredJsonSource> entry : sources.entrySet()) {
            ConfiguredJsonFieldMetadataResolver resolver =
                    new ConfiguredJsonFieldMetadataResolver(entry.getValue());
            builtResolvers.put(entry.getKey(), resolver);
            builtEngines.put(entry.getKey(), new JsonTreeScrubbingEngine(resolver, policy, synthetics, tokens));
        }
        this.engines = Map.copyOf(builtEngines);
        this.resolvers = Map.copyOf(builtResolvers);
        this.sources = Map.copyOf(sources);
    }

    /** A Java-first model is described by the delegate; a configured source is described by name, below. */
    @Override
    public Optional<ModelDescription> describe(Class<?> model, PrivacyContext context, boolean linksEnabled) {
        if (model == ConfiguredJsonPayload.class) {
            // One compiled wrapper serves every configured source, so the class does not say which.
            return Optional.empty();
        }
        return javaFirst.describe(model, context, linksEnabled);
    }

    /**
     * Routes on the model type first, as {@code scrub} does: the shared payload class describes the named
     * configured source, and any other model, whatever the name, goes to the delegate.
     */
    @Override
    public Optional<ModelDescription> describe(String sourceName, Class<?> model, PrivacyContext context,
                                               boolean linksEnabled) {
        if (model == ConfiguredJsonPayload.class) {
            return describe(sourceName, context, linksEnabled);
        }
        return javaFirst.describe(sourceName, model, context, linksEnabled);
    }

    /**
     * Describes one configured source from its {@code fields:} catalogue, by the plan the scrubber applies:
     * the same policy resolver, the same token-source check and the same {@link JsonTreeScrubbingEngine#describe}
     * rules as a Java-first model, run over each object position.
     *
     * <p>A catalogue does not say whether a property arrives as one value or as a list, and the scrubber
     * protects both the same way, so each leaf is described as {@code name} and as {@code name[]}, an array of
     * arrays as {@code name[][]}, and the fields of an object position under {@code name.} or {@code name[].},
     * whichever form a path declares. The walk visits each object position once, and a source has at most 64.
     * Only the subject identifier, when marked {@code chainable: true}, carries a key namespace, and only while
     * {@code linksEnabled}.
     *
     * @return empty for an unknown source or when the plan cannot be described (fail closed)
     */
    public Optional<ModelDescription> describe(String sourceName, PrivacyContext context, boolean linksEnabled) {
        Objects.requireNonNull(sourceName, "sourceName");
        Objects.requireNonNull(context, "context");
        ConfiguredJsonSource source = sources.get(sourceName);
        ConfiguredJsonFieldMetadataResolver resolver = resolvers.get(sourceName);
        if (source == null || resolver == null) {
            return Optional.empty();
        }
        ConfiguredJsonPaths.Compiled plan = resolver.compiled();
        Map<String, FieldProtection> found = new TreeMap<>();
        ModelDescription.Undeclared[] undeclared = new ModelDescription.Undeclared[1];
        if (!describePosition(plan.root(), "", context, found, undeclared)) {
            return Optional.empty();
        }

        if (linksEnabled) {
            for (ChainableField chainable : source.chainableFields()) {
                EffectivePrivacyPolicy chosen = this.policy.resolve(plan.subject(), context);
                if (!chosen.allowed()) {
                    continue;
                }
                FieldProtection existing = found.get(chainable.path());
                Protection protection = existing != null ? existing.protection()
                        : chosen.action() == PrivacyAction.REMOVE ? Protection.ABSENT : null;
                if (protection != null) {
                    found.put(chainable.path(), new FieldProtection(chainable.path(), protection,
                            existing == null ? null : existing.valueNamespace(), chainable.keyNamespace().value()));
                }
            }
        }
        return Optional.of(new ModelDescription(List.copyOf(found.values()), undeclared[0]));
    }

    private static final Pattern DOTTED = Pattern.compile("^[A-Za-z_][A-Za-z0-9_]*$");

    /**
     * One object position, as the scrubber meets it: its leaves as an object's fields and as a list's elements,
     * then each container's sides under the object and the list prefix. A name the dotted path grammar cannot
     * spell is left out, which is the fail-closed answer for a description.
     *
     * @return false when the plan cannot be described
     */
    private boolean describePosition(ConfiguredJsonPaths.Obj position, String prefix, PrivacyContext context,
                                     Map<String, FieldProtection> found, ModelDescription.Undeclared[] undeclared) {
        List<FieldMetadata> leaves = new ArrayList<>();
        for (ConfiguredJsonPaths.Member member : position.members()) {
            if (member instanceof ConfiguredJsonPaths.Leaf leaf && DOTTED.matcher(leaf.name()).matches()) {
                leaves.add(leaf.md());
            }
        }
        Optional<ModelDescription> asObject = describeCatalogue(leaves, false, context);
        Optional<ModelDescription> asList = describeCatalogue(leaves, true, context);
        if (asObject.isEmpty() || asList.isEmpty()) {
            return false;
        }
        if (undeclared[0] == null) {
            undeclared[0] = asObject.get().undeclared();
        }
        asObject.get().fields().forEach(f -> found.put(prefix + f.path(), withPath(f, prefix + f.path())));
        asList.get().fields().forEach(f -> found.put(prefix + f.path(), withPath(f, prefix + f.path())));
        for (ConfiguredJsonPaths.Member member : position.members()) {
            if (member instanceof ConfiguredJsonPaths.Leaf leaf && leaf.depth() >= 2
                    && DOTTED.matcher(leaf.name()).matches()) {
                FieldProtection one = found.get(prefix + leaf.name() + "[]");
                for (int i = 2; one != null && i <= leaf.depth(); i++) {
                    String path = prefix + leaf.name() + "[]".repeat(i);
                    found.put(path, withPath(one, path));
                }
            }
        }
        for (ConfiguredJsonPaths.Member member : position.members()) {
            if (!(member instanceof ConfiguredJsonPaths.Container container)
                    || !DOTTED.matcher(container.name()).matches()) {
                continue;
            }
            EffectivePrivacyPolicy field = this.policy.resolve(container.md(), context);
            if (!field.allowed() || field.action() == PrivacyAction.REMOVE) {
                // The scrubber refuses or drops it, so nothing under it is described.
                continue;
            }
            // Each side is described under the form its path declares, and no other.
            if (container.object() != null && !describePosition(container.object(),
                    prefix + container.name() + ".", context, found, undeclared)) {
                return false;
            }
            if (container.element() != null && !describePosition(container.element(),
                    prefix + container.name() + "[].", context, found, undeclared)) {
                return false;
            }
        }
        return true;
    }

    /**
     * The named source's chainable fields over the response body, for a payload of that source. The body, not
     * {@code SourceTree.of(payload)}, which nests it under {@code body}, is what the declared paths address. A
     * payload of another source, or a source this engine holds no catalogue for, gives a view with no fields: the
     * class path must not answer for a record this engine owns. Any other record is the delegate's to decide.
     */
    @Override
    public Optional<ChainableView> chainableView(String sourceName, Object record) {
        if (!(record instanceof ConfiguredJsonPayload payload)) {
            return Optional.empty();
        }
        ConfiguredJsonSource source = sourceName == null || !sourceName.equals(payload.sourceName())
                ? null : sources.get(sourceName);
        return Optional.of(new ChainableView(source == null ? List.of() : source.chainableFields(), payload.body()));
    }

    /**
     * The response body as it arrived, read with the named source's catalogue. A payload of another source, or one
     * this engine holds no catalogue for, gives a view with no fields, as {@link #chainableView} does.
     */
    @Override
    public Optional<RecordView> recordView(String sourceName, Object record) {
        if (!(record instanceof ConfiguredJsonPayload payload)) {
            return Optional.empty();
        }
        ConfiguredJsonFieldMetadataResolver resolver = sourceName == null || !sourceName.equals(payload.sourceName())
                ? null : resolvers.get(sourceName);
        if (resolver == null) {
            return Optional.of(new RecordView(payload.body(), ConfiguredJsonPayload.class, type -> List.of(),
                    Optional.empty()));
        }
        return Optional.of(new RecordView(payload.body(), ConfiguredJsonPayload.class, resolver,
                subjectValue(payload.body(), resolver.compiled()).map(NumberText::of)));
    }

    /** The scalar at the source's subject path, if the response holds one. */
    private static Optional<tools.jackson.databind.JsonNode> subjectValue(ObjectNode body,
                                                                          ConfiguredJsonPaths.Compiled plan) {
        tools.jackson.databind.JsonNode value = body;
        for (String name : plan.subjectPath()) {
            value = value != null && value.isObject() ? value.get(name) : null;
        }
        return Optional.ofNullable(value).filter(v -> !v.isNull() && !v.isContainer());
    }

    private static FieldProtection withPath(FieldProtection f, String path) {
        return new FieldProtection(path, f.protection(), f.valueNamespace(), f.keyNamespace());
    }

    /**
     * One flat catalogue described by the core describer. A nested catalogue has no identifier of its
     * own and inherits its subject, so a stand-in identifier gives it one, and is dropped from the result.
     *
     * @param asList describe each property as the elements of a list rather than as one value
     */
    private Optional<ModelDescription> describeCatalogue(List<FieldMetadata> fields, boolean asList,
                                                          PrivacyContext context) {
        List<FieldMetadata> shaped = new ArrayList<>();
        boolean hasSubject = false;
        for (FieldMetadata md : fields) {
            hasSubject |= md.internalIdentifier();
            shaped.add(asList ? new FieldMetadata(md.fieldName(), md.identifier(), md.subjectRole(),
                    md.classifications(), md.namespace(), md.suggestedAction(), md.subjectField(),
                    md.nonSensitiveReason(), List.class, md.valueType()) : md);
        }
        if (!hasSubject) {
            shaped.add(new FieldMetadata(SUBJECT_STAND_IN, true, FieldMetadata.SELF, List.of(),
                    PrivacyNamespace.NONE, null, "", null, String.class, null));
        }
        FieldMetadataResolver flat = new FlatResolver(shaped);
        Optional<ModelDescription> described = new JsonTreeScrubbingEngine(flat, policy, synthetics, tokens)
                .describe(ObjectNode.class, context, false);
        return described.map(d -> new ModelDescription(
                d.fields().stream().filter(f -> !f.path().startsWith(SUBJECT_STAND_IN)).toList(),
                d.undeclared()));
    }

    /** One flat list of fields for any type, which is all the core describer asks of a configured source. */
    private record FlatResolver(List<FieldMetadata> fields) implements FieldMetadataResolver {
        @Override
        public List<FieldMetadata> resolve(Class<?> type) {
            return fields;
        }

        @Override
        public boolean exposed(Class<?> type) {
            return true;
        }

        @Override
        public boolean descendable(Class<?> type) {
            return false;
        }
    }

    /** Distinct from {@code UNCLASSIFIED_STRUCTURE} and {@code UNKNOWN_FIELD}: a reviewed leaf got a structure. */
    static final String LEAF_CODE = "NESTED_LEAF_NOT_SCALAR";

    /** A reviewed object position got something that is not an object, or an array holding one. */
    static final String STRUCTURE_CODE = "NESTED_FIELD_NOT_STRUCTURED";

    /**
     * Refuses a response whose shape disagrees with the declared paths, before the engine scrubs anything, so
     * the refusal is the shape code and not core's. Its path goes to the caller, who may see the source only
     * under an alias, so it never starts with the source's name. A value under an undeclared key is left to core. A null
     * where a path descends is accepted. A leaf directly under the root whose policy is {@code REMOVE} is
     * dropped whatever it receives, so it is not walked.
     */
    private void checkShape(ConfiguredJsonPayload payload, ConfiguredJsonPaths.Compiled plan,
                            PrivacyContext context) {
        ObjectNode body = payload.body();
        Set<String> removed = new java.util.HashSet<>();
        for (ConfiguredJsonPaths.Member member : plan.root().members()) {
            if (member instanceof ConfiguredJsonPaths.Leaf leaf && body.has(leaf.name())
                    && policy.resolve(leaf.md(), context).action() == PrivacyAction.REMOVE) {
                removed.add(leaf.name());
            }
        }
        ObjectNode walked = body;
        if (!removed.isEmpty()) {
            walked = body.objectNode();
            for (Map.Entry<String, tools.jackson.databind.JsonNode> e : body.properties()) {
                if (!removed.contains(e.getKey())) {
                    walked.set(e.getKey(), e.getValue());
                }
            }
        }
        // For the message only, which stays on the operator's side; the caller is sent the code and the path.
        String named = " (source " + payload.sourceName() + ")";
        JsonPathCoverage.walk(walked, plan.set(), new JsonPathCoverage.Visitor() {
            @Override
            public boolean mismatch(CharSequence location, JsonPathCoverage.Shape shape) {
                switch (shape) {
                    case OBJECT_WHERE_SCALAR, ARRAY_HOLDING_OBJECT -> throw new PrivacyRefusedException(LEAF_CODE,
                            location.toString(), "a field declared as a scalar or an array of scalars carries a"
                            + " structure; the catalogue is stale against the wire shape" + named);
                    case SCALAR_WHERE_CONTAINER -> throw new PrivacyRefusedException(STRUCTURE_CODE,
                            location.toString(), "a field declared as an object or an array of objects carries"
                            + " a scalar; the catalogue no longer matches the wire shape" + named);
                    default -> { }
                }
                return false;
            }

            @Override
            public boolean uncovered(CharSequence location, boolean underUndeclaredKey) {
                // Under an undeclared key, core refuses or applies the profile's setting. Anywhere else a
                // declared position got a form no path declares (an array where only the object's keys are
                // declared, or the reverse, or an object inside an array of arrays): core would apply the
                // position's own policy to it, which is not a classification.
                if (!underUndeclaredKey) {
                    throw new PrivacyRefusedException(STRUCTURE_CODE, location.toString(),
                            "a field declared as an object or an array of objects carries a different shape;"
                                    + " the catalogue no longer matches the wire shape" + named);
                }
                return false;
            }
        });
    }

    /**
     * What no answer of the call may show of a configured response: every value its catalogue classifies, and
     * every scalar at a position whose shape differs from the declared one, a removed root field included. A key
     * no path declares is left out, unless it is below such a position. A payload with no catalogue gives every
     * scalar. A response over the engine's caps has no complete set, so it is refused with the engine's code.
     * Any other record is the delegate's to answer for.
     */
    @Override
    public Optional<Set<String>> prohibitedValues(String sourceName, Object record) {
        if (!(record instanceof ConfiguredJsonPayload payload)) {
            return javaFirst.prohibitedValues(sourceName, record);
        }
        // The engine's caps first: nothing below is bounded on its own.
        JsonNode body = SourceTree.of(payload.body());
        Set<String> out = new HashSet<>();
        // The catalogue scrub uses, the one the payload names, whatever the adapter is called.
        ConfiguredJsonFieldMetadataResolver resolver = resolvers.get(payload.sourceName());
        if (resolver == null) {
            SourceValues.addScalars(body, out);
            return Optional.of(out);
        }
        out.addAll(SourceValues.prohibited(body, resolver));
        JsonPathCoverage.walk(body, resolver.compiled().set(), new JsonPathCoverage.Visitor() {
            @Override
            public boolean mismatch(CharSequence location, JsonPathCoverage.Shape shape, JsonNode node) {
                SourceValues.addScalars(node, out);
                return false;
            }

            @Override
            public boolean uncovered(CharSequence location, boolean underUndeclaredKey, JsonNode node) {
                if (!underUndeclaredKey) {
                    SourceValues.addScalars(node, out);
                }
                return false;
            }
        });
        return Optional.of(out);
    }

    /**
     * Scrubs the body. A subject nested below the root is invisible to core outside its own object, so its
     * value is copied to a reserved root key for the call and dropped from the result: the key never reaches
     * the output, the dispositions or a refusal.
     */
    private static ScrubResult scrubWithSubject(JsonTreeScrubbingEngine engine, ObjectNode body,
                                                ConfiguredJsonPaths.Compiled plan, PrivacyContext context) {
        if (!plan.hoist()) {
            return engine.scrub(body, context);
        }
        ObjectNode input = body.objectNode();
        subjectValue(body, plan).ifPresent(value -> input.set(ConfiguredJsonPaths.HOIST_KEY, value));
        input.setAll(body);
        ScrubResult scrubbed = engine.scrub(input, context);
        scrubbed.tree().remove(ConfiguredJsonPaths.HOIST_KEY);
        Map<String, PrivacyAction> dispositions = new TreeMap<>(scrubbed.dispositions());
        dispositions.remove("/" + ConfiguredJsonPaths.HOIST_KEY);
        return new ScrubResult(scrubbed.tree(), scrubbed.emitted(), dispositions);
    }

    /** Rewrites, in place, each exact number that is passed through to its plain form. */
    private static void showPlain(tools.jackson.databind.JsonNode node) {
        if (node instanceof ObjectNode object) {
            object.propertyNames().forEach(name -> {
                tools.jackson.databind.JsonNode value = object.get(name);
                if (value.isBigDecimal()) {
                    object.replace(name, plain(value));
                } else {
                    showPlain(value);
                }
            });
        } else if (node instanceof ArrayNode array) {
            for (int i = 0; i < array.size(); i++) {
                if (array.get(i).isBigDecimal()) {
                    array.set(i, plain(array.get(i)));
                } else {
                    showPlain(array.get(i));
                }
            }
        }
    }

    private static tools.jackson.databind.JsonNode plain(tools.jackson.databind.JsonNode number) {
        String text = NumberText.of(number);
        // A short form is left as it is. A number below 0.000001 is written with an exponent by the writer.
        return text.indexOf('E') < 0 ? DecimalNode.valueOf(new BigDecimal(text)) : number;
    }

    @Override
    public ScrubResult scrub(Object source, PrivacyContext context) {
        if (source instanceof ConfiguredJsonPayload payload) {
            JsonTreeScrubbingEngine engine = engines.get(payload.sourceName());
            ConfiguredJsonFieldMetadataResolver resolver = resolvers.get(payload.sourceName());
            if (engine == null || resolver == null) {
                // Reachable only if a payload's source name was never part of the
                // catalogue this engine was built from -- never from configuration,
                // since every configured adapter and this engine are built from the
                // same parsed sources together.
                throw new PrivacyRefusedException("UNKNOWN_CONFIGURED_SOURCE", "$",
                        "no reviewed catalogue is registered for source " + payload.sourceName());
            }

            ConfiguredJsonPaths.Compiled plan = resolver.compiled();
            if (plan.hoist() && payload.body().has(ConfiguredJsonPaths.HOIST_KEY)) {
                // Neither the key nor what it holds is named: the key is reserved, not configured.
                throw new PrivacyRefusedException("CONFIGURED_JSON_RESERVED_KEY", "$",
                        "the response of source " + payload.sourceName() + " carries a key this connector reserves");
            }
            checkShape(payload, plan, context);

            ScrubResult scrubbed = scrubWithSubject(engine, payload.body(), plan, context);
            Set<String> prohibited = SourceValues.prohibited(payload.body(), resolver);
            showPlain(scrubbed.tree());
            ValidationResult check = leakCheck.validate(scrubbed.tree(), prohibited, scrubbed.emitted(), context);
            if (!check.valid()) {
                Violation first = check.violations().get(0);
                // The validator walked the scrubbed tree, which can hold payload keys the
                // catalogue never declared; only declared segments may reach the path.
                throw new PrivacyRefusedException(first.code(),
                        RefusalPaths.redact(first.path(), scrubbed.dispositions().keySet()),
                        "raw-value leak check failed for configured source " + payload.sourceName() + ": "
                                + check.violations().size()
                                + " violation(s)");
            }
            return scrubbed;
        }
        return javaFirst.scrub(source, context);
    }
}
