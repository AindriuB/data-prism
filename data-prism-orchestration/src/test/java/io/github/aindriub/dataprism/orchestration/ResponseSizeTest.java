package io.github.aindriub.dataprism.orchestration;

import io.github.aindriub.dataprism.annotations.PrivacyNamespace;
import io.github.aindriub.dataprism.core.model.ConsistencyFinding;
import io.github.aindriub.dataprism.orchestration.links.IssuedLink;
import io.github.aindriub.dataprism.orchestration.truncation.PageInfo;
import io.github.aindriub.dataprism.orchestration.truncation.TruncationMarker;
import io.github.aindriub.dataprism.orchestration.truncation.TruncationReason;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.JsonNodeFactory;
import tools.jackson.databind.node.ObjectNode;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Random;

import static org.assertj.core.api.Assertions.assertThat;

class ResponseSizeTest {
    private static final JsonMapper MAPPER = JsonMapper.builder().build();
    private static final JsonNodeFactory NODES = JsonNodeFactory.instance;
    private static final List<String> STRINGS = List.of("", "plain", "\"\\\b\f\n\r\t\u0000\u001f", "é漢字", "\u2028\u2029", "📦", "\ud800", "\udfff");

    @Test void generatedTreesNeverExceedTheBound() {
        // Fixed seed makes a failing generated case reproducible; this is not a pseudonymisation path.
        var random = new Random(193);
        for (int i = 0; i < 2000; i++) {
            JsonNode tree = generated(random, 4);
            long actual = MAPPER.writeValueAsString(tree).getBytes(StandardCharsets.UTF_8).length;
            assertThat(ResponseSize.tree(tree)).as("generated tree %s", i)
                    .isBetween(actual, 3 * actual);
        }
    }

    @Test void responseBoundIncludesMetadataFindingsAndStatusOnlyEntries() {
        ObjectNode tree = NODES.objectNode().put("label", "📦\n漢");
        var finding = new ConsistencyFinding("label", PrivacyNamespace.NONE, ConsistencyFinding.Kind.INCONSISTENT,
                List.of(List.of("alpha", "beta"), List.of("gamma")), 2, "synthetic disagreement");
        var response = new ContextResponse("PARCEL", "SUBJ-1", Map.of("alpha", SourceResult.answered(tree),
                "beta", SourceResult.of(SourceOutcome.Status.REFUSED)), List.of(finding), Map.of(), "ignored");
        long actual = MAPPER.writeValueAsString(response).getBytes(StandardCharsets.UTF_8).length;
        assertThat(ResponseSize.bytes(response)).isBetween(actual, 3 * actual);
        assertThat(ResponseSize.records(response)).isEqualTo(1);
    }

    @Test void theComparisonBodyCountsEachSourceStatusAndNoEntity() {
        var response = new ContextResponse("PARCEL", "SUBJ-1", Map.of(
                "alpha", SourceResult.answered(NODES.objectNode().put("note", "n")),
                "beta", SourceResult.of(SourceOutcome.Status.TIMED_OUT)),
                List.of(new ConsistencyFinding("label", PrivacyNamespace.NONE, ConsistencyFinding.Kind.CONSISTENT,
                        List.of(), 1, "synthetic agreement".repeat(4))), Map.of(), "ignored");
        // The body compare_entity_sources sends for it, written out: statuses, no records.
        String sent = "{\"entityType\":\"PARCEL\",\"subject\":\"SUBJ-1\","
                + "\"sources\":{\"alpha\":{\"status\":\"ANSWERED\"},\"beta\":{\"status\":\"TIMED_OUT\"}},"
                + "\"identity\":{},\"findings\":[{\"field\":\"label\",\"namespace\":\"NONE\",\"kind\":\"CONSISTENT\","
                + "\"consistent\":true,\"agreementGroups\":[],\"distinctValues\":1,\"detail\":\""
                + "synthetic agreement".repeat(4) + "\"}]}";

        assertThat(ResponseSize.bytes(response, true)).isEqualTo(sent.length());
    }

    @Test void itemsAndTheTruncationFlagAreCountedExactlyAndTheirEntitiesAreRecords() {
        ObjectNode one = NODES.objectNode().put("note", "alpha");
        ObjectNode two = NODES.objectNode().put("note", "beta \"q\"");
        var items = List.of(new SourceResult.Item("ANSWERED", one, List.of(), null),
                new SourceResult.Item("NO_DATA", null, List.of(), null),
                new SourceResult.Item("ANSWERED", two, List.of(), null));
        var response = new ContextResponse("PARCEL", "SUBJ-1",
                Map.of("label", SourceResult.ofItems(SourceOutcome.Status.ANSWERED, items, true)),
                List.of(), Map.of(), "ignored");

        long actual = MAPPER.writeValueAsString(response).getBytes(StandardCharsets.UTF_8).length;

        assertThat(ResponseSize.bytes(response)).isEqualTo(actual);
        assertThat(ResponseSize.records(response)).isEqualTo(2);
        var untruncated = new ContextResponse("PARCEL", "SUBJ-1",
                Map.of("label", SourceResult.ofItems(SourceOutcome.Status.ANSWERED, items, false)),
                List.of(), Map.of(), "ignored");
        assertThat(ResponseSize.bytes(untruncated))
                .isEqualTo(MAPPER.writeValueAsString(untruncated).getBytes(StandardCharsets.UTF_8).length);
    }

    @Test void markersAndPagesAreCountedExactly() {
        var next = new IssuedLink("page", "carrier", "scans", null, null, "t0ken", "2026-10-19T10:00:00Z");
        var result = new SourceResult("ANSWERED", NODES.objectNode().put("ref", "R-1"), List.of(), null, List.of(),
                null, List.of(new TruncationMarker("scans", 2, 13, TruncationReason.SIZE_CAP, next),
                        new TruncationMarker("stops", 0, 1, TruncationReason.RECORD_CAP, next)),
                new PageInfo("scans", 120, 2, false));
        var response = new ContextResponse("PARCEL", "SUBJ-1", Map.of("label", result), List.of(), Map.of(), "x");

        assertThat(ResponseSize.bytes(response))
                .isEqualTo(MAPPER.writeValueAsString(response).getBytes(StandardCharsets.UTF_8).length);
    }

    @Test void generatedMarkersAndPagesNeverExceedTheBound() {
        var random = new Random(338);
        for (int i = 0; i < 500; i++) {
            List<TruncationMarker> markers = new ArrayList<>();
            for (int m = random.nextInt(4); m > 0; m--) {
                var next = new IssuedLink("page", text(random), text(random), random.nextBoolean() ? null
                        : text(random), null, text(random), text(random));
                markers.add(new TruncationMarker(text(random), random.nextInt(1000), 1 + random.nextInt(1000),
                        random.nextBoolean() ? TruncationReason.RECORD_CAP : TruncationReason.SIZE_CAP, next));
            }
            String paged = !markers.isEmpty() && random.nextBoolean() ? markers.getFirst().path() : "p" + text(random);
            var page = random.nextBoolean() ? null : new PageInfo(paged, random.nextInt(1000), random.nextInt(1000),
                    markers.stream().noneMatch(marker -> marker.path().equals(paged)));
            var result = new SourceResult("ANSWERED", NODES.objectNode(), List.of(), null, List.of(), null,
                    markers, page);
            var response = new ContextResponse("PARCEL", "SUBJ-1", Map.of("label", result), List.of(), Map.of(), "x");

            assertThat(ResponseSize.bytes(response)).as("generated result %s", i).isGreaterThanOrEqualTo(
                    MAPPER.writeValueAsString(response).getBytes(StandardCharsets.UTF_8).length);
        }
    }

    private static String text(Random random) {
        return STRINGS.get(random.nextInt(STRINGS.size()));
    }

    @Test void binaryNodesIncludeTheirBase64Encoding() {
        for (int length : new int[] {0, 1, 2, 3, 76, 1024}) {
            var node = NODES.binaryNode(new byte[length]);
            assertThat(ResponseSize.tree(node)).isEqualTo(MAPPER.writeValueAsBytes(node).length);
        }
    }

    @Test void numericExtremesHaveConservativeBounds() {
        for (double number : new double[] {Double.NaN, Double.POSITIVE_INFINITY, Double.NEGATIVE_INFINITY,
                Double.MIN_VALUE, Double.MAX_VALUE, -0.0, 1e-200, 1e200}) {
            JsonNode tree = NODES.numberNode(number);
            assertThat(ResponseSize.tree(tree)).isGreaterThanOrEqualTo((long)MAPPER.writeValueAsBytes(tree).length);
        }
        for (String number : List.of("1E+1000", "1E-1000", "0.0000001", "123456789012345678901234567890.123")) {
            JsonNode tree = NODES.numberNode(new BigDecimal(number));
            assertThat(ResponseSize.tree(tree)).isGreaterThanOrEqualTo((long)MAPPER.writeValueAsBytes(tree).length);
        }
    }

    @Test void traversalDoesNotUseTheJavaCallStack() {
        ObjectNode root = NODES.objectNode();
        ObjectNode child = root;
        for (int i = 0; i < 20000; i++) child = child.putObject("x");
        assertThat(ResponseSize.tree(root)).isEqualTo(120002);
        var response = new ContextResponse("PARCEL", "SUBJ", Map.of("a", SourceResult.answered(root)), List.of(), Map.of(), "");
        assertThat(ResponseSize.records(response)).isEqualTo(1);
    }

    private JsonNode generated(Random random, int depth) {
        int kind = random.nextInt(depth == 0 ? 5 : 7);
        return switch (kind) {
            case 0 -> NODES.stringNode(STRINGS.get(random.nextInt(STRINGS.size())));
            case 1 -> NODES.numberNode(random.nextLong());
            case 2 -> NODES.numberNode(Double.longBitsToDouble(random.nextLong()));
            case 3 -> NODES.booleanNode(random.nextBoolean());
            case 4 -> NODES.nullNode();
            case 5 -> {
                var array = NODES.arrayNode();
                for (int i = random.nextInt(5); i > 0; i--) array.add(generated(random, depth - 1));
                yield array;
            }
            default -> {
                var object = NODES.objectNode();
                for (int i = random.nextInt(5); i > 0; i--)
                    object.set(STRINGS.get(random.nextInt(STRINGS.size())) + i, generated(random, depth - 1));
                yield object;
            }
        };
    }
}
