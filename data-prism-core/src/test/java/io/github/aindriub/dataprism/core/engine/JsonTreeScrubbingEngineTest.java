package io.github.aindriub.dataprism.core.engine;

import tools.jackson.databind.node.ObjectNode;
import io.github.aindriub.dataprism.annotations.DataClassification;
import io.github.aindriub.dataprism.annotations.PrivacyAction;
import io.github.aindriub.dataprism.annotations.PrivacyNamespace;
import io.github.aindriub.dataprism.core.model.FieldMetadata;
import io.github.aindriub.dataprism.core.model.PrivacyContext;
import io.github.aindriub.dataprism.core.model.PrivacyScopeType;
import io.github.aindriub.dataprism.core.model.PseudonymisationVersion;
import io.github.aindriub.dataprism.core.policy.PrivacyProfile;
import io.github.aindriub.dataprism.core.policy.ProfilePrivacyPolicyResolver;
import io.github.aindriub.dataprism.core.refusal.PrivacyRefusedException;
import io.github.aindriub.dataprism.core.spi.FieldMetadataResolver;
import io.github.aindriub.dataprism.core.spi.SyntheticValueSource;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class JsonTreeScrubbingEngineTest {

    /**
     * Deterministic, distinct per subject, and deliberately not echoing the
     * subject id — a stub that embedded it would make "no raw identifier
     * survives" pass or fail for the wrong reason.
     */
    private static final SyntheticValueSource FAKE_SYNTHETICS =
            (subjectId, namespace, context) ->
                    "synthetic:" + namespace + ":" + Integer.toHexString(subjectId.hashCode());

    private final PrivacyContext context = new PrivacyContext("CASE-1", PrivacyScopeType.CASE,
            "DEFAULT", "test", Instant.parse("2030-01-01T00:00:00Z"),
            PseudonymisationVersion.HMAC_SHA256_V1);

    /** Mirrors the shipped DEFAULT profile closely enough to exercise precedence. */
    private static final PrivacyProfile DEFAULT_PROFILE = new PrivacyProfile("DEFAULT",
            PrivacyProfile.UnclassifiedBehaviour.FAIL_REQUEST,
            Map.of(DataClassification.PII, PrivacyProfile.ClassificationRule.of(PrivacyAction.SYNTHESIZE),
                    DataClassification.CONTACT, PrivacyProfile.ClassificationRule.of(PrivacyAction.REDACT),
                    DataClassification.CONFIDENTIAL, PrivacyProfile.ClassificationRule.of(PrivacyAction.REMOVE)));

    private final JsonTreeScrubbingEngine engine = new JsonTreeScrubbingEngine(
            new DefaultFieldMetadataResolver(),
            new ProfilePrivacyPolicyResolver(Map.of("DEFAULT", DEFAULT_PROFILE)),
            FAKE_SYNTHETICS);

    @Test
    @DisplayName("each action is applied and the raw values do not survive")
    void appliesEachAction() {
        var source = new ScrubbingFixtures.Declared(
                "subject-1", "Patrick Murphy", "patrick@example.invalid", "internal note", "ACTIVE");

        ObjectNode out = engine.scrub(source, context).tree();

        assertThat(out.get("fullName").asString())
                .isEqualTo(FAKE_SYNTHETICS.syntheticValue("subject-1", PrivacyNamespace.PERSON_NAME, context));
        assertThat(out.get("contact").asString()).isEqualTo(JsonTreeScrubbingEngine.REDACTED);
        assertThat(out.has("note")).as("REMOVE drops the field entirely").isFalse();
        assertThat(out.get("state").asString()).as("declared non-sensitive passes through").isEqualTo("ACTIVE");
        assertThat(out.toString())
                .doesNotContain("Patrick Murphy")
                .doesNotContain("patrick@example.invalid")
                .doesNotContain("internal note");
    }

    @Test
    @DisplayName("the correlation identifier is never emitted")
    void dropsInternalIdentifier() {
        var source = new ScrubbingFixtures.Declared(
                "subject-1", "Patrick Murphy", "patrick@example.invalid", "note", "ACTIVE");

        ObjectNode out = engine.scrub(source, context).tree();

        assertThat(out.has("subjectRef")).isFalse();
        assertThat(out.toString()).doesNotContain("subject-1");
    }

    @Test
    @DisplayName("an unclassified field is refused, not passed through")
    void failsClosedOnUndeclaredField() {
        var source = new ScrubbingFixtures.Undeclared(
                "subject-1", "Patrick Murphy", "patrick@example.invalid", "ACTIVE");

        assertThatThrownBy(() -> engine.scrub(source, context))
                .isInstanceOf(PrivacyRefusedException.class)
                .extracting(e -> ((PrivacyRefusedException) e).code())
                .isEqualTo("UNDECLARED_FIELD");
    }

    @Test
    @DisplayName("the fail-closed test is measuring the annotation, not something else")
    void failClosedTestIsNotVacuous() {
        // Undeclared differs from Declared only by the missing @SensitiveData on
        // `contact`. If this passes while the test above fails, the check is real.
        var declared = new ScrubbingFixtures.Declared(
                "subject-1", "Patrick Murphy", "patrick@example.invalid", "note", "ACTIVE");

        assertThat(engine.scrub(declared, context)).isNotNull();
    }

    @Test
    @DisplayName("two subjects in one record get two different pseudonyms")
    void distinctSubjectsDoNotMerge() {
        var source = new ScrubbingFixtures.TwoSubjects(
                "app-1", "guarantor-9", "Patrick Murphy", "Aoife Byrne");

        ObjectNode out = engine.scrub(source, context).tree();

        // The failure this guards against is not a leak: it is the model being
        // told two people are one person. See docs/design-review.md A1.
        assertThat(out.get("applicantName").asString()).isNotEqualTo(out.get("guarantorName").asString());
        assertThat(out.get("guarantorName").asString()).isEqualTo(
                FAKE_SYNTHETICS.syntheticValue("guarantor-9", PrivacyNamespace.PERSON_NAME, context));
    }

    @Test
    @DisplayName("a SYNTHESIZE field whose subjectField names a sibling still resolves")
    void resolvesSubjectFieldNamingASibling() {
        // Regression check for the OwnerScope bundling: guarantorName's
        // subjectField ("guarantorRef") names a field on the same object
        // rather than the type's own @InternalIdentifier, so resolving it
        // needs the parent node and sibling metadata the record now carries.
        var source = new ScrubbingFixtures.TwoSubjects(
                "app-1", "guarantor-9", "Patrick Murphy", "Aoife Byrne");

        ObjectNode out = engine.scrub(source, context).tree();

        assertThat(out.get("guarantorName").asString()).isEqualTo(
                FAKE_SYNTHETICS.syntheticValue("guarantor-9", PrivacyNamespace.PERSON_NAME, context));
    }

    @Test
    @DisplayName("a type not approved for exposure is refused, with no class name in the path")
    void refusesUnexposedType() {
        assertThatThrownBy(() -> engine.scrub(new ScrubbingFixtures.NotExposed("x", "y"), context))
                .isInstanceOfSatisfying(PrivacyRefusedException.class, refused -> {
                    assertThat(refused.code()).isEqualTo("MODEL_NOT_EXPOSED");
                    assertThat(refused.path()).isEqualTo("$");
                });
    }

    @Test
    @DisplayName("a source that does not read as an object is refused, with no class name in the path")
    void refusesNonObject() {
        FieldMetadataResolver everything = new FieldMetadataResolver() {
            @Override
            public List<FieldMetadata> resolve(Class<?> type) {
                return List.of();
            }

            @Override
            public boolean exposed(Class<?> type) {
                return true;
            }
        };
        var open = new JsonTreeScrubbingEngine(everything,
                new ProfilePrivacyPolicyResolver(Map.of("DEFAULT", DEFAULT_PROFILE)), FAKE_SYNTHETICS);

        assertThatThrownBy(() -> open.scrub(SourceTree.newArray(), context))
                .isInstanceOfSatisfying(PrivacyRefusedException.class, refused -> {
                    assertThat(refused.code()).isEqualTo("NOT_AN_OBJECT");
                    assertThat(refused.path()).isEqualTo("$");
                });
    }

    /**
     * What each constructor call in the main code passes as the path, by file. A path goes to the client, so it
     * may hold no source, model or adapter name. Add an entry only after checking what the expression can hold.
     */
    private static final Map<String, Set<String>> REVIEWED_PATHS = Map.ofEntries(
            // Always "$".
            Map.entry("SourceLabels.java", Set.of("\"$\"")),
            Map.entry("SourceSelection.java", Set.of("\"$\"")),
            Map.entry("LegacyOversightStateException.java", Set.of("\"$\"")),
            Map.entry("ClusterOperationRefusedException.java", Set.of("\"$\"")),
            Map.entry("ClusterLockTimeoutException.java", Set.of("\"$\"")),
            Map.entry("SourceFanOut.java", Set.of("\"$\"")),
            // The position inside the record or body: declared names, "<undeclared>" and indices, from "$".
            Map.entry("ConfiguredJsonScrubbingEngine.java", Set.of("\"$\"", "location.toString()",
                    "RefusalPaths.redact(first.path(), scrubbed.dispositions().keySet())")),
            Map.entry("SourceModels.java", Set.of("\"$\"", "path")),
            Map.entry("SourceRecordWalker.java", Set.of("\"$\"", "pos.path()")),
            Map.entry("Generalizer.java", Set.of("path")),
            // "field" is the subject field a model names, a field name and not a model name.
            Map.entry("JsonTreeScrubbingEngine.java", Set.of("\"$\"", "path", "fieldPath", "field")),
            // The caller's own entity type, the fixed words "link", "items" and "links" (the batch and bulk arguments), or positions.
            Map.entry("DefaultContextOrchestrator.java", Set.of("\"$\"", "path", "\"link\"", "\"items\"", "\"links\"",
                    "request.entityType()",
                    "RefusalPaths.redact(withoutSourceIndex(violations.get(0).path()), declared)",
                    "RefusalPaths.redact(violations.get(0).path(), s.result().dispositions().keySet())")),
            Map.entry("AuditedRefusalException.java", Set.of("original.path()", "entityType")),
            // A privacy namespace.
            Map.entry("ValueTokenSource.java", Set.of("namespace.name()")));

    @Test
    @DisplayName("every refusal in the main code passes a path that was reviewed to hold no name (task 402)")
    void everyRefusalPathIsReviewed() throws IOException {
        Path start = Path.of("").toAbsolutePath();
        while (!Files.exists(start.resolve("mvnw"))) {
            start = start.getParent();
        }
        Path root = start;
        Map<String, Set<String>> found = new TreeMap<>();
        // Only the main sources of each module: a walk of the whole checkout meets folders other builds delete.
        List<String> modules = new ArrayList<>(Pattern.compile("<module>([^<]+)</module>")
                .matcher(Files.readString(root.resolve("pom.xml"))).results().map(m -> m.group(1).strip()).toList());
        modules.add("load-test"); // a standalone project, not a module of the root pom
        List<Path> sources = new ArrayList<>();
        for (String module : modules) {
            Path main = root.resolve(module).resolve("src/main/java");
            if (Files.isDirectory(main)) {
                try (Stream<Path> files = Files.walk(main)) {
                    files.filter(file -> file.toString().endsWith(".java")).forEach(sources::add);
                }
            }
        }
        Pattern subclass = Pattern.compile("(final )?(?:static final )?class \\w+ extends PrivacyRefusedException");
        for (Path file : sources) {
            String code = Files.readString(file);
            Matcher extending = subclass.matcher(code);
            boolean isSubclass = extending.find();
            if (isSubclass) {
                assertThat(extending.group()).as("a subclass this test does not follow").contains("final ");
            }
            Matcher call = Pattern.compile(isSubclass ? "new PrivacyRefusedException\\(|\\bsuper\\("
                    : "new PrivacyRefusedException\\(").matcher(code);
            while (call.find()) {
                found.computeIfAbsent(file.getFileName().toString(), name -> new TreeSet<>())
                        .add(secondArgument(code, call.end()));
            }
        }
        assertThat(found).isEqualTo(REVIEWED_PATHS);
    }

    /** The second argument of a call, given the index just after its opening parenthesis. */
    private static String secondArgument(String code, int from) {
        int depth = 0;
        int start = -1;
        for (int i = from; i < code.length(); i++) {
            char c = code.charAt(i);
            if (c == '"') {
                for (i++; code.charAt(i) != '"'; i++) {
                    if (code.charAt(i) == '\\') {
                        i++;
                    }
                }
            } else if (c == '(' || c == '[' || c == '{') {
                depth++;
            } else if (depth > 0 && (c == ')' || c == ']' || c == '}')) {
                depth--;
            } else if (depth == 0 && (c == ',' || c == ')')) {
                if (start >= 0) {
                    return code.substring(start, i).strip().replaceAll("\\s+", " ");
                }
                start = i + 1;
            }
        }
        throw new AssertionError("no second argument");
    }

    @Test
    @DisplayName("a refusal never carries the value that caused it")
    void refusalCarriesNoValue() {
        var source = new ScrubbingFixtures.Undeclared(
                "subject-1", "Patrick Murphy", "patrick@example.invalid", "ACTIVE");

        assertThatThrownBy(() -> engine.scrub(source, context))
                .hasMessageNotContaining("patrick@example.invalid")
                .hasMessageNotContaining("Patrick Murphy");
    }
}
