package io.github.aindriub.dataprism.orchestration;

import io.github.aindriub.dataprism.orchestration.links.IssuedLink;
import io.github.aindriub.dataprism.orchestration.truncation.PageInfo;
import io.github.aindriub.dataprism.orchestration.truncation.TruncationMarker;
import io.github.aindriub.dataprism.orchestration.truncation.TruncationReason;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.JsonNodeFactory;
import tools.jackson.databind.node.ObjectNode;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class SourceResultTruncationTest {
    private static final JsonMapper MAPPER = JsonMapper.builder().build();
    private static final IssuedLink NEXT =
            new IssuedLink("page", "carrier", "scans", null, null, "t0ken", "2026-10-19T10:00:00Z");
    private static final TruncationMarker MARKER =
            new TruncationMarker("scans", 2, 3, TruncationReason.RECORD_CAP, NEXT);

    private static ObjectNode entity() {
        return JsonNodeFactory.instance.objectNode().put("ref", "R-1");
    }

    private static SourceResult result(String status, ObjectNode entity, List<TruncationMarker> truncated,
                                       PageInfo page) {
        return new SourceResult(status, entity, List.of(), null, List.of(), null, truncated, page);
    }

    @Test
    void theMarkerAndThePageAreSerialisedUnderTheirNames() {
        String json = MAPPER.writeValueAsString(
                result("ANSWERED", entity(), List.of(MARKER), new PageInfo("scans", 2, 2, false)));

        assertThat(json).isEqualTo("{\"status\":\"ANSWERED\",\"entity\":{\"ref\":\"R-1\"},"
                + "\"_truncated\":[{\"path\":\"scans\",\"kept\":2,\"omitted\":3,\"reason\":\"RECORD_CAP\","
                + "\"next\":{\"rel\":\"page\",\"target\":\"carrier\",\"field\":\"scans\",\"link\":\"t0ken\","
                + "\"expiresAt\":\"2026-10-19T10:00:00Z\"}}],"
                + "\"_page\":{\"path\":\"scans\",\"offset\":2,\"kept\":2,\"last\":false}}");
    }

    @Test
    void aResultWithNeitherFieldSerialisesAsBefore() {
        assertThat(MAPPER.writeValueAsString(SourceResult.answered(entity())))
                .isEqualTo("{\"status\":\"ANSWERED\",\"entity\":{\"ref\":\"R-1\"}}");
        assertThat(MAPPER.writeValueAsString(SourceResult.of(SourceOutcome.Status.REFUSED)))
                .isEqualTo("{\"status\":\"REFUSED\"}");
    }

    @Test
    void onlyAnAnsweredSourceWithAnEntityCarriesEitherField() {
        var page = new PageInfo("scans", 0, 1, true);
        for (var bad : List.of(new Object[] {"REFUSED", null}, new Object[] {"ANSWERED", null})) {
            String status = (String) bad[0];
            assertThatThrownBy(() -> result(status, null, List.of(MARKER), null))
                    .isInstanceOf(IllegalArgumentException.class);
            assertThatThrownBy(() -> result(status, null, List.of(), page))
                    .isInstanceOf(IllegalArgumentException.class);
        }
    }

    @Test
    void aMarkerWithoutANextCannotBeBuilt() {
        assertThatThrownBy(() -> new TruncationMarker("scans", 2, 3, TruncationReason.SIZE_CAP, null))
                .isInstanceOf(NullPointerException.class);
    }

    @Test
    void lastIsTrueExactlyWhenNoMarkerIsForThePagedArray() {
        var nested = new TruncationMarker("scans[4].parts", 1, 1, TruncationReason.SIZE_CAP, NEXT);

        assertThatThrownBy(() -> result("ANSWERED", entity(), List.of(MARKER), new PageInfo("scans", 0, 2, true)))
                .isInstanceOf(IllegalArgumentException.class);
        for (List<TruncationMarker> markers : List.of(List.<TruncationMarker>of(), List.of(nested))) {
            assertThatThrownBy(() -> result("ANSWERED", entity(), markers, new PageInfo("scans", 4, 1, false)))
                    .isInstanceOf(IllegalArgumentException.class);
            assertThat(result("ANSWERED", entity(), markers, new PageInfo("scans", 4, 1, true)).page().last())
                    .isTrue();
        }
    }

    @Test
    void onlyAPageLinkMayHaveNoNamespace() {
        assertThat(MAPPER.writeValueAsString(NEXT)).doesNotContain("namespace");
        for (String rel : List.of("direct", "translated")) {
            assertThatThrownBy(() -> new IssuedLink(rel, "carrier", "scans", null, null, "t", "e"))
                    .isInstanceOf(NullPointerException.class);
        }
    }
}
