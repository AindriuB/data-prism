package io.github.aindriub.dataprism.core.engine;

import com.fasterxml.jackson.annotation.JacksonAnnotationsInside;
import io.github.aindriub.dataprism.core.refusal.PrivacyRefusedException;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.ValueSerializer;
import tools.jackson.databind.node.ObjectNode;
import tools.jackson.databind.ser.impl.UnknownSerializer;
import tools.jackson.databind.ser.std.ToStringSerializer;
import tools.jackson.databind.util.TokenBuffer;

import java.io.File;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;
import java.net.URI;
import java.net.URL;
import java.nio.file.Path;
import java.time.Duration;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.Collection;
import java.util.Currency;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.ServiceLoader;
import java.util.Set;
import java.util.TimeZone;
import java.util.UUID;
import java.util.concurrent.DelayQueue;
import java.util.concurrent.Delayed;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.catchThrowableOfType;

/** The startup and serializer rules on which classes a source model may hold. */
class SourceModelsMutantsTest {

    record Contact(String name) {
    }

    static class Bean {
    }

    static class UserList extends ArrayList<String> {
    }

    abstract static class Base {
    }

    enum Plain { ONE }

    /** Each constant has a body, so its class is a subclass of the enum and not an enum itself. */
    enum Bodied {
        ONE {
            @Override
            int number() {
                return 1;
            }
        };

        abstract int number();
    }

    @Retention(RetentionPolicy.RUNTIME)
    @Target(ElementType.RECORD_COMPONENT)
    @JacksonAnnotationsInside
    @interface OnTheComponentOnly {
    }

    record Marked(@OnTheComponentOnly String name) {
    }

    interface Keyed<K> extends Map<K, String> {
        @Override default int size() { return 0; }
        @Override default boolean isEmpty() { return true; }
        @Override default boolean containsKey(Object key) { return false; }
        @Override default boolean containsValue(Object value) { return false; }
        @Override default String get(Object key) { return null; }
        @Override default String put(K key, String value) { throw new UnsupportedOperationException(); }
        @Override default String remove(Object key) { throw new UnsupportedOperationException(); }
        @Override default void putAll(Map<? extends K, ? extends String> map) { throw new UnsupportedOperationException(); }
        @Override default void clear() { throw new UnsupportedOperationException(); }
        @Override default Set<K> keySet() { return Set.of(); }
        @Override default Collection<String> values() { return List.of(); }
        @Override default Set<Map.Entry<K, String>> entrySet() { return Set.of(); }
    }

    record ByBuilder(String a) implements Keyed<StringBuilder> {
    }

    record Delays(DelayQueue<Delayed> waiting) {
    }

    record ListArraysByName(Map<String, List<Contact>[]> byName) {
    }

    record TextArraysByName(Map<String, List<String>[]> byName) {
    }

    record NumbersByName(Map<String, List<? extends Number>> byName) {
    }

    record ListArrays(List<String>[] lists) {
    }

    private static String codeOf(Runnable action) {
        PrivacyRefusedException refused = catchThrowableOfType(PrivacyRefusedException.class, action::run);
        return refused == null ? null : refused.code();
    }

    @Test
    void anAnnotationThatReachesTheRecordComponentAloneIsRefused() {
        assertThat(codeOf(() -> SourceModels.require(Marked.class))).isEqualTo(SourceModels.JACKSON_ANNOTATION_CODE);
    }

    // The components are all text; only the reader sees that the record is a map keyed by a StringBuilder.
    @Test
    void aRecordThatTheReaderCannotKeyIsRefusedAtStartup() {
        assertThat(codeOf(() -> SourceModels.require(ByBuilder.class))).isEqualTo(SourceModels.CODE);
    }

    // leafClass is skipped for a Collection, so only the getter check in walk refuses a DelayQueue.
    @Test
    void aJdkCollectionThatTheReaderCannotBuildIsRefusedAtStartup() {
        assertThat(codeOf(() -> SourceModels.require(Delays.class))).isEqualTo(SourceModels.CODE);
    }

    @Test
    void aRecordInAGenericArrayThatIsAMapValueIsRefused() {
        assertThat(codeOf(() -> SourceModels.require(ListArraysByName.class)))
                .isEqualTo(SourceModels.MAP_OF_RECORD_CODE);
        assertThatCode(() -> SourceModels.require(TextArraysByName.class)).doesNotThrowAnyException();
        assertThatCode(() -> SourceModels.require(NumbersByName.class)).doesNotThrowAnyException();
        assertThatCode(() -> SourceModels.require(ListArrays.class)).doesNotThrowAnyException();
    }

    @Test
    void onlyAJdkScalarOrBinaryClassIsALeaf() {
        for (Class<?> leaf : List.of(int.class, byte[].class, char[].class, String.class, UUID.class, Path.class)) {
            assertThat(SourceModels.leafClass(leaf)).as(leaf.getSimpleName()).isTrue();
        }
        for (Class<?> other : List.of(String[].class, int[].class, Contact.class, Bean.class, List.class, Map.class,
                RuntimeException.class, ServiceLoader.class)) {
            assertThat(SourceModels.leafClass(other)).as(other.getSimpleName()).isFalse();
        }
    }

    @Test
    void aMapKeyIsOneOfTheTypesWithADefinedText() {
        for (Class<?> key : List.of(Object.class, String.class, Plain.class, Bodied.ONE.getClass(), Enum.class,
                long.class, Integer.class, Boolean.class, Character.class, UUID.class, Locale.class, Date.class,
                Calendar.class, Class.class, URI.class, URL.class, Currency.class, TimeZone.class, LocalDate.class,
                Duration.class, ZoneOffset.class, byte[].class)) {
            assertThatCode(() -> SourceModels.refuseKey(key)).as(key.getSimpleName()).doesNotThrowAnyException();
        }
        for (Class<?> key : List.of(StringBuilder.class, File.class, Bean.class, Contact.class)) {
            assertThat(codeOf(() -> SourceModels.refuseKey(key))).as(key.getSimpleName()).isEqualTo(SourceModels.CODE);
        }
    }

    // An interface or an abstract class says nothing about the key used; each key is checked as it is written.
    @Test
    void aDeclaredKeyIsCheckedAtStartupOnlyWhereItsClassIsTheKeysClass() {
        for (Class<?> key : List.of(CharSequence.class, Base.class, Bodied.class, String.class)) {
            assertThatCode(() -> SourceModels.refuseDeclaredKey(key)).as(key.getSimpleName())
                    .doesNotThrowAnyException();
        }
        assertThat(codeOf(() -> SourceModels.refuseDeclaredKey(Bean.class))).isEqualTo(SourceModels.CODE);
        assertThat(codeOf(() -> SourceModels.refuseDeclaredKey(StringBuilder.class))).isEqualTo(SourceModels.CODE);
    }

    @Test
    void aUserSubclassOfACollectionIsRefused() {
        assertThatCode(() -> SourceModels.refuseContainer(ArrayList.class)).doesNotThrowAnyException();
        assertThatCode(() -> SourceModels.refuseContainer(Contact.class)).doesNotThrowAnyException();
        assertThat(codeOf(() -> SourceModels.refuseContainer(UserList.class))).isEqualTo(SourceModels.CODE);
    }

    @Test
    void aUserClassIsRefusedAndRecordsEnumsNodesJdkAndJacksonClassesAreNot() {
        for (Class<?> passes : List.of(Bean[].class, Contact.class, String.class, Plain.class,
                Bodied.ONE.getClass(), ObjectNode.class, TokenBuffer.class)) {
            assertThatCode(() -> SourceModels.refuseUserClass(passes)).as(passes.getSimpleName())
                    .doesNotThrowAnyException();
        }
        assertThat(codeOf(() -> SourceModels.refuseUserClass(Bean.class))).isEqualTo(SourceModels.CODE);
    }

    @Test
    void aClassReadByGettersOrAUserClassIsRefusedByItsSerializer() {
        ValueSerializer<?> getters = new UnknownSerializer();
        ValueSerializer<?> text = ToStringSerializer.instance;

        for (Class<?> passes : List.of(Contact.class, ObjectNode.class)) {
            assertThatCode(() -> SourceModels.refuseSerializer(passes, getters)).doesNotThrowAnyException();
        }
        for (Class<?> passes : List.of(UUID.class, Plain.class, Bodied.ONE.getClass())) {
            assertThatCode(() -> SourceModels.refuseSerializer(passes, text)).as(passes.getSimpleName())
                    .doesNotThrowAnyException();
        }
        assertThat(codeOf(() -> SourceModels.refuseSerializer(UUID.class, getters))).isEqualTo(SourceModels.CODE);
        assertThat(codeOf(() -> SourceModels.refuseSerializer(Bean.class, text))).isEqualTo(SourceModels.CODE);
    }

    @Test
    void anAnonymousClassIsNamedWithoutItsPackage() {
        Object anonymous = new Object() {
        };

        assertThat(SourceModels.refusalAt(anonymous.getClass(), "$.v").getMessage())
                .startsWith("SOURCE_MODEL_NOT_A_RECORD at $.v: SourceModelsMutantsTest$");
    }
}
