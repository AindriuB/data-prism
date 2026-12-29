package io.github.aindriub.dataprism.core.engine;

import com.sun.management.ThreadMXBean;
import io.github.aindriub.dataprism.core.refusal.PrivacyRefusedException;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.JsonNodeFactory;
import tools.jackson.databind.node.ObjectNode;

import java.lang.management.ManagementFactory;
import java.net.URI;
import java.nio.ByteBuffer;
import java.util.AbstractList;
import java.util.Collections;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.IntFunction;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** The cap on the bytes and characters of one source value (task 383). All values are invented. */
class SourceTreeByteCapTest {

    private static final int MAX = 67_108_864;
    private static final int MI = 1 << 20;
    private static final String MI_TEXT = "a".repeat(MI);
    private static final String AFTER = "after@example.invalid";

    /** 63 Mi units, so that what follows has exactly 1 Mi left. One string, many references. */
    private static final List<String> FILLER = Collections.nCopies(63, MI_TEXT);

    record Values(List<String> filler, Object extra) {
    }

    record Texts(List<String> texts) {
    }

    record Inner(Object bytes) {
    }

    record Holder(Object o) {
    }

    enum Colour { BLUE }

    /** Every place a unit can come from. Each builds a value of exactly {@code units} units. */
    enum Kind {
        STRING(n -> "b".repeat(n)),
        BYTE_ARRAY(byte[]::new),
        CHAR_ARRAY(char[]::new),
        BYTE_BUFFER(n -> ByteBuffer.wrap(new byte[n])),
        ENUM_VALUE(n -> List.of("b".repeat(n - 4), Colour.BLUE)),
        OTHER_TEXT_LEAF(n -> URI.create("b".repeat(n))),
        MAP_STRING_KEY(n -> Map.of("k".repeat(n), true)),
        MAP_ENUM_KEY(n -> Map.of(Colour.BLUE, "b".repeat(n - 4))),
        MAP_BYTE_ARRAY_KEY(n -> Map.of(new byte[n], true)),
        STRING_NODE(n -> JsonNodeFactory.instance.stringNode("b".repeat(n))),
        BINARY_NODE(n -> JsonNodeFactory.instance.binaryNode(new byte[n])),
        OBJECT_NODE_KEY(n -> JsonNodeFactory.instance.objectNode().put("k".repeat(n), true));

        private final IntFunction<Object> value;

        Kind(IntFunction<Object> value) {
            this.value = value;
        }
    }

    private static void assertTooLarge(Object source) {
        assertThatThrownBy(() -> SourceTree.of(source))
                .isInstanceOfSatisfying(PrivacyRefusedException.class, e -> {
                    assertThat(e.code()).isEqualTo(SourceTree.SOURCE_TREE_TOO_LARGE);
                    assertThat(e.path()).isEqualTo("$");
                });
    }

    @ParameterizedTest
    @EnumSource(Kind.class)
    @DisplayName("a value at the cap is read and one unit more is refused, whatever holds the units")
    void boundary(Kind kind) {
        assertThat(SourceTree.of(new Values(FILLER, kind.value.apply(MI))).has("extra")).isTrue();
        assertTooLarge(new Values(FILLER, kind.value.apply(MI + 1)));
    }

    @Test
    @DisplayName("the refusal text holds no value and no size")
    void refusalText() {
        Values over = new Values(FILLER, "secret@example.invalid".repeat(50_000));
        assertThatThrownBy(() -> SourceTree.of(over)).hasMessage(
                "SOURCE_TREE_TOO_LARGE at $: the source value has more bytes or characters than the engine reads");
    }

    @Test
    @DisplayName("the sum does not wrap round: an addition near Integer.MAX_VALUE is still over the cap")
    void sumCannotOverflow() {
        SourceRecordWalker walker = new SourceRecordWalker(false);
        assertThat(walker.fits(1)).isTrue();
        assertThatThrownBy(() -> walker.fits(Integer.MAX_VALUE)).isInstanceOf(PrivacyRefusedException.class);
    }

    @Test
    @DisplayName("a binary value over the cap is refused before it is copied")
    void refusedBeforeTheCopy() {
        byte[] over = new byte[MAX + 1];
        ThreadMXBean threads = (ThreadMXBean) ManagementFactory.getThreadMXBean();
        List<Object> sources = List.of(
                new Holder(over),
                new Holder(ByteBuffer.wrap(over)),
                new Holder(Map.of(over, true)),
                new Holder(JsonNodeFactory.instance.binaryNode(over)));
        for (Object source : sources) {
            long before = threads.getCurrentThreadAllocatedBytes();
            assertTooLarge(source);
            SourceRecordWalker.lenient(source);
            assertThat(threads.getCurrentThreadAllocatedBytes() - before).isLessThan(MAX / 2);
        }
        // Under a refused record, where only the lenient collection reads it.
        for (Object refused : List.of(over, Map.of(over, true))) {
            long before = threads.getCurrentThreadAllocatedBytes();
            SourceRecordWalker.lenient(new Holder(new Inner(refused)));
            assertThat(threads.getCurrentThreadAllocatedBytes() - before).isLessThan(MAX / 2);
        }
    }

    /** A list of 64 Mi units, then one more unit, then a value the walk must not reach. */
    private static List<String> overThenAfter(AtomicInteger nexts) {
        return Collections.unmodifiableList(new AbstractList<String>() {
            @Override
            public String get(int index) {
                return index < 64 ? MI_TEXT : index == 64 ? "x" : AFTER;
            }

            @Override
            public int size() {
                return 67;
            }

            @Override
            public Iterator<String> iterator() {
                return new Iterator<>() {
                    private int at;

                    @Override
                    public boolean hasNext() {
                        return at < size();
                    }

                    @Override
                    public String next() {
                        nexts.incrementAndGet();
                        return get(at++);
                    }
                };
            }
        });
    }

    @Test
    @DisplayName("the lenient walk stops at the cap, keeps what it read and refuses nothing")
    void lenientStops() {
        AtomicInteger nexts = new AtomicInteger();
        SourceRecordWalker.Lenient read = SourceRecordWalker.lenient(new Texts(overThenAfter(nexts)));

        // Sizes and booleans only: a failure message that printed these values would exhaust the heap.
        assertThat(read.tree().get("texts").size()).isEqualTo(64);
        assertThat(nexts.get()).isEqualTo(65);
    }

    @Test
    @DisplayName("the lenient collection under a refused record stops at the cap")
    void lenientCollectionStops() {
        AtomicInteger nexts = new AtomicInteger();
        SourceRecordWalker.Lenient read =
                SourceRecordWalker.lenient(new Holder(new Texts(overThenAfter(nexts))));

        assertThat(read.prohibited().contains(MI_TEXT)).isTrue();
        assertThat(read.prohibited().contains("x")).isFalse();
        assertThat(read.prohibited().contains(AFTER)).isFalse();
        assertThat(nexts.get()).isEqualTo(65);
    }

    /** Whether {@code text} is collected from {@code extra}, under a refused record with 1 Mi units left. */
    private static boolean collected(Object extra, String text) {
        return SourceRecordWalker.lenient(new Holder(new Inner(new Values(FILLER, extra))))
                .prohibited().contains(text);
    }

    @Test
    @DisplayName("under a refused record a map key, an enum and a text leaf over the cap are not collected")
    void lenientCollectionChecksEachSize() {
        String fits = "k".repeat(MI);
        String over = "k".repeat(MI + 1);
        assertThat(collected(Map.of(fits, true), fits)).isTrue();
        assertThat(collected(Map.of(over, true), over)).isFalse();
        assertThat(collected(URI.create(fits), fits)).isTrue();
        assertThat(collected(URI.create(over), over)).isFalse();
        assertThat(collected(List.of("b".repeat(MI - 4), Colour.BLUE), "BLUE")).isTrue();
        assertThat(collected(List.of("b".repeat(MI - 3), Colour.BLUE), "BLUE")).isFalse();
    }

    @Test
    @DisplayName("a lenient walk that reaches the cap on a key or a node keeps the entries before it")
    void lenientKeepsEarlierEntries() {
        String long1 = "k".repeat(MI);
        Map<String, Boolean> map = new LinkedHashMap<>();
        map.put("first", true);
        map.put(long1, true);
        ObjectNode object = JsonNodeFactory.instance.objectNode().put("first", true).put(long1, true);
        ObjectNode leaves = JsonNodeFactory.instance.objectNode().put("a", "b").put("c", long1);

        for (Object extra : List.of(map, object, leaves)) {
            JsonNode tree = SourceRecordWalker.lenient(new Values(FILLER, extra)).tree();
            assertThat(tree.get("extra").size()).isEqualTo(1);
        }
    }
}
