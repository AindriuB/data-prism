package io.github.aindriub.dataprism.core.engine;

import io.github.aindriub.dataprism.annotations.DataClassification;
import io.github.aindriub.dataprism.annotations.InternalIdentifier;
import io.github.aindriub.dataprism.annotations.LlmExposedModel;
import io.github.aindriub.dataprism.annotations.NonSensitive;
import io.github.aindriub.dataprism.annotations.PrivacyAction;
import io.github.aindriub.dataprism.annotations.PrivacyNamespace;
import io.github.aindriub.dataprism.annotations.SensitiveData;
import io.github.aindriub.dataprism.annotations.SubjectIdentifier;
import io.github.aindriub.dataprism.core.model.FieldMetadata;
import io.github.aindriub.dataprism.core.spi.FieldMetadataResolver;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;

/** The guards on whose value a position is, and on how deep arrays are read. */
class ComparableValuesMutantsTest {

    private static final DefaultFieldMetadataResolver RESOLVER = new DefaultFieldMetadataResolver();

    @LlmExposedModel
    record Loan(
            @InternalIdentifier String customerId,
            @SubjectIdentifier(role = "guarantor") String guarantorId,
            @SensitiveData(classifications = DataClassification.PII, namespace = PrivacyNamespace.PERSON_NAME,
                    suggestedAction = PrivacyAction.REDACT, subject = "guarantorId") String guarantorName,
            @SensitiveData(classifications = DataClassification.PII, namespace = PrivacyNamespace.PERSON_NAME,
                    suggestedAction = PrivacyAction.REDACT, subject = "undeclared") String orphan) {
    }

    @LlmExposedModel
    record Nest(Nest next, @NonSensitive(reason = "reviewed") List<List<String>> lines) {
    }

    private static List<String> compared(String body, Optional<String> subject) {
        return ComparableValues.of(JsonMapper.shared().readTree(body.replace('\'', '"')), Loan.class, RESOLVER,
                        subject, Optional.empty())
                .stream().filter(v -> v.compared() != null).map(v -> v.path() + "=" + v.compared()).toList();
    }

    // Only a declared field says whose a value is: a key from the payload does not.
    @Test
    void aSubjectFieldThatTheModelDoesNotDeclareMakesNothingTheRecordsOwn() {
        assertThat(compared("{'customerId':'C-1','orphan':'Cal','undeclared':'C-1'}", Optional.empty())).isEmpty();
    }

    @Test
    void aBlankSubjectIsNoneAndSoMatchesNoBlankSibling() {
        String own = "{'customerId':' ','guarantorId':' ','guarantorName':'Bea'}";
        String stated = "{'customerId':'C-1','guarantorId':' ','guarantorName':'Bea'}";

        assertThat(compared(own, Optional.empty())).isEmpty();
        assertThat(compared(stated, Optional.of(" "))).isEmpty();
    }

    @LlmExposedModel
    record Plain(@InternalIdentifier String id, @NonSensitive(reason = "reviewed") String note) {
    }

    @Test
    void theTreeIsNotBuiltForARecordWithNoSubjectFieldAndNoNesting() {
        var fields = ComparableValues.ownRootFields(() -> {
            throw new AssertionError("the tree was read");
        }, Plain.class, RESOLVER, Optional.empty(), Optional.empty());

        assertThat(fields).extracting(FieldMetadata::fieldName).containsExactly("id", "note");
    }

    // A nested field is left out when this record holds an object in it, also where no field names a subject.
    @Test
    void aRecordWhoseEveryFieldIsNestedStillHasItsTreeRead() {
        var fields = ComparableValues.ownRootFields(
                () -> JsonMapper.shared().readTree("{\"inner\":{}}"), Outer.class, RESOLVER,
                Optional.empty(), Optional.empty());

        assertThat(fields).isEmpty();
    }

    @LlmExposedModel
    record Outer(Plain inner) {
    }

    // The resolver is an extension point: a name it gives twice is still a declared field.
    @Test
    void aFieldThatAResolverNamesTwiceStillSaysWhoseAValueIs() {
        FieldMetadataResolver twice = new FieldMetadataResolver() {
            @Override
            public List<FieldMetadata> resolve(Class<?> type) {
                List<FieldMetadata> fields = new java.util.ArrayList<>(RESOLVER.resolve(type));
                fields.add(fields.get(1));
                return fields;
            }

            @Override
            public String internalIdentifierField(Class<?> type) {
                return RESOLVER.internalIdentifierField(type);
            }
        };

        var values = ComparableValues.of(
                JsonMapper.shared().readTree("{\"customerId\":\"C-1\",\"guarantorId\":\"C-1\",\"guarantorName\":\"Ann\"}"),
                Loan.class, twice, Optional.empty(), Optional.empty());

        assertThat(values).extracting(ComparableValues.Value::compared).contains("Ann");
    }

    /** {@code lines} held in this many arrays, under this many objects. */
    private static List<String> read(int objects, int arrays) {
        ObjectNode root = JsonMapper.shared().createObjectNode();
        ObjectNode at = root;
        for (int i = 0; i < objects; i++) {
            at = at.putObject("next");
        }
        ArrayNode array = at.putArray("lines");
        for (int i = 1; i < arrays; i++) {
            array = array.addArray();
        }
        array.add("deep");
        return ComparableValues.of(root, Nest.class, RESOLVER, Optional.empty(), Optional.empty())
                .stream().map(ComparableValues.Value::text).toList();
    }

    // The engine scrubs depth 0 to 16 and refuses the next, and an array inside an array is a level.
    @Test
    void arraysAreReadAsDeepAsTheEngineGoesAndNoFurther() {
        assertThat(read(0, 16)).containsExactly("deep");
        assertThat(read(0, 17)).isEmpty();
        assertThat(read(5, 11)).containsExactly("deep");
        assertThat(read(5, 12)).isEmpty();
        // A list on the deepest object is still read.
        assertThat(read(16, 1)).containsExactly("deep");
    }
}
