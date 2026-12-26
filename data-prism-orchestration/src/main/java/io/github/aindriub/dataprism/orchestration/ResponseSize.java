package io.github.aindriub.dataprism.orchestration;

import io.github.aindriub.dataprism.core.model.ConsistencyFinding;
import io.github.aindriub.dataprism.orchestration.links.IssuedLink;
import io.github.aindriub.dataprism.orchestration.truncation.PageInfo;
import io.github.aindriub.dataprism.orchestration.truncation.TruncationMarker;
import tools.jackson.databind.JsonNode;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;

/** Mapper-free bounds for compact context and comparison bodies, excluding transport envelopes. */
public final class ResponseSize {
    private ResponseSize() { }

    static long bytes(ContextResponse response) {
        return bodyBytes(response, false);
    }

    /** Comparison requests can be emitted as either body; bound both before auditing. */
    static long bytes(ContextResponse response, boolean comparison) {
        long context = bytes(response);
        return comparison ? Math.max(context, bodyBytes(response, true)) : context;
    }

    private static long bodyBytes(ContextResponse response, boolean comparison) {
        long sources = 2;
        boolean first = true;
        for (var entry : response.sources().entrySet()) {
            SourceResult source = entry.getValue();
            List<String> keys = new ArrayList<>(List.of("status"));
            List<Long> values = new ArrayList<>(List.of(string(source.status())));
            if (source.entity() != null) {
                keys.add("entity");
                values.add(tree(source.entity()));
            }
            if (!source.links().isEmpty()) {
                keys.add("_links");
                values.add(links(source.links()));
            }
            if (source.linksOmitted() != null) {
                keys.add("_linksOmitted");
                values.add((long) Integer.toString(source.linksOmitted()).length());
            }
            if (!source.items().isEmpty()) {
                keys.add("items");
                values.add(items(source.items()));
            }
            if (source.itemsTruncated() != null) {
                keys.add("itemsTruncated");
                values.add(source.itemsTruncated() ? 4L : 5L);
            }
            if (!source.truncated().isEmpty()) {
                keys.add("_truncated");
                values.add(truncated(source.truncated()));
            }
            if (source.page() != null) {
                keys.add("_page");
                values.add(page(source.page()));
            }
            long value = object(keys, values);
            sources = add(sources, (first ? 0 : 1) + string(entry.getKey()) + 1);
            sources = add(sources, value);
            first = false;
        }
        long findings = 2;
        first = true;
        for (ConsistencyFinding finding : response.findings()) {
            long groups = 2;
            boolean firstGroup = true;
            for (List<String> group : finding.agreementGroups()) {
                long names = 2;
                boolean firstName = true;
                for (String name : group) {
                    names = add(names, (firstName ? 0 : 1) + string(name));
                    firstName = false;
                }
                groups = add(groups, (firstGroup ? 0 : 1) + names);
                firstGroup = false;
            }
            long value = object(List.of("field", "namespace", "kind", "agreementGroups", "distinctValues", "detail"),
                    List.of(string(finding.field()), string(finding.namespace() == null ? null : finding.namespace().name()),
                            string(finding.kind() == null ? null : finding.kind().name()), groups,
                            (long) Integer.toString(finding.distinctValues()).length(), string(finding.detail())));
            if (comparison) {
                value = add(value, 1 + string("consistent") + 1 + (finding.disagreement() ? 5 : 4));
            }
            findings = add(findings, (first ? 0 : 1) + value);
            first = false;
        }
        if (comparison) {
            return object(List.of("entityType", "subject", "identity", "findings"),
                    List.of(string(response.entityType()), string(response.subject()), identity(response), findings));
        }
        return object(List.of("entityType", "subject", "sources", "findings"),
                List.of(string(response.entityType()), string(response.subject()), sources, findings));
    }

    private static long items(List<SourceResult.Item> items) {
        long bytes = 2;
        boolean first = true;
        for (SourceResult.Item item : items) {
            List<String> keys = new ArrayList<>(List.of("status"));
            List<Long> values = new ArrayList<>(List.of(string(item.status())));
            if (item.entity() != null) {
                keys.add("entity");
                values.add(tree(item.entity()));
            }
            if (!item.links().isEmpty()) {
                keys.add("_links");
                values.add(links(item.links()));
            }
            if (item.linksOmitted() != null) {
                keys.add("_linksOmitted");
                values.add((long) Integer.toString(item.linksOmitted()).length());
            }
            bytes = add(bytes, (first ? 0 : 1) + object(keys, values));
            first = false;
        }
        return bytes;
    }

    /** The size of a {@code _truncated} array. */
    public static long truncated(List<TruncationMarker> markers) {
        long bytes = 2;
        boolean first = true;
        for (TruncationMarker marker : markers) {
            long value = object(List.of("path", "kept", "omitted", "reason", "next"),
                    List.of(string(marker.path()), digits(marker.kept()), digits(marker.omitted()),
                            string(marker.reason().name()), link(marker.next())));
            bytes = add(bytes, (first ? 0 : 1) + value);
            first = false;
        }
        return bytes;
    }

    private static long page(PageInfo page) {
        return object(List.of("path", "offset", "kept", "last"),
                List.of(string(page.path()), digits(page.offset()), digits(page.kept()), page.last() ? 4L : 5L));
    }

    private static long digits(int value) {
        return Integer.toString(value).length();
    }

    private static long links(List<IssuedLink> links) {
        long bytes = 2;
        boolean first = true;
        for (IssuedLink link : links) {
            bytes = add(bytes, (first ? 0 : 1) + link(link));
            first = false;
        }
        return bytes;
    }

    private static long link(IssuedLink link) {
        List<String> keys = new ArrayList<>(List.of("rel", "target", "field"));
        List<Long> values = new ArrayList<>(List.of(string(link.rel()), string(link.target()), string(link.field())));
        if (link.namespace() != null) {
            keys.add("namespace");
            values.add(string(link.namespace()));
        }
        if (link.toNamespace() != null) {
            keys.add("toNamespace");
            values.add(string(link.toNamespace()));
        }
        keys.add("link");
        values.add(string(link.link()));
        keys.add("expiresAt");
        values.add(string(link.expiresAt()));
        return object(keys, values);
    }

    /** Mirrors CompareEntitySourcesTool's first-answer field projection without copying a tree. */
    private static long identity(ContextResponse response) {
        Map<String, JsonNode> fields = new LinkedHashMap<>();
        for (ConsistencyFinding finding : response.findings()) {
            var names = new LinkedHashSet<>(response.fieldsFor(finding.namespace()));
            names.add(finding.field());
            for (String name : names) {
                for (SourceResult source : response.sources().values()) {
                    if (!source.isAnswered()) continue;
                    JsonNode node = source.entity().get(name);
                    if (node != null && !node.isNull() && !node.isMissingNode()) {
                        fields.put(name, node);
                        break;
                    }
                }
            }
        }
        long bytes = 2;
        boolean first = true;
        for (var field : fields.entrySet()) {
            bytes = add(bytes, (first ? 0 : 1) + string(field.getKey()) + 1);
            bytes = add(bytes, tree(field.getValue()));
            first = false;
        }
        return bytes;
    }

    private static long object(List<String> keys, List<Long> values) {
        long bytes = 2;
        for (int i = 0; i < keys.size(); i++) {
            bytes = add(bytes, (i == 0 ? 0 : 1) + string(keys.get(i)) + 1);
            bytes = add(bytes, values.get(i));
        }
        return bytes;
    }

    /** Root records plus object elements of arrays, at any depth; scalar elements do not count. */
    static long records(ContextResponse response) {
        long records = 0;
        for (SourceResult source : response.sources().values()) {
            if (source.entity() != null) {
                records = add(records, records(source.entity()));
            }
            for (SourceResult.Item item : source.items()) {
                if (item.entity() != null) {
                    records = add(records, records(item.entity()));
                }
            }
        }
        return records;
    }

    /** One source record: itself plus the object elements of its arrays. */
    public static long records(JsonNode entity) {
        long records = 1;
        ArrayDeque<JsonNode> pending = new ArrayDeque<>();
        pending.add(entity);
        while (!pending.isEmpty()) {
            JsonNode node = pending.removeLast();
            if (node.isContainer()) {
                for (JsonNode child : node) {
                    if (node.isArray() && child.isObject()) records = add(records, 1);
                    if (child.isContainer()) pending.add(child);
                }
            }
        }
        return records;
    }

    /**
     * Exact for ordinary JSON scalars; surrogate code units reserve six bytes apiece.
     * For supported JSON trees of well-formed text (no lone surrogates) the result is
     * at most three times the compact UTF-8 size. A lone surrogate reserves six bytes
     * but encodes to fewer, so it can push the result past three times that size. The
     * overcount is safe: it can only refuse a body that would have fitted.
     */
    public static long tree(JsonNode root) {
        long bytes = 0;
        ArrayDeque<JsonNode> pending = new ArrayDeque<>();
        pending.add(root);
        while (!pending.isEmpty()) {
            JsonNode node = pending.removeLast();
            if (node.isObject()) {
                bytes = add(bytes, 2L + Math.max(0, node.size() - 1));
                for (Map.Entry<String, JsonNode> field : node.properties()) {
                    bytes = add(bytes, string(field.getKey()) + 1);
                    pending.add(field.getValue());
                }
            } else if (node.isArray()) {
                bytes = add(bytes, 2L + Math.max(0, node.size() - 1));
                node.forEach(pending::add);
            } else if (node.isString()) {
                bytes = add(bytes, string(node.asString()));
            } else if (node.isNull() || node.isMissingNode()) {
                bytes = add(bytes, 4);
            } else if (node.isBoolean()) {
                bytes = add(bytes, node.asBoolean() ? 4 : 5);
            } else if (node.isNumber()) {
                String number = node.asString();
                bytes = add(bytes, number.length());
                // Non-finite floating point values are quoted by the output mapper.
                if (number.equals("NaN") || number.contains("Infinity")) bytes = add(bytes, 2);
            } else if (node.isBinary()) {
                bytes = add(bytes, 2 + 4 * ((node.binaryValue().length + 2L) / 3));
            } else {
                // Opaque nodes can have custom serialisation: never guess a smaller bound.
                return Long.MAX_VALUE;
            }
        }
        return bytes;
    }

    private static long string(String value) {
        if (value == null) return 4;
        long bytes = 2;
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            bytes += switch (c) {
                case '"', '\\', '\b', '\f', '\n', '\r', '\t' -> 2;
                default -> c < 0x20 || Character.isSurrogate(c) ? 6 : c < 0x80 ? 1 : c < 0x800 ? 2 : 3;
            };
        }
        return bytes;
    }

    /** Saturates at {@code Long.MAX_VALUE}, which {@link #tree} answers for what it cannot measure. */
    public static long add(long left, long right) {
        return Long.MAX_VALUE - left < right ? Long.MAX_VALUE : left + right;
    }
}
