package io.github.aindriub.dataprism.validation;

import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.DecimalNode;
import tools.jackson.databind.node.JsonNodeFactory;
import tools.jackson.databind.node.ObjectNode;

import java.math.BigDecimal;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;

/** A violation says how the value matched, whichever way it did. */
class RawValueLeakValidatorMutantsTest {

    private void assertExactMatch(JsonNode value, String raw) {
        ObjectNode response = JsonNodeFactory.instance.objectNode();
        response.set("amount", value);

        ValidationResult result = new RawValueLeakValidator().validate(response, Set.of(raw), Set.of(), null);

        assertThat(result.violations()).extracting(Violation::path, Violation::code, Violation::detectionMethod)
                .containsExactly(tuple("$.amount", "RAW_SOURCE_VALUE", "exact-match"));
    }

    @Test
    void aTextThatIsARawValue() {
        assertExactMatch(JsonNodeFactory.instance.stringNode("Ann Quill"), "Ann Quill");
    }

    @Test
    void aDecimalNumberWithTheTextOfARawValue() {
        assertExactMatch(DecimalNode.valueOf(new BigDecimal("1200.5")), "1200.5");
    }

    @Test
    void aDecimalNumberWithTheValueOfARawValueWrittenOtherwise() {
        assertExactMatch(DecimalNode.valueOf(new BigDecimal("1200.5")), "1200.50");
    }
}
