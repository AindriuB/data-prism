package io.github.aindriub.dataprism.orchestration.batch;

import io.github.aindriub.dataprism.orchestration.CollectionTruncationTest.Depot;
import io.github.aindriub.dataprism.orchestration.CollectionTruncationTest.Rig;
import io.github.aindriub.dataprism.orchestration.ContextRequest;
import io.github.aindriub.dataprism.orchestration.SourceResult;
import io.github.aindriub.dataprism.validation.SensitivePatternValidator;
import io.github.aindriub.dataprism.validation.ValidationResult;
import io.github.aindriub.dataprism.validation.Violation;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

import static io.github.aindriub.dataprism.orchestration.CollectionTruncationTest.delivery;
import static io.github.aindriub.dataprism.orchestration.batch.BatchRig.outcomes;
import static org.assertj.core.api.Assertions.assertThat;

/** The final scan reads the link and marker nodes of every item, and none leaves unless it did. */
@Timeout(60)
class EntityContextBatchLinksTest {

    /** Two items with links and a page marker each; {@code path} is reported on the second item's node. */
    @ParameterizedTest
    @CsvSource({
            "_links, COMBINATION, REFUSED VALIDATION_FAILED",
            "_truncated, COMBINATION, REFUSED VALIDATION_FAILED",
            "_links, SCAN_INCOMPLETE, DEFERRED RESPONSE_CAP",
            "_truncated, SCAN_INCOMPLETE, DEFERRED RESPONSE_CAP"})
    @DisplayName("a violation in the second item's link or marker node, or a cut, keeps its links and markers in")
    void theFinalScanReadsLinksAndMarkers(String node, String finding, String second) {
        Rig rig = new Rig().source("scan-api", delivery(12)).source("depot-api", new Depot("north"), "depot-ref");
        boolean incomplete = finding.equals("SCAN_INCOMPLETE");
        List<Set<String>> sealed = new ArrayList<>();
        rig.validators.add((response, prohibited, emitted, context) -> {
            List<Integer> at = new ArrayList<>();
            for (int i = 0; response.isArray() && i < response.size(); i++) {
                if (response.get(i).has(node)) {
                    at.add(i);
                }
            }
            if (at.size() < 2) {
                return ValidationResult.ok();
            }
            // The second item's links and page links, as the scan sees them.
            sealed.add(links(response.get(at.get(0))));
            sealed.add(links(response.get(at.get(1))));
            return ValidationResult.failed(List.of(incomplete
                    ? new Violation("$", SensitivePatternValidator.SCAN_INCOMPLETE, "test")
                    : new Violation("$[" + at.get(1) + "]." + node, finding, "test")));
        });

        BatchResponse response = rig.orchestrator().buildContexts(
                BatchRequest.of(List.of(ContextRequest.of("PARCEL", "subject-a"),
                        ContextRequest.of("PARCEL", "subject-b"))), rig.context(), rig.caller());

        assertThat(outcomes(response)).containsExactly("DONE", second);
        SourceResult first = response.results().get(0).sources().get("scan-api");
        assertThat(first.links()).isNotEmpty();
        assertThat(first.truncated()).isNotEmpty();
        assertThat(response.results().get(1).sources()).isNull();
        String body = JsonMapper.builder().build().writeValueAsString(response);
        assertThat(sealed.get(0)).isNotEmpty().allSatisfy(link -> assertThat(body).contains(link));
        assertThat(sealed.get(1)).isNotEmpty().allSatisfy(link -> assertThat(body).doesNotContain(link));
    }

    private static Set<String> links(JsonNode node) {
        Set<String> out = new LinkedHashSet<>();
        node.findValues("link").forEach(link -> out.add(link.asString()));
        return out;
    }
}
