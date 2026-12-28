package io.github.aindriub.dataprism.audit;

import io.github.aindriub.dataprism.audit.format.AuditRecordFormat;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.catchThrowableOfType;

/** The recorder's count against the line the format writes, and the cap applied to it. */
class AuditEntrySizeTest {

    private static final Clock FIXED = Clock.fixed(Instant.parse("2026-01-01T00:00:00Z"), ZoneOffset.UTC);

    /** One, two, three and four UTF-8 bytes. */
    private static final String MULTI_BYTE = "a\u00e9\u20ac\uD83D\uDE00";

    /** Every piece a string is built from, among them each escaped character and unpaired surrogates. */
    private static final String[] PIECES = {"a", "=", " ", "\\", "\\0", "\\e", "\n", "\r", "\u001E", "\u001F",
            "\u007F", "\u0080", "\u07FF", "\u0800", "\uFFFF", "\u00e9", "\u20ac", "\uD83D\uDE00", "\uD83D",
            "\uDE00"};

    private static long lineBytes(AuditEvent event) {
        return AuditRecordFormat.serialize(event).getBytes(StandardCharsets.UTF_8).length + 1L;
    }

    private static AuditEvent event(String text, Set<String> sources, Set<String> rejected,
                                    Map<String, String> dispositions) {
        return new AuditEvent(text, FIXED.instant(), text, text, text, text, text, text, text, text, text, text,
                text, sources, rejected, text, text, 1234567L, text, text, AuditEvent.CURRENT_VERSION,
                dispositions, text, text, "");
    }

    private static void assertCounted(AuditEvent event) {
        assertThat(AuditEntrySize.of(event)).isEqualTo(lineBytes(event));
    }

    @Test
    @DisplayName("escaped characters are counted as they are written")
    void escapedCharacters() {
        String text = "a\\b\nc\rd\u001Ee\u001Ff";
        assertCounted(event(text, Set.of(text), Set.of(text, "x"), Map.of(text, "REFUSED")));
    }

    @Test
    @DisplayName("multi-byte characters and unpaired surrogates are counted in bytes")
    void multiByteAndUnpairedSurrogates() {
        for (String text : new String[] {MULTI_BYTE, "\uD83D", "\uDE00", "\uDE00\uD83D", "\uD83Dx", "\u07FF\u0800"}) {
            assertCounted(event(text, Set.of(text), Set.of(), Map.of(text, "REFUSED")));
        }
    }

    @Test
    @DisplayName("null and empty values are counted as they are written")
    void nullAndEmptyValues() {
        assertCounted(event(null, Set.of(), Set.of(), Map.of()));
        assertCounted(event("", Set.of(), Set.of(), Map.of()));
    }

    @Test
    @DisplayName("an empty set and a set with an empty string are counted apart")
    void emptySetsAndSetsWithAnEmptyString() {
        assertCounted(event("v", Set.of(""), Set.of(), Map.of()));
        assertCounted(event("v", Set.of(), Set.of("", "x"), Map.of()));
    }

    @Test
    @DisplayName("the count equals the serialised line plus one over random values")
    void randomValues() {
        Random random = new Random(355);
        for (int run = 0; run < 2000; run++) {
            Map<String, String> dispositions = new HashMap<>();
            for (int i = random.nextInt(4); i > 0; i--) {
                dispositions.put(text(random), random.nextBoolean() ? "REFUSED" : "REFUSED:SOME_CODE");
            }
            AuditEvent event = new AuditEvent(nullable(random), random.nextBoolean() ? null : FIXED.instant(),
                    nullable(random), nullable(random), nullable(random), nullable(random), nullable(random),
                    nullable(random), nullable(random), nullable(random), nullable(random), nullable(random),
                    nullable(random), set(random), set(random), nullable(random), nullable(random),
                    random.nextLong(), nullable(random), nullable(random), AuditEvent.CURRENT_VERSION,
                    dispositions, nullable(random), nullable(random),
                    random.nextBoolean() ? "" : "trace-" + random.nextInt(1000));
            assertThat(AuditEntrySize.of(event)).as("run %d: %s", run, event).isEqualTo(lineBytes(event));
        }
    }

    private static String text(Random random) {
        StringBuilder text = new StringBuilder();
        for (int i = random.nextInt(6); i > 0; i--) {
            text.append(PIECES[random.nextInt(PIECES.length)]);
        }
        return text.toString();
    }

    private static String nullable(Random random) {
        return random.nextInt(8) == 0 ? null : text(random);
    }

    private static Set<String> set(Random random) {
        Set<String> values = new HashSet<>();
        for (int i = random.nextInt(4); i > 0; i--) {
            values.add(text(random));
        }
        return values;
    }

    // ---- the cap ----

    private static AuditEntry entry() {
        return new AuditEntry("principal-" + MULTI_BYTE, "client-1", "get_entity_context", "CUSTOMER", "SUBJ-1",
                "fp-1", "DEFAULT", "scope-1", "purpose " + MULTI_BYTE, "CASE-1", "ALLOW",
                Set.of("customer-api:ANSWERED"), Set.of(), "corr-1", Map.of("customer-api:/" + MULTI_BYTE, "REFUSED"),
                "", "");
    }

    private static AuditRecorder capped(List<AuditEvent> sink, long cap) {
        return new AuditRecorder(sink::add, FIXED, "writer-1", null, null, AuditChainMode.unkeyed(), cap);
    }

    /** The line length of {@link #entry()} as a recorder's first record. */
    private static long firstEntryBytes() {
        return lineBytes(capped(new ArrayList<>(), Long.MAX_VALUE).record(entry()));
    }

    @Test
    @DisplayName("an entry of exactly the cap and one a byte under it are written")
    void atAndUnderTheCapIsWritten() {
        long size = firstEntryBytes();
        for (long cap : new long[] {size, size + 1}) {
            List<AuditEvent> sink = new ArrayList<>();
            capped(sink, cap).record(entry());
            assertThat(sink).as("cap %d, size %d", cap, size).hasSize(1);
        }
    }

    @Test
    @DisplayName("an entry one byte over the cap is refused with its size and the cap")
    void oneByteOverTheCapIsRefused() {
        long size = firstEntryBytes();
        List<AuditEvent> sink = new ArrayList<>();
        AuditRecorder recorder = capped(sink, size - 1);

        AuditEntryTooLargeException refused = catchThrowableOfType(AuditEntryTooLargeException.class,
                () -> recorder.record(entry()));

        assertThat(refused).isNotNull();
        assertThat(refused.size()).isEqualTo(size);
        assertThat(refused.cap()).isEqualTo(size - 1);
        assertThat(sink).isEmpty();
    }

    @Test
    @DisplayName("the sequence number the event would be written with is part of the count")
    void sequenceNumberIsCounted() {
        List<AuditEvent> sink = new ArrayList<>();
        // The cap is the size at a one-digit sequence number, so the tenth entry is one byte over.
        AuditRecorder recorder = capped(sink, firstEntryBytes());
        for (int i = 1; i <= 9; i++) {
            recorder.record(entry());
        }

        assertThatThrownBy(() -> recorder.record(entry())).isInstanceOf(AuditEntryTooLargeException.class);
        assertThat(sink).hasSize(9);
    }

    @Test
    @DisplayName("the refusal's text holds no field of the entry")
    void refusalHoldsNoFieldOfTheEntry() {
        AuditEntry marked = new AuditEntry("zz-principal", "zz-client", "zz-tool", "zz-type", "zz-subject", "zz-print",
                "zz-profile", "zz-scope", "zz-purpose", "zz-case", "zz-decision", Set.of("zz-source"),
                Set.of("zz-argument"), "zz-correlation", Map.of("zz-source:/zz-field", "REFUSED"), "zz-approval",
                "zz-approver", "zz-external");

        Throwable refused = catchThrowableOfType(AuditEntryTooLargeException.class,
                () -> capped(new ArrayList<>(), 1).record(marked));

        assertThat(refused).isNotNull();
        assertThat(refused.getMessage()).doesNotContain("zz-").doesNotContain("REFUSED");
        assertThat(refused.toString()).doesNotContain("zz-").doesNotContain("REFUSED").doesNotContain("writer-1");
        assertThat(refused.getCause()).isNull();
    }
}
