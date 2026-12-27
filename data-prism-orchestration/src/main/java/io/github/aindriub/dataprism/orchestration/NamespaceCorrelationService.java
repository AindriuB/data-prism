package io.github.aindriub.dataprism.orchestration;

import io.github.aindriub.dataprism.annotations.PrivacyNamespace;
import io.github.aindriub.dataprism.core.model.ConsistencyFinding;
import io.github.aindriub.dataprism.core.spi.EntityCorrelationService;
import io.github.aindriub.dataprism.core.spi.FieldMetadataResolver;
import io.github.aindriub.dataprism.core.model.PrivacyContext;
import io.github.aindriub.dataprism.core.spi.RecordView;
import io.github.aindriub.dataprism.core.engine.ComparableValues;
import io.github.aindriub.dataprism.core.engine.SourceTree;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Correlates sources by semantic namespace.
 *
 * <p>Reads raw records, groups the values that belong to each record's own subject
 * by namespace, wherever they sit, and reports how the sources' sets of values
 * disagree without reporting what any of them said.
 */
public final class NamespaceCorrelationService implements EntityCorrelationService {

    /**
     * Namespaces where an abbreviation finding is allowed. These are the ones
     * whose values are names — a shortened form is a legitimate variant and
     * saying so is useful. For an identifier, "one value is a prefix of the
     * other" is a clue about the value itself, so it is never reported.
     */
    private static final Set<PrivacyNamespace> NAME_LIKE = Set.of(
            PrivacyNamespace.PERSON_NAME, PrivacyNamespace.PERSON_FIRST_NAME,
            PrivacyNamespace.PERSON_LAST_NAME, PrivacyNamespace.ORGANISATION_NAME);

    private final FieldMetadataResolver resolver;
    private final InstructionContentHeuristic instructions;

    public NamespaceCorrelationService(FieldMetadataResolver resolver) {
        this.resolver = Objects.requireNonNull(resolver, "resolver");
        this.instructions = new InstructionContentHeuristic();
    }

    @Override
    public List<ConsistencyFinding> correlate(List<SourceRecord> records, PrivacyContext context) {
        // namespace -> (source alias -> every value it holds, in the form it is compared by)
        Map<PrivacyNamespace, Map<String, Set<String>>> byNamespace = new LinkedHashMap<>();
        List<String> allSources = new ArrayList<>();
        List<ConsistencyFinding> findings = new ArrayList<>();

        for (SourceRecord source : records) {
            // Already resolved to a real name or a scope-local alias by the
            // caller: correlation compares and labels, it does not decide who
            // may see which. See SourceAliasing.
            String alias = source.sourceName();
            allSources.add(alias);
            // An engine's view wins: a record's class does not say which configured source it came from.
            Optional<RecordView> view = source.view();
            List<ComparableValues.Value> values = ComparableValues.of(
                    view.map(RecordView::tree).orElseGet(() -> SourceTree.of(source.record())),
                    view.<Class<?>>map(RecordView::type).orElseGet(() -> source.record().getClass()),
                    view.map(RecordView::resolver).orElse(resolver),
                    view.flatMap(RecordView::subject),
                    source.requestedId());

            Set<String> flagged = new HashSet<>();
            for (ComparableValues.Value value : values) {
                if (value.compared() != null) {
                    byNamespace.computeIfAbsent(value.namespace(), n -> new LinkedHashMap<>())
                            .computeIfAbsent(alias, a -> new LinkedHashSet<>())
                            .add(value.compared());
                }

                // The injection check is not correlation and does not share its
                // filter. Instruction text lives in free-text notes and comments,
                // which are precisely the fields that carry no namespace — a
                // heuristic that only looked at namespaced fields would miss the
                // place the problem actually occurs. Whose text it is does not
                // matter either.
                if (value.text() != null && !flagged.contains(value.path())) {
                    instructions.suspect(value.text()).ifPresent(reason -> {
                        flagged.add(value.path());
                        findings.add(new ConsistencyFinding(value.path(), value.namespace(),
                                ConsistencyFinding.Kind.SUSPECTED_INSTRUCTION_CONTENT,
                                List.of(List.of(alias)), 1, reason));
                    });
                }
            }
        }

        byNamespace.forEach((namespace, values) ->
                compare(namespace, values, allSources).ifPresent(findings::add));
        return List.copyOf(findings);
    }

    private Optional<ConsistencyFinding> compare(PrivacyNamespace namespace, Map<String, Set<String>> values,
                                                 List<String> allSources) {
        int distinct = (int) values.values().stream().flatMap(Set::stream).distinct().count();
        if (values.size() < 2) {
            // Only one source holds it, and others were asked: that is itself
            // worth saying, because a reader will otherwise assume all of them
            // agreed rather than that only one was able to answer.
            if (allSources.size() > 1) {
                return finding(namespace, ConsistencyFinding.Kind.MISSING_IN_SOME_SOURCES,
                        List.of(List.copyOf(values.keySet())), distinct,
                        "only " + values.size() + " of " + allSources.size() + " sources held a value");
            }
            return Optional.empty();
        }

        Map<Set<String>, List<String>> exact = new LinkedHashMap<>();
        values.forEach((source, set) -> exact.computeIfAbsent(set, v -> new ArrayList<>()).add(source));
        if (exact.size() == 1) {
            // Every source that held this field agreed, exactly, before scrubbing —
            // the only point at which that is knowable. Reported explicitly rather
            // than by silence: silence is indistinguishable from "never compared".
            return finding(namespace, ConsistencyFinding.Kind.CONSISTENT,
                    List.of(List.copyOf(values.keySet())), distinct,
                    "all sources holding this field agreed");
        }

        // Groups are emitted, values are not: a reader learns which systems agree
        // with each other and nothing about what they hold.
        List<List<String>> groups = exact.values().stream()
                .sorted(Comparator.comparingInt((List<String> g) -> g.size()).reversed())
                .map(List::copyOf)
                .toList();

        List<Set<String>> loose = values.values().stream()
                .map(set -> set.stream().map(ComparisonForm::of)
                        .collect(Collectors.toCollection(LinkedHashSet::new)))
                .collect(Collectors.toList());

        if (new HashSet<>(loose).size() == 1) {
            return finding(namespace, ConsistencyFinding.Kind.FORMATTING_ONLY, groups, distinct,
                    "same value written differently: case, spacing or accents");
        }

        if (NAME_LIKE.contains(namespace) && loose.stream().allMatch(set -> set.size() == 1)
                && allAbbreviations(loose.stream().flatMap(Set::stream)
                        .collect(Collectors.toCollection(LinkedHashSet::new)))) {
            return finding(namespace, ConsistencyFinding.Kind.ABBREVIATION, groups, distinct,
                    "one or more sources hold a shortened form of the same name");
        }

        Set<String> shared = new HashSet<>(loose.get(0));
        loose.forEach(shared::retainAll);
        if (!shared.isEmpty()) {
            return finding(namespace, ConsistencyFinding.Kind.PARTIAL_OVERLAP, groups, distinct,
                    "sources share a value, and not every value one holds is held by all");
        }

        return finding(namespace, ConsistencyFinding.Kind.INCONSISTENT, groups, distinct,
                "sources hold values that differ beyond formatting");
    }

    private static Optional<ConsistencyFinding> finding(PrivacyNamespace namespace, ConsistencyFinding.Kind kind,
                                                        List<List<String>> groups, int distinct, String detail) {
        return Optional.of(new ConsistencyFinding(namespace.name(), namespace, kind, groups, distinct, detail));
    }

    /**
     * Every distinct value abbreviates, or is abbreviated by, the longest one.
     * Anything that does not is a real disagreement, and one odd value out of
     * three must not be softened into "an abbreviation".
     */
    private static boolean allAbbreviations(Set<String> forms) {
        String longest = forms.stream().max(Comparator.comparingInt(String::length)).orElseThrow();
        return forms.stream().allMatch(form ->
                form.equals(longest) || ComparisonForm.abbreviates(form, longest));
    }
}
