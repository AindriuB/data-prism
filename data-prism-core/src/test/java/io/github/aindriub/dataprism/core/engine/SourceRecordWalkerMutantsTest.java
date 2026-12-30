package io.github.aindriub.dataprism.core.engine;

import io.github.aindriub.dataprism.core.refusal.PrivacyRefusedException;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.DecimalNode;
import tools.jackson.databind.node.JsonNodeFactory;
import tools.jackson.databind.node.ObjectNode;

import java.io.IOException;
import java.io.Serializable;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.nio.ByteBuffer;
import java.util.AbstractList;
import java.util.AbstractMap;
import java.util.AbstractSet;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.Optional;
import java.util.ServiceLoader;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.FutureTask;
import java.util.concurrent.atomic.AtomicMarkableReference;
import java.util.concurrent.atomic.AtomicReference;
import java.util.concurrent.atomic.AtomicReferenceArray;
import java.util.concurrent.atomic.AtomicStampedReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowableOfType;

record WalkerFreshPart(String name) {
}

/** Top level, so a copy from another loader stands on its own. */
record WalkerFreshRecord(String first, WalkerFreshPart second) {
}

/** The walker's bounds and refusals that no other test reaches. All values are invented. */
class SourceRecordWalkerMutantsTest {

    record Contact(String name) {
    }

    record AtObject(Object v) {
    }

    record AtNode(JsonNode v) {
    }

    record Numbers(int[] v) {
    }

    record ByName(Map<String, Contact> v) {
    }

    record Box<T>(T held) {
    }

    record Boxes(List<Box<String>> v) {
    }

    record Listed(Contact[] v) {
    }

    record Grid(Contact[][] v) {
    }

    record Groups(List<Contact>[] v) {
    }

    record Loose(Serializable[] v) {
    }

    record Items(List<Object> v) {
    }

    record Buffers(List<ByteBuffer> v) {
    }

    private static PrivacyRefusedException refusalOf(Object source) {
        return catchThrowableOfType(PrivacyRefusedException.class, () -> SourceRecordWalker.of(source));
    }

    private static void assertRefused(Object source, String code) {
        PrivacyRefusedException refused = refusalOf(source);
        assertThat(refused).as("refused with %s", code).isNotNull();
        assertThat(refused.code()).isEqualTo(code);
    }

    // ------------------------------------------------------------------ depth

    private static Object nested(int levels, String kind) {
        Object out = "leaf";
        for (int i = 0; i < levels; i++) {
            out = kind.equals("array") ? new Object[] {out} : Map.of("k", out);
        }
        return out;
    }

    private static JsonNode nestedNode(int levels, boolean arrays) {
        JsonNode out = JsonNodeFactory.instance.stringNode("leaf");
        for (int i = 0; i < levels; i++) {
            out = arrays ? JsonNodeFactory.instance.arrayNode().add(out)
                    : JsonNodeFactory.instance.objectNode().set("k", out);
        }
        return out;
    }

    // The record is level 0, so 63 containers under its component are the last ones allowed.
    @Test
    void arraysMapsAndNodesNestedBeyondTheDepthBoundAreRefused() {
        for (String kind : List.of("array", "map")) {
            assertThat(refusalOf(new AtObject(nested(63, kind)))).as(kind).isNull();
            assertRefused(new AtObject(nested(64, kind)), SourceModels.TOO_DEEP_CODE);
        }
        for (boolean arrays : new boolean[] {false, true}) {
            assertThat(refusalOf(new AtNode(nestedNode(63, arrays)))).isNull();
            assertRefused(new AtNode(nestedNode(64, arrays)), SourceModels.TOO_DEEP_CODE);
        }
    }

    // ------------------------------------------------------------------ size

    @Test
    void anArrayWithMoreElementsThanTheWalkVisitsIsRefused() {
        assertRefused(new Numbers(new int[SourceRecordWalker.MAX_NODES]), SourceTree.SOURCE_TREE_TOO_LARGE);
    }

    @Test
    void aJsonObjectWithMorePropertiesThanTheWalkVisitsIsRefused() {
        ObjectNode node = JsonNodeFactory.instance.objectNode();
        for (int i = 0; i < SourceRecordWalker.MAX_NODES; i++) {
            node.put("k" + i, true);
        }

        assertRefused(new AtNode(node), SourceTree.SOURCE_TREE_TOO_LARGE);
    }

    /** A map of {@code size} entries, made as they are read and counted. */
    private static Map<Integer, Boolean> lazyMap(int size, int[] reads) {
        return Collections.unmodifiableMap(new AbstractMap<Integer, Boolean>() {
            @Override
            public java.util.Set<Map.Entry<Integer, Boolean>> entrySet() {
                return new AbstractSet<>() {
                    @Override
                    public Iterator<Map.Entry<Integer, Boolean>> iterator() {
                        return counting(size, reads, i -> Map.entry(i, true));
                    }

                    @Override
                    public int size() {
                        return size;
                    }
                };
            }
        });
    }

    private static <T> Iterator<T> counting(int size, int[] reads, java.util.function.IntFunction<T> element) {
        return new Iterator<>() {
            private int next;

            @Override
            public boolean hasNext() {
                return next < size;
            }

            @Override
            public T next() {
                if (!hasNext()) {
                    throw new NoSuchElementException();
                }
                reads[0]++;
                return element.apply(next++);
            }
        };
    }

    // An entry and its value are a position each, after the record and the map itself.
    @Test
    void aMapIsNotReadPastTheNodeCap() {
        int[] reads = {0};

        assertRefused(new AtObject(lazyMap(600_000, reads)), SourceTree.SOURCE_TREE_TOO_LARGE);
        assertThat(reads[0]).isEqualTo((SourceRecordWalker.MAX_NODES - 2) / 2);
    }

    // The lenient walk of a refused holder: the reference, the list, then one position for each element.
    @Test
    void theLenientWalkDoesNotReadAListPastTheNodeCap() {
        int[] reads = {0};
        List<Boolean> list = Collections.unmodifiableList(new AbstractList<Boolean>() {
            @Override
            public Iterator<Boolean> iterator() {
                return counting(SourceRecordWalker.MAX_NODES, reads, i -> true);
            }

            @Override
            public Boolean get(int index) {
                return true;
            }

            @Override
            public int size() {
                return SourceRecordWalker.MAX_NODES;
            }
        });

        SourceRecordWalker.lenient(new AtObject(new AtomicReference<>(list)));

        // The record, the reference and the list are the three positions before the elements.
        assertThat(reads[0]).isEqualTo(SourceRecordWalker.MAX_NODES - 3);
    }

    // A buffer is written from its position, so only what remains counts against the unit cap.
    @Test
    void aByteBufferIsCountedByWhatRemainsOfIt() {
        byte[] shared = new byte[SourceRecordWalker.MAX_UNITS / 2 + 1];
        ByteBuffer first = ByteBuffer.wrap(shared, shared.length - 1, 1);
        ByteBuffer second = ByteBuffer.wrap(shared, shared.length - 1, 1);

        assertThat(refusalOf(new Buffers(List.of(first, second)))).isNull();
    }

    @Test
    void aDecimalWhoseZerosCannotBeStrippedIsKept() {
        BigDecimal number = new BigDecimal(BigInteger.TEN, Integer.MIN_VALUE);

        JsonNode tree = SourceRecordWalker.of(new AtNode(DecimalNode.valueOf(number)));

        assertThat(tree.get("v").isNumber()).isTrue();
        assertThat(tree.get("v").decimalValue()).isEqualTo(number);
    }

    // ------------------------------------------------------------------ declared types

    @Test
    @SuppressWarnings("unchecked")
    void aMapValueOrAGenericPositionThatDeclaresARecordHoldsNothingElse() {
        Map<String, Contact> byName = new HashMap<>();
        ((Map<String, Object>) (Map<?, ?>) byName).put("k", "ada@example.invalid");
        List<Box<String>> boxes = new ArrayList<>();
        ((List<Object>) (List<?>) boxes).add("ada@example.invalid");

        assertRefused(new ByName(byName), SourceModels.RECORD_NOT_DECLARED_CODE);
        assertRefused(new Boxes(boxes), SourceModels.RECORD_NOT_DECLARED_CODE);
    }

    @Test
    @SuppressWarnings("unchecked")
    void aRecordInsideAnArrayOfArraysOrOfListsIsRefused() {
        Contact ada = new Contact("Ada");

        assertThat(refusalOf(new Listed(new Contact[] {ada}))).isNull();
        assertRefused(new Grid(new Contact[][] {{ada}}), SourceModels.NESTED_COLLECTION_OF_RECORD_CODE);
        assertRefused(new Groups((List<Contact>[]) new List<?>[] {List.of(ada)}),
                SourceModels.NESTED_COLLECTION_OF_RECORD_CODE);
    }

    // Only a declared array or collection is a level, so an array held as something else adds none.
    @Test
    void anArrayHeldAsAnUnrelatedDeclaredTypeAddsNoLevel() {
        Object[] inner = {new Contact("Ada")};

        assertRefused(new Loose(new Serializable[] {inner}), SourceModels.RECORD_NOT_DECLARED_CODE);
    }

    // ------------------------------------------------------------------ refusals

    @Test
    void aJdkClassThatWouldBeWrittenAsAStructureIsRefused() {
        assertRefused(new AtObject(ServiceLoader.load(Runnable.class)), SourceModels.CODE);
    }

    @Test
    void anAnonymousClassIsNamedWithoutItsPackage() {
        Object anonymous = new Object() {
        };

        PrivacyRefusedException refused = refusalOf(new AtObject(anonymous));

        assertThat(refused.getMessage()).contains(": SourceRecordWalkerMutantsTest$").doesNotContain("dataprism");
    }

    @Test
    void aRefusalRaisedByAReadKeepsItsCodeAndTakesThePathOfTheRead() {
        List<Object> failing = Collections.unmodifiableList(new AbstractList<Object>() {
            @Override
            public Object get(int index) {
                throw new IllegalStateException(new PrivacyRefusedException("SOURCE_INVENTED", "$", "a reason"));
            }

            @Override
            public int size() {
                return 1;
            }
        });

        PrivacyRefusedException refused = refusalOf(new Items(failing));

        assertThat(refused.code()).isEqualTo("SOURCE_INVENTED");
        assertThat(refused.getMessage()).isEqualTo("SOURCE_INVENTED at $.v: a reason");
    }

    /** A chain of {@code wrappers} exceptions around a refusal. */
    private static Throwable wrapped(PrivacyRefusedException refusal, int wrappers) {
        Throwable out = refusal;
        for (int i = 0; i < wrappers; i++) {
            out = new IllegalStateException(out);
        }
        return out;
    }

    @Test
    void theCauseChainIsSearchedForARefusalOnlySoFar() {
        var refusal = new PrivacyRefusedException("SOURCE_INVENTED", "$", "a reason");

        assertThat(SourceRecordWalker.refusalIn(refusal)).isSameAs(refusal);
        assertThat(SourceRecordWalker.refusalIn(wrapped(refusal, 31))).isSameAs(refusal);
        assertThat(SourceRecordWalker.refusalIn(wrapped(refusal, 32))).isNull();
    }

    @Test
    void aCauseChainThatLoopsNeverEndsOrThrowsHoldsNoRefusal() {
        var first = new RuntimeException();
        var second = new RuntimeException(first);
        first.initCause(second);
        class Endless extends RuntimeException {
            @Override
            public synchronized Throwable getCause() {
                return new Endless();
            }
        }
        var broken = new RuntimeException() {
            @Override
            public synchronized Throwable getCause() {
                throw new IllegalStateException();
            }
        };

        assertThat(SourceRecordWalker.refusalIn(first)).isNull();
        assertThat(SourceRecordWalker.refusalIn(new Endless())).isNull();
        assertThat(SourceRecordWalker.refusalIn(broken)).isNull();
    }

    // ------------------------------------------------------------------ the lenient walk

    /** Each holder holds an array that holds a value and the holder again. */
    private static List<Object> selfHolding(Object[] loop) throws Exception {
        AtomicReference<Object> reference = new AtomicReference<>(loop);
        AtomicReferenceArray<Object> array = new AtomicReferenceArray<>(new Object[] {loop});
        AtomicStampedReference<Object> stamped = new AtomicStampedReference<>(loop, 0);
        AtomicMarkableReference<Object> markable = new AtomicMarkableReference<>(loop, false);
        CompletableFuture<Object> future = CompletableFuture.completedFuture(loop);
        FutureTask<Object> task = new FutureTask<>(() -> loop);
        task.run();
        return List.of(reference, array, stamped, markable, future, task, Optional.of(loop), new AtObject(loop),
                Collections.singletonList(loop), Map.of("key", loop));
    }

    // A value that holds itself must end the walk at the depth bound, and what it holds stays prohibited.
    @Test
    void theLenientWalkEndsOnAValueThatHoldsItself() throws Exception {
        for (int i = 0; i < 10; i++) {
            Object[] loop = new Object[2];
            Object holder = selfHolding(loop).get(i);
            loop[0] = "ada@example.invalid";
            loop[1] = holder;

            var lenient = SourceRecordWalker.lenient(new AtObject(new AtomicReference<>(holder)));

            assertThat(lenient.prohibited()).as(holder.getClass().getSimpleName()).contains("ada@example.invalid");
        }
    }

    // ------------------------------------------------------------------ record handles

    /** Defines the two fresh records itself, so they are new classes whose handles no earlier test built. */
    private static final class Copies extends ClassLoader {
        Copies() {
            super(WalkerFreshRecord.class.getClassLoader());
        }

        @Override
        protected Class<?> loadClass(String name, boolean resolve) throws ClassNotFoundException {
            if (!name.startsWith(WalkerFreshRecord.class.getPackageName() + ".WalkerFresh")) {
                return super.loadClass(name, resolve);
            }
            Class<?> loaded = findLoadedClass(name);
            if (loaded != null) {
                return loaded;
            }
            try (var in = getParent().getResourceAsStream(name.replace('.', '/') + ".class")) {
                byte[] bytes = in.readAllBytes();
                return defineClass(name, bytes, 0, bytes.length);
            } catch (IOException e) {
                throw new ClassNotFoundException(name, e);
            }
        }
    }

    private static Object make(Class<?> type, Object... values) throws Exception {
        var constructor = type.getDeclaredConstructors()[0];
        constructor.setAccessible(true);
        return constructor.newInstance(values);
    }

    private static Object fresh() throws Exception {
        var copies = new Copies();
        Class<?> part = copies.loadClass(WalkerFreshPart.class.getName());
        return make(copies.loadClass(WalkerFreshRecord.class.getName()), "one", make(part, "two"));
    }

    @Test
    void aRecordClassIsReadByItsFieldsTheFirstTimeItIsSeen() throws Exception {
        JsonNode tree = SourceRecordWalker.of(fresh());

        assertThat(tree.toString()).isEqualTo("{\"first\":\"one\",\"second\":{\"name\":\"two\"}}");
    }

    @Test
    void aRecordClassWhoseFieldsAreClosedIsRefused() throws Exception {
        var real = SourceRecordWalker.lookups;
        Object record = fresh();
        SourceRecordWalker.lookups = type -> {
            if (type == record.getClass()) {
                throw new IllegalAccessException();
            }
            return real.lookup(type);
        };
        try {
            assertRefused(record, SourceModels.NOT_READABLE_CODE);
        } finally {
            SourceRecordWalker.lookups = real;
        }
    }
}
