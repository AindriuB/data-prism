package io.github.aindriub.dataprism.core.link;

import io.github.aindriub.dataprism.core.link.LinkOpenResult.Opened;
import io.github.aindriub.dataprism.core.link.LinkOpenResult.Refused;
import io.github.aindriub.dataprism.core.link.LinkTestSupport.MapKeys;
import io.github.aindriub.dataprism.core.link.LinkTestSupport.TestClock;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.MethodSource;

import java.io.ByteArrayOutputStream;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Stream;

import static io.github.aindriub.dataprism.core.link.LinkTestSupport.*;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class CollectionPageLinkTest {

    private static final byte[] K1 = material(1, 32);
    private static final String TARGET = "source-one";
    private static final int EXPIRY_AT = 1 + 1 + 2;
    private static final int TARGET_AT = EXPIRY_AT + 8 + 1;
    private static final int RELATION_AT = TARGET_AT + TARGET.length();
    private static final int HEADER = RELATION_AT + 1 + 12;

    private TestClock clock;
    private MapKeys provider;
    private LinkCodec codec;
    private final LinkBinding binding = binding("case-1", "alice");

    @BeforeEach
    void setUp() {
        clock = new TestClock(T0);
        // ka and kb hold identical material, so only the associated data can tell the ids apart.
        provider = new MapKeys().with("k1", K1).with("ka", material(7, 32)).with("kb", material(7, 32));
        codec = codec(provider, settings("k1", true, Duration.ofSeconds(30)), clock);
    }

    private static CollectionPagePayload payload() {
        return new CollectionPagePayload(linkId(), T0, TARGET, "thing",
                "subject-7781".getBytes(StandardCharsets.UTF_8), "ns-a", "depots[2].scans", 40,
                material(60, 12), 25);
    }

    private static Set<LinkRelation> collectionPages() {
        return Set.of(LinkRelation.COLLECTION_PAGE);
    }

    private String sealed(LinkPayload payload) {
        return codec.seal(payload, binding).orElseThrow().token();
    }

    private static Refused refused(LinkOpenResult result) {
        assertThat(result).isInstanceOf(Refused.class);
        return (Refused) result;
    }

    // ---- round trip and relation ----

    @Test
    void aSealedPageLinkOpensToAnEqualValue() {
        Opened opened = (Opened) codec.open(sealed(payload()), binding, collectionPages());
        assertThat(opened.payload()).isEqualTo(payload()).hasSameHashCodeAs(payload());
        assertThat(opened.payload().relation()).isEqualTo(LinkRelation.COLLECTION_PAGE);
    }

    @Test
    void aRootReadWithNoBoundaryRoundTripsAtTheLargestOffsetAndCount() {
        CollectionPagePayload root = new CollectionPagePayload(linkId(), T0, TARGET, "thing",
                material(3, 64), "", "scans", Integer.MAX_VALUE, new byte[12], 65535);
        assertThat(((Opened) codec.open(sealed(root), binding, collectionPages())).payload()).isEqualTo(root);
    }

    static Stream<Set<LinkRelation>> otherAcceptedSets() {
        return Stream.of(follows(), pages());
    }

    @ParameterizedTest
    @MethodSource("otherAcceptedSets")
    void anotherAcceptedSetIsWrongToolAndNotCounted(Set<LinkRelation> accepted) {
        Refused refused = refused(codec.open(sealed(payload()), binding, accepted));
        assertThat(refused.reason()).isEqualTo(LinkReason.WRONG_TOOL);
        assertThat(refused.counted()).isFalse();
    }

    // ---- binding ----

    /** One row for each item of the associated data, changing that item alone. */
    enum AadItem { VERSION, KEY_ID, EXPIRY, TARGET, RELATION, SCOPE_ID, CALLER_TAG }

    @ParameterizedTest
    @EnumSource(AadItem.class)
    void eachAssociatedDataItemIsAuthenticated(AadItem item) throws Exception {
        LinkCodec underKa = codec(provider, settings("ka", true, Duration.ofSeconds(30)), clock);
        byte[] raw = raw(underKa.seal(payload(), binding).orElseThrow().token());
        LinkBinding opener = binding;
        switch (item) {
            case VERSION -> raw = LinkVectors.reauthenticate(material(7, 32), "case-1", "alice", true, raw, 2, null);
            case KEY_ID -> raw[3] = 'b';
            case EXPIRY -> raw[EXPIRY_AT + 7] ^= 0x01;
            case TARGET -> raw[TARGET_AT] ^= 0x01;
            case RELATION -> raw[RELATION_AT] = (byte) LinkRelation.CATALOG_PAGE.code();
            case SCOPE_ID -> raw = LinkVectors.reauthenticate(
                    material(7, 32), "case-1", "alice", true, raw, null, "case-2");
            case CALLER_TAG -> opener = binding("case-1", "bob");
        }
        Refused refused = refused(underKa.open(token(raw), opener, collectionPages()));
        assertThat(refused.reason()).isEqualTo(LinkReason.AUTH_FAILED);
        assertThat(refused.counted()).isTrue();
    }

    @Test
    void anyOneHeaderByteChangedIsRefused() {
        byte[] raw = raw(sealed(payload()));
        for (int at = 0; at < HEADER; at++) {
            byte[] changed = raw.clone();
            changed[at] ^= 0x01;
            assertThat(codec.open(token(changed), binding, collectionPages())).as("byte " + at)
                    .isInstanceOf(Refused.class);
        }
    }

    @Test
    void anotherScopeIsRefused() {
        assertThat(refused(codec.open(sealed(payload()), binding("case-2", "alice"), collectionPages())).reason())
                .isEqualTo(LinkReason.AUTH_FAILED);
    }

    @Test
    void anUnboundCallerLinkOpensForAnotherPrincipal() {
        LinkCodec unbound = codec(provider, settings("k1", false, Duration.ofSeconds(30)), clock);
        String token = unbound.seal(payload(), binding).orElseThrow().token();
        assertThat(unbound.open(token, binding("case-1", "bob"), collectionPages())).isInstanceOf(Opened.class);
    }

    @Test
    void anExpiredPageLinkIsRefused() {
        String token = sealed(payload());
        clock.advance(Duration.ofMinutes(31));
        assertThat(refused(codec.open(token, binding, collectionPages())).reason()).isEqualTo(LinkReason.EXPIRED);
    }

    // ---- size ----

    @Test
    void theWorstCaseIs576BytesAnd768Characters() {
        assertThat(LinkLayout.worstCaseCollectionPageBytes()).isEqualTo(576);
        assertThat(LinkLayout.base64Length(LinkLayout.worstCaseCollectionPageBytes())).isEqualTo(768);
    }

    private static final String ID16 = "A".repeat(16);

    private LinkCodec wide(int maxLength) {
        MapKeys keys = new MapKeys().with(ID16, K1);
        return codec(keys, new LinkSettings(ID16, Optional.of(Duration.ofMinutes(30)), maxLength, true,
                Duration.ZERO), clock);
    }

    private static CollectionPagePayload sized(int target, int key) {
        return new CollectionPagePayload(linkId(), T0, "t".repeat(target), "e".repeat(64), material(1, key),
                "n".repeat(32), "p".repeat(64), 7, material(60, 12), 100);
    }

    @Test
    void aLinkOfExactlyMaxLengthIsIssuedAndOpens() {
        LinkCodec exact = wide(768);
        String token = exact.seal(sized(64, 256), binding).orElseThrow().token();
        assertThat(token).hasSize(768);
        assertThat(raw(token)).hasSize(576);
        assertThat(exact.open(token, binding, collectionPages())).isInstanceOf(Opened.class);
    }

    @Test
    void oneCharacterOverMaxLengthIsOmittedAsTooLong() {
        assertThat(wide(767).sealDetailed(sized(64, 256), binding))
                .isEqualTo(new SealResult.Omitted(SealResult.OmitReason.TOO_LONG));
    }

    @Test
    void aTargetOver64BytesIsOmittedAsTargetTooLong() {
        assertThat(codec.sealDetailed(sized(65, 5), binding))
                .isEqualTo(new SealResult.Omitted(SealResult.OmitReason.TARGET_TOO_LONG));
    }

    @Test
    void aKeyOver256BytesIsOmittedAsKeyTooLong() {
        assertThat(codec.sealDetailed(sized(10, 257), binding))
                .isEqualTo(new SealResult.Omitted(SealResult.OmitReason.KEY_TOO_LONG));
    }

    // ---- parsing ----

    /** The plaintext layout, written out here independently of the codec. */
    private static final class Plain {
        byte[] entityType = "thing".getBytes(StandardCharsets.UTF_8);
        byte[] namespace = "ns-a".getBytes(StandardCharsets.UTF_8);
        byte[] key = "subject-7781".getBytes(StandardCharsets.UTF_8);
        int padded = 64;
        byte padding = 0;
        byte[] path = "depots[2].scans".getBytes(StandardCharsets.UTF_8);
        int offset = 40;
        int pageRecords = 25;
        int trailing = 0;

        byte[] bytes() {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            out.writeBytes(linkId());
            out.writeBytes(ByteBuffer.allocate(8).putLong(T0.getEpochSecond()).array());
            out.write(0);
            out.write(entityType.length);
            out.writeBytes(entityType);
            out.write(namespace.length);
            out.writeBytes(namespace);
            out.write(key.length >>> 8);
            out.write(key.length);
            out.writeBytes(key);
            for (int i = key.length; i < padded; i++) {
                out.write(i == padded - 1 ? padding : 0);
            }
            out.write(path.length);
            out.writeBytes(path);
            out.writeBytes(ByteBuffer.allocate(4).putInt(offset).array());
            out.writeBytes(material(60, 12));
            out.write(pageRecords >>> 8);
            out.write(pageRecords);
            out.writeBytes(new byte[trailing]);
            return out.toByteArray();
        }
    }

    private LinkOpenResult openWithPlaintext(byte[] plain) throws Exception {
        byte[] resealed = LinkVectors.reseal(K1, "case-1", "alice", true, raw(sealed(payload())), plain);
        return codec.open(token(resealed), binding, collectionPages());
    }

    @Test
    void theSealedPlaintextIsTheDocumentedLayout() throws Exception {
        assertThat(LinkVectors.decrypt(K1, "case-1", "alice", true, raw(sealed(payload()))))
                .isEqualTo(new Plain().bytes());
    }

    /** One malformation each. */
    enum Bad {
        TRAILING_BYTE, NON_ZERO_PADDING, ENTITY_TYPE_OVER_CAP, NAMESPACE_OVER_CAP, KEY_OVER_CAP, PATH_OVER_CAP,
        EMPTY_KEY, EMPTY_ENTITY_TYPE, EMPTY_PATH, NEGATIVE_OFFSET, NO_PAGE_RECORDS
    }

    @ParameterizedTest
    @EnumSource(Bad.class)
    void aMalformedPayloadDoesNotParseAndIsNotCounted(Bad bad) throws Exception {
        Plain plain = new Plain();
        switch (bad) {
            case TRAILING_BYTE -> plain.trailing = 1;
            case NON_ZERO_PADDING -> plain.padding = 1;
            case ENTITY_TYPE_OVER_CAP -> plain.entityType = material(65, 65);
            case NAMESPACE_OVER_CAP -> plain.namespace = "n".repeat(33).getBytes(StandardCharsets.UTF_8);
            case KEY_OVER_CAP -> {
                plain.key = material(1, 257);
                plain.padded = 320;
            }
            case PATH_OVER_CAP -> plain.path = "p".repeat(65).getBytes(StandardCharsets.UTF_8);
            case EMPTY_KEY -> {
                plain.key = new byte[0];
                plain.padded = 0;
            }
            case EMPTY_ENTITY_TYPE -> plain.entityType = new byte[0];
            case EMPTY_PATH -> plain.path = new byte[0];
            case NEGATIVE_OFFSET -> plain.offset = -1;
            case NO_PAGE_RECORDS -> plain.pageRecords = 0;
        }
        Refused refused = refused(openWithPlaintext(plain.bytes()));
        assertThat(refused.reason()).isEqualTo(LinkReason.MALFORMED);
        assertThat(refused.counted()).isFalse();
    }

    @Test
    void aGroupLinkIsNeverOpened() throws Exception {
        byte[] raw = raw(sealed(payload()));
        byte[] header = raw.clone();
        header[RELATION_AT] = (byte) LinkRelation.GROUP.code();
        byte[] group = LinkVectors.rebind(K1, K1, "case-1", "alice", true, raw, header);
        // A genuine group link: it verifies under the real key, and still does not open.
        assertThat(LinkVectors.decrypt(K1, "case-1", "alice", true, group)).isNotEmpty();
        Refused refused = refused(codec.open(token(group), binding, Set.of(LinkRelation.values())));
        assertThat(refused.reason()).isEqualTo(LinkReason.MALFORMED);
        assertThat(refused.counted()).isFalse();
    }

    // ---- nothing sensitive in a message ----

    @Test
    void noStringFormShowsAKeyPathLabelOrToken() {
        String token = sealed(payload());
        for (Object shown : List.of(payload(), codec.open(token, binding, collectionPages()),
                codec.open(token, binding, follows()), codec.seal(payload(), binding).orElseThrow())) {
            assertThat(shown.toString()).doesNotContain(token, "subject", TARGET, "depots", "thing", "ns-a");
        }
    }

    @Test
    void constructorMessagesNameNoValue() {
        String secret = "subject-secret-" + "x".repeat(80);
        byte[] key = material(3, 5);
        byte[] mark = new byte[12];
        List<Runnable> bad = List.of(
                () -> new CollectionPagePayload(linkId(), T0, TARGET, secret, key, "", "p", 0, mark, 1),
                () -> new CollectionPagePayload(linkId(), T0, TARGET, "e", key, secret, "p", 0, mark, 1),
                () -> new CollectionPagePayload(linkId(), T0, TARGET, "e", key, "", secret, 0, mark, 1));
        for (Runnable construct : bad) {
            assertThatThrownBy(construct::run).isInstanceOf(IllegalArgumentException.class)
                    .satisfies(e -> assertThat(e.getMessage()).doesNotContain("subject-secret"));
        }
    }

    // ---- known answer ----

    /**
     * Relation 0x03 under master material(1,32), key id vec-key, scope case-1, principal alice, nonce a0..ab and
     * the fixed clock, as for the vectors of 0x00 to 0x02 in vectors.properties.
     */
    private static final String KNOWN_ANSWER = "AQd2ZWMta2V5AAAAAHDb34gKc291cmNlLW9uZQOgoaKjpKWmp6ipqquCXtryNEmZVhp29qHKY1dk26hvllafkgNnkXVD5nCB"
            + "zUgJrLn_9S2zSNyLm-tY9eKcZmLrc_p7Cz6mMSiZFEsZ9wNyXeEI3MjQnWJE0_0MYGRRgsS7IPBoiX6T5Zkn02DCphOvGZDF"
            + "Iz9d68Jyt6f2GCHmzAxmYas9FbV-IfDslRQ4SJvTE4mNyqzjRKHxLp8";

    @Test
    void theKnownAnswerForACollectionPageLinkIsPinned() throws Exception {
        MapKeys keys = new MapKeys().with("vec-key", K1);
        byte[] nonce = material(0, 12);
        for (int i = 0; i < nonce.length; i++) {
            nonce[i] = (byte) (0xA0 + i);
        }
        LinkCodec pinned = new LinkCodec(new LinkSettings("vec-key", Optional.of(Duration.ofMinutes(30)), 1024,
                true, Duration.ofSeconds(5)), new LinkKeys(keys, "vec-key", "pseudo-key"), clock,
                () -> nonce.clone());
        assertThat(pinned.seal(payload(), binding).orElseThrow().token()).isEqualTo(KNOWN_ANSWER);
        // The pinned token is what an independent reading of the format decrypts to the documented layout.
        assertThat(LinkVectors.decrypt(K1, "case-1", "alice", true, raw(KNOWN_ANSWER)))
                .isEqualTo(new Plain().bytes());
        assertThat(((Opened) pinned.open(KNOWN_ANSWER, binding, collectionPages())).payload())
                .isEqualTo(payload());
    }
}
