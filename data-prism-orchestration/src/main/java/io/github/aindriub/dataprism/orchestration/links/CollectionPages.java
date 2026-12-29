package io.github.aindriub.dataprism.orchestration.links;

import io.github.aindriub.dataprism.core.link.CollectionPagePayload;
import io.github.aindriub.dataprism.core.link.LinkBinding;
import io.github.aindriub.dataprism.core.link.LinkCodec;
import io.github.aindriub.dataprism.core.link.LinkKeys;
import io.github.aindriub.dataprism.core.link.SealResult;
import io.github.aindriub.dataprism.orchestration.ResponseSize;
import io.github.aindriub.dataprism.orchestration.truncation.PageInfo;
import io.github.aindriub.dataprism.orchestration.truncation.SourceTruncation;
import io.github.aindriub.dataprism.orchestration.truncation.TruncationMarker;
import io.github.aindriub.dataprism.orchestration.truncation.TruncationReason;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.JsonNodeFactory;
import tools.jackson.databind.node.ObjectNode;
import tools.jackson.databind.node.POJONode;

import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.Clock;
import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;
import java.util.function.Supplier;

/**
 * Cuts one source's scrubbed and validated record to the per-source caps and seals a page link for every array
 * cut, or reads the page such a link names. It fails closed: an array is never cut without its {@code next}.
 * The raw tree is read only for the boundary fingerprint and to say which records links may be built from.
 */
public final class CollectionPages {

    /** The longest a page link can be (task 336); markers are sized with it. */
    private static final int WORST_CASE_LINK = 768;

    private static final String TOO_MANY_RECORDS = "TOO_MANY_RECORDS";
    private static final String RESPONSE_TOO_LARGE = "RESPONSE_TOO_LARGE";
    private static final int FINGERPRINT_BYTES = 12;
    private static final JsonNodeFactory NODES = JsonNodeFactory.instance;

    /** The read every {@code next} of one source repeats. Holds the real key. */
    public record Reread(String target, String entityType, String key, String keyNamespace) {
        @Override
        public String toString() {
            return "Reread[redacted]";
        }
    }

    /** The per-source caps, and which array paths may be shown. */
    public record Caps(int maxRecords, int maxBytes, java.util.function.Predicate<String> mayShow) {
    }

    /**
     * What to do with one source's record.
     *
     * @param entity  what the source contributes; null when refused or drifted
     * @param markers one per array cut
     * @param page    only for a page read
     * @param kept    the raw tree trimmed to the records returned; null when links read the whole record
     * @param tokens  the sealed {@code next} tokens
     * @param refusal the code the source is refused with, or null
     * @param drift   the collection changed ahead of the page's boundary
     */
    public record Shaped(ObjectNode entity, List<TruncationMarker> markers, PageInfo page, JsonNode kept,
                         Set<String> tokens, String refusal, boolean drift) {

        public static Shaped whole(ObjectNode entity) {
            return new Shaped(entity, List.of(), null, null, Set.of(), null, false);
        }

        public static Shaped refused(String code) {
            return new Shaped(null, List.of(), null, null, Set.of(), code, false);
        }

        private static Shaped drifted() {
            return new Shaped(null, List.of(), null, null, Set.of(), null, true);
        }

        @Override
        public String toString() {
            return "Shaped[redacted]";
        }
    }

    /** A source that cannot be continued: refused whole if it is over a cap, never cut. */
    public static Shaped limit(ObjectNode entity, int maxRecords, int maxBytes) {
        if (ResponseSize.records(entity) > maxRecords) {
            return Shaped.refused(TOO_MANY_RECORDS);
        }
        return ResponseSize.tree(entity) > maxBytes ? Shaped.refused(RESPONSE_TOO_LARGE) : Shaped.whole(entity);
    }

    private final LinkCodec codec;
    private final LinkKeys keys;
    private final Clock clock;
    private final SecureRandom random = new SecureRandom();

    public CollectionPages(LinkCodec codec, LinkKeys keys, Clock clock) {
        this.codec = Objects.requireNonNull(codec, "codec");
        this.keys = Objects.requireNonNull(keys, "keys");
        this.clock = Objects.requireNonNull(clock, "clock");
    }

    /**
     * The first read of a source.
     *
     * @param binding null when the scope has no known end, so that no link can be sealed
     */
    public Shaped cut(ObjectNode entity, Supplier<JsonNode> raw, Reread reread, LinkBinding binding, Caps caps) {
        String code = ResponseSize.records(entity) > caps.maxRecords() ? TOO_MANY_RECORDS : RESPONSE_TOO_LARGE;
        SourceTruncation.Result result = SourceTruncation.cut(entity, bounds(reread, caps));
        if (result instanceof SourceTruncation.Fits) {
            return Shaped.whole(entity);
        }
        if (result instanceof SourceTruncation.CannotCut cannot) {
            return Shaped.refused(cannot.code());
        }
        SourceTruncation.Truncated truncated = (SourceTruncation.Truncated) result;
        try {
            JsonNode tree = raw.get();
            Set<String> tokens = new LinkedHashSet<>();
            List<TruncationMarker> markers = seal(truncated.cuts(), tree, new Digests(), reread, binding, caps,
                    null, 0, tokens);
            return markers == null ? Shaped.refused(code) : new Shaped(truncated.entity(), markers, null,
                    trimmed(tree, truncated.entity()), tokens, null, false);
        } catch (RuntimeException unreadable) {
            return Shaped.refused(code); // the class of failure says nothing safe; fail closed
        }
    }

    /**
     * The page a link names, of the record as it was read and scrubbed now.
     *
     * @param keyId the key the incoming link was sealed under, which also made its fingerprint
     */
    public Shaped page(ObjectNode entity, Supplier<JsonNode> raw, Reread reread, LinkBinding binding, Caps caps,
                       CollectionPagePayload from, String keyId) {
        JsonNode tree;
        try {
            tree = raw.get();
        } catch (RuntimeException unreadable) {
            return Shaped.refused(RESPONSE_TOO_LARGE);
        }
        String path = from.collectionPath();
        int offset = from.offset();
        Located boundary = locate(tree, path);
        Digests digests = new Digests();
        if (boundary == null || offset > boundary.array().size() || !MessageDigest.isEqual(from.boundaryFingerprint(),
                fingerprint(keys.forScope(binding.scopeId(), keyId), digests, tree, boundary, path, offset))) {
            return Shaped.drifted();
        }
        SourceTruncation.Slice slice = SourceTruncation.page(entity, path, offset, from.pageRecords(),
                bounds(reread, caps));
        if (slice instanceof SourceTruncation.NoSuchArray) {
            return Shaped.drifted();
        }
        if (slice instanceof SourceTruncation.CannotCut cannot) {
            return Shaped.refused(cannot.code());
        }
        SourceTruncation.Page page = (SourceTruncation.Page) slice;
        Set<String> tokens = new LinkedHashSet<>();
        List<TruncationMarker> markers = seal(page.cuts(), tree, digests, reread, binding, caps, path, offset,
                tokens);
        if (markers == null) {
            boolean records = page.cuts().stream().anyMatch(cut -> cut.reason() == TruncationReason.RECORD_CAP);
            return Shaped.refused(records ? TOO_MANY_RECORDS : RESPONSE_TOO_LARGE);
        }
        return new Shaped(page.entity(), markers, new PageInfo(path, offset, page.kept(), page.last()),
                pageTree(tree, page.entity(), path, offset), tokens, null, false);
    }

    private static SourceTruncation.Bounds bounds(Reread reread, Caps caps) {
        return new SourceTruncation.Bounds(caps.maxRecords(), caps.maxBytes(), reread.target(), WORST_CASE_LINK,
                caps.mayShow());
    }

    /** A marker with its {@code next} for every cut, or null when any one link cannot be sealed. */
    private List<TruncationMarker> seal(List<SourceTruncation.Cut> cuts, JsonNode tree, Digests digests,
                                        Reread reread, LinkBinding binding, Caps caps, String pagedPath,
                                        int pagedOffset, Set<String> tokens) {
        if (cuts.isEmpty()) {
            return List.of();
        }
        if (binding == null) {
            return null;
        }
        try {
            LinkKeys.ScopeKeys scopeKeys = keys.forScope(binding.scopeId());
            List<TruncationMarker> markers = new ArrayList<>();
            for (SourceTruncation.Cut cut : cuts) {
                int offset = cut.path().equals(pagedPath) ? pagedOffset + cut.kept() : cut.kept();
                Located located = locate(tree, cut.path());
                // The raw array must be the scrubbed one record for record, or the offset would mean nothing.
                if (located == null || located.array().size() != (long) offset + cut.omitted()) {
                    return null;
                }
                byte[] linkId = new byte[8];
                random.nextBytes(linkId);
                CollectionPagePayload payload = new CollectionPagePayload(linkId, clock.instant(), reread.target(),
                        reread.entityType(), reread.key().getBytes(StandardCharsets.UTF_8), reread.keyNamespace(),
                        cut.path(), offset, fingerprint(scopeKeys, digests, tree, located, cut.path(), offset),
                        Math.min(caps.maxRecords(), 0xFFFF));
                if (!(codec.sealDetailed(payload, binding) instanceof SealResult.Issued issued)) {
                    return null;
                }
                tokens.add(issued.link().token());
                markers.add(cut.marker(new IssuedLink("page", reread.target(), cut.path(), null, null,
                        issued.link().token(), issued.link().expiry().toString())));
            }
            return List.copyOf(markers);
        } catch (RuntimeException failure) {
            return null; // the message could name a value
        }
    }

    /**
     * Over everything ahead of the boundary. For each array on the path, outermost first: the records ahead of
     * the path's index, then the record at it without the array the path leaves it through. For the paged array:
     * the records ahead of the offset. Nothing at offset 0 of a top-level array.
     */
    private static byte[] fingerprint(LinkKeys.ScopeKeys scopeKeys, Digests digests, JsonNode tree, Located located,
                                      String path, int offset) {
        if (offset == 0 && path.indexOf('[') < 0) {
            return new byte[FINGERPRINT_BYTES];
        }
        List<Object> steps = located.steps();
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (DataOutputStream out = new DataOutputStream(bytes)) {
            // A count and fixed-size digests, level by level, so that no level can be read as another.
            out.writeInt((int) steps.stream().filter(Integer.class::isInstance).count());
            JsonNode node = tree;
            for (int i = 0; i < steps.size(); i++) {
                if (steps.get(i) instanceof Integer index) {
                    int next = i + 1;
                    while (next < steps.size() && steps.get(next) instanceof String) {
                        next++;
                    }
                    out.writeInt(index);
                    out.write(digests.ahead(node, index));
                    node = node.get(index);
                    out.write(digests.without(node, steps.subList(i + 1, next)));
                } else {
                    node = node.get((String) steps.get(i));
                }
            }
            out.writeInt(offset);
            out.write(digests.ahead(node, offset));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        return scopeKeys.recordFingerprint(bytes.toByteArray());
    }

    /**
     * Unkeyed SHA-256 digests of one read's raw tree, for all of its links: each node is hashed once, and each
     * array keeps a running chain of its elements. Keys are sorted and everything is counted or length-prefixed.
     */
    private static final class Digests {

        private final Map<JsonNode, byte[]> nodes = new IdentityHashMap<>();
        private final Map<JsonNode, List<byte[]>> chains = new IdentityHashMap<>();

        /** Stands for the first {@code count} elements of the array, in order. */
        byte[] ahead(JsonNode array, int count) throws IOException {
            List<byte[]> chain = chains.computeIfAbsent(array, a -> new ArrayList<>(List.of(new byte[32])));
            while (chain.size() <= count) {
                MessageDigest sha = sha256();
                sha.update(chain.get(chain.size() - 1));
                sha.update(of(array.get(chain.size() - 1)));
                chain.add(sha.digest());
            }
            return chain.get(count);
        }

        /** The object without the field that the steps lead to, whatever its name. */
        byte[] without(JsonNode object, List<Object> steps) throws IOException {
            ByteArrayOutputStream bytes = new ByteArrayOutputStream();
            try (DataOutputStream out = new DataOutputStream(bytes)) {
                object(object, steps, out);
            }
            return sha256().digest(bytes.toByteArray());
        }

        private byte[] of(JsonNode node) throws IOException {
            byte[] known = nodes.get(node);
            if (known != null) {
                return known;
            }
            ByteArrayOutputStream bytes = new ByteArrayOutputStream();
            try (DataOutputStream out = new DataOutputStream(bytes)) {
                if (node.isObject()) {
                    object(node, List.of(), out);
                } else if (node.isArray()) {
                    out.writeByte('a');
                    out.writeInt(node.size());
                    out.write(ahead(node, node.size()));
                } else {
                    scalar(node, out);
                }
            }
            byte[] digest = sha256().digest(bytes.toByteArray());
            nodes.put(node, digest);
            return digest;
        }

        private void object(JsonNode node, List<Object> omit, DataOutputStream out) throws IOException {
            TreeMap<String, JsonNode> sorted = new TreeMap<>();
            node.properties().forEach(field -> sorted.put(field.getKey(), field.getValue()));
            JsonNode through = omit.isEmpty() ? null : sorted.remove((String) omit.get(0));
            out.writeByte('o');
            out.writeInt(sorted.size() + (omit.size() > 1 ? 1 : 0));
            for (var field : sorted.entrySet()) {
                text(field.getKey(), out);
                out.writeByte('h');
                out.write(of(field.getValue()));
            }
            // The array sits inside plain objects: what else they hold stays in.
            if (omit.size() > 1) {
                text((String) omit.get(0), out);
                out.writeByte('w');
                out.write(without(through, omit.subList(1, omit.size())));
            }
        }

        private static void scalar(JsonNode node, DataOutputStream out) throws IOException {
            if (node.isString()) {
                out.writeByte('s');
                text(node.asString(), out);
            } else if (node.isNumber()) {
                out.writeByte('n');
                text(node.asString(), out);
            } else if (node.isBoolean()) {
                out.writeByte(node.asBoolean() ? 't' : 'f');
            } else if (node.isNull()) {
                out.writeByte('z');
            } else {
                byte[] binary = node instanceof POJONode pojo ? (byte[]) pojo.getPojo() : node.binaryValue();
                out.writeByte('b');
                out.writeInt(binary.length);
                out.write(binary);
            }
        }

        private static void text(String value, DataOutputStream out) throws IOException {
            byte[] bytes = value.getBytes(StandardCharsets.UTF_8);
            out.writeInt(bytes.length);
            out.write(bytes);
        }

        private static MessageDigest sha256() {
            try {
                return MessageDigest.getInstance("SHA-256");
            } catch (NoSuchAlgorithmException impossible) {
                throw new IllegalStateException(impossible);
            }
        }
    }

    private static boolean isRecordArray(JsonNode node) {
        if (!node.isArray() || node.isEmpty()) {
            return false;
        }
        for (JsonNode element : node) {
            if (!element.isObject()) {
                return false;
            }
        }
        return true;
    }

    /** An array of records, and the field names and indexes leading to it. */
    private record Located(JsonNode array, List<Object> steps) {
    }

    /** The one array of records at {@code path}, named as the cutter names it; null when none or several. */
    private static Located locate(JsonNode tree, String path) {
        List<Located> found = new ArrayList<>();
        find(tree, "", path, new ArrayList<>(), found);
        return found.size() == 1 ? found.get(0) : null;
    }

    private static void find(JsonNode node, String at, String wanted, List<Object> steps, List<Located> found) {
        for (var field : node.properties()) {
            String path = at.isEmpty() ? field.getKey() : at + "." + field.getKey();
            JsonNode value = field.getValue();
            steps.add(field.getKey());
            if (isRecordArray(value)) {
                if (path.equals(wanted)) {
                    found.add(new Located(value, List.copyOf(steps)));
                }
                // Only down the branch the path names, so that a link does not cost a walk of the whole tree.
                for (int i = 0; wanted.startsWith(path + "[") && i < value.size(); i++) {
                    if (wanted.startsWith(path + "[" + i + "].")) {
                        steps.add(i);
                        find(value.get(i), path + "[" + i + "]", wanted, steps, found);
                        steps.remove(steps.size() - 1);
                    }
                }
            } else if (value.isObject() && wanted.startsWith(path + ".")) {
                find(value, path, wanted, steps, found);
            }
            steps.remove(steps.size() - 1);
        }
    }

    /** The raw record with each array of records as long as the one returned: a kept array is a prefix. */
    private static JsonNode trimmed(JsonNode raw, JsonNode shown) {
        if (!raw.isObject()) {
            return raw;
        }
        ObjectNode out = NODES.objectNode();
        for (var field : raw.properties()) {
            JsonNode value = field.getValue();
            JsonNode returned = shown == null ? null : shown.get(field.getKey());
            if (isRecordArray(value) && returned != null && returned.isArray()) {
                ArrayNode array = out.putArray(field.getKey());
                for (int i = 0; i < Math.min(returned.size(), value.size()); i++) {
                    array.add(trimmed(value.get(i), returned.get(i)));
                }
            } else {
                out.set(field.getKey(), trimmed(value, returned));
            }
        }
        return out;
    }

    /** The raw counterpart of a page's entity: the records of the page under their ancestors, and no sibling. */
    private static JsonNode pageTree(JsonNode raw, ObjectNode entity, String path, int offset) {
        Located located = locate(raw, path);
        ObjectNode root = NODES.objectNode();
        ObjectNode object = root;
        JsonNode shown = entity;
        List<Object> steps = located.steps();
        for (int i = 0; i < steps.size() - 1; i++) {
            String name = (String) steps.get(i);
            shown = shown.get(name);
            if (steps.get(i + 1) instanceof Integer) {
                object = object.putArray(name).addObject();
                shown = shown.get(0);
                i++;
            } else {
                object = object.putObject(name);
            }
        }
        String name = (String) steps.get(steps.size() - 1);
        shown = shown.get(name);
        ArrayNode into = object.putArray(name);
        for (int i = 0; i < shown.size(); i++) {
            into.add(trimmed(located.array().get(offset + i), shown.get(i)));
        }
        return root;
    }

    @Override
    public String toString() {
        return "CollectionPages[redacted]";
    }
}
