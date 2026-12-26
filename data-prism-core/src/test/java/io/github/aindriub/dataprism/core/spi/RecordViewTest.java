package io.github.aindriub.dataprism.core.spi;

import io.github.aindriub.dataprism.core.model.FieldMetadata;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.node.JsonNodeFactory;
import tools.jackson.databind.node.ObjectNode;

import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;

class RecordViewTest {

    private static final ObjectNode TREE = JsonNodeFactory.instance.objectNode().put("name", "Raw Quillfeather");

    @Test
    void printsNoRawValue() {
        RecordView view = new RecordView(TREE, ObjectNode.class, type -> List.of(), Optional.of("SUBJECT-RAW-9"));

        assertThat(view.toString()).doesNotContain("Raw Quillfeather", "SUBJECT-RAW-9");
        assertThat(new EntityCorrelationService.SourceRecord("alias", new Object(), Optional.of(view)).view().toString())
                .doesNotContain("Raw Quillfeather", "SUBJECT-RAW-9");
    }

    @Test
    void rootFieldsAreTheResolversAnswerForTheType() {
        FieldMetadata declared = FieldMetadata.unannotated("name");
        RecordView view = new RecordView(TREE, ObjectNode.class,
                type -> type == ObjectNode.class ? List.of(declared) : List.of(), Optional.empty());

        assertThat(view.rootFields()).containsExactly(declared);
    }
}
