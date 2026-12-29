package io.github.aindriub.dataprism.validation;

import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.JsonNodeFactory;
import tools.jackson.databind.node.ObjectNode;
import tools.jackson.databind.node.StringNode;

import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Where the scan stops, and which property names it keeps out of a path. */
class ScannerWalkTest {

    private static final String EMAIL = "nobody@example.invalid";

    private final SensitiveDataScanner scanner = new SensitiveDataScanner();

    private static ObjectNode object() {
        return JsonNodeFactory.instance.objectNode();
    }

    private static ArrayNode emails(int count) {
        ArrayNode out = JsonNodeFactory.instance.arrayNode();
        for (int i = 0; i < count; i++) {
            out.add("person" + i + "@example.invalid");
        }
        return out;
    }

    @Test
    void theSmallestBudgetIsOneCharacter() {
        assertThat(new SensitiveDataScanner(1).scan(StringNode.valueOf("x")).complete()).isTrue();
        assertThatThrownBy(() -> new SensitiveDataScanner(0)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void aTextThatUsesTheWholeBudgetIsReadAndOneCharacterMoreIsNot() {
        JsonNode text = StringNode.valueOf(EMAIL);

        ScanReport whole = new SensitiveDataScanner(EMAIL.length()).scan(text);
        ScanReport oneShort = new SensitiveDataScanner(EMAIL.length() - 1).scan(text);

        assertThat(whole.complete()).isTrue();
        assertThat(whole.matches()).hasSize(1);
        assertThat(oneShort.complete()).isFalse();
    }

    private static JsonNode nested(int levels, boolean inArrays) {
        JsonNode out = StringNode.valueOf(EMAIL);
        for (int i = 0; i < levels; i++) {
            if (inArrays) {
                out = JsonNodeFactory.instance.arrayNode().add(out);
            } else {
                out = object().set("a", out);
            }
        }
        return out;
    }

    @Test
    void sixteenLevelsAreReadAndTheSeventeenthMakesTheScanIncomplete() {
        for (boolean inArrays : new boolean[] {false, true}) {
            ScanReport deepest = scanner.scan(nested(16, inArrays));
            ScanReport beyond = scanner.scan(nested(17, inArrays));

            assertThat(deepest.complete()).isTrue();
            assertThat(deepest.matches()).hasSize(1);
            assertThat(beyond.complete()).isFalse();
            assertThat(beyond.matches()).isEmpty();
        }
    }

    @Test
    void everyKindOfIdentifierInOneTextIsReported() {
        assertThat(scanner.scan(StringNode.valueOf(EMAIL + " 000-00-0000")).matches())
                .extracting(SensitiveMatch::detectionMethod).containsExactly("ssn", "email");
    }

    @Test
    void theMatchCapHoldsInsideOneText() {
        ArrayNode texts = emails(63).add(EMAIL + " 000-00-0000");

        assertThat(scanner.scan(texts).matches()).hasSize(64);
    }

    @Test
    void theValueUnderTheNameThatReachesTheCapIsNotRead() {
        int[] reads = {0};
        ArrayNode under = new ArrayNode(JsonNodeFactory.instance) {
            @Override
            public int size() {
                reads[0]++;
                return super.size();
            }
        };
        ObjectNode response = object();
        for (int i = 0; i < 63; i++) {
            response.put("person" + i + "@example.invalid", "ok");
        }
        response.set("person63@example.invalid", under);

        ScanReport report = scanner.scan(response);

        assertThat(report.matches()).hasSize(64);
        assertThat(reads[0]).isZero();
    }

    @Test
    void noNameIsLookedAtAfterTheCapIsReached() {
        ObjectNode response = object();
        response.set("list", emails(64));
        response.put("later", "ok");
        List<String> asked = new ArrayList<>();

        scanner.scan(response, value -> false, name -> {
            asked.add(name);
            return false;
        });

        assertThat(asked).containsExactly("list");
    }

    @Test
    void onlyANameADetectorMatchesIsFlagged() {
        assertThat(scanner.flagsPropertyName(EMAIL)).isTrue();
        assertThat(scanner.flagsPropertyName("contact")).isFalse();
        assertThat(scanner.flagsPropertyName(" ")).isFalse();
        assertThat(scanner.flagsPropertyName(null)).isFalse();
    }

    @Test
    void aBlankNameAndAnExemptNameStayInThePath() {
        ObjectNode response = object();
        response.put(" ", "one@example.invalid");
        response.put("issued@example.invalid", "two@example.invalid");

        ScanReport report = scanner.scan(response, "issued@example.invalid"::equals);

        assertThat(report.matches()).extracting(SensitiveMatch::path)
                .containsExactly("$. ", "$.issued@example.invalid");
    }
}
