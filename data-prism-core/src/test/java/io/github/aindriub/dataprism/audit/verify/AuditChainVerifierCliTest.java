package io.github.aindriub.dataprism.audit.verify;

import io.github.aindriub.dataprism.audit.AuditEvent;
import io.github.aindriub.dataprism.audit.AuditEventHash;
import io.github.aindriub.dataprism.audit.AuditRecorder;
import io.github.aindriub.dataprism.audit.format.AuditRecordFormat;
import io.github.aindriub.dataprism.audit.sink.FileAuditSink;
import io.github.aindriub.dataprism.audit.sink.FileAuditSinkTestAccess;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.PrintStream;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Base64;
import java.util.List;
import java.util.Set;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The CLI is the only surface an operator or a compliance reader sees; a
 * reader has no source access, so every distinct outcome's wording has to
 * stand on its own. Asserted here on the CLI's actual stdout strings and
 * exit codes, never in prose.
 */
class AuditChainVerifierCliTest {

    private static final Clock FIXED = Clock.fixed(Instant.parse("2026-01-01T00:00:00Z"), ZoneOffset.UTC);

    @TempDir
    Path tempDir;

    private static AuditEvent write(AuditRecorder recorder) {
        return recorder.record("investigator-1", "client-1", "get_entity_context", "CUSTOMER", "pseudo-1",
                "fp-1", "DEFAULT", "scope-1", "investigation", "CASE-1", "ALLOW",
                Set.of("customer-api:ANSWERED"), Set.of(), "corr-1");
    }

    private static int run(Path path, ByteArrayOutputStream outBytes, ByteArrayOutputStream errBytes) {
        PrintStream out = new PrintStream(outBytes, true, StandardCharsets.UTF_8);
        PrintStream err = new PrintStream(errBytes, true, StandardCharsets.UTF_8);
        String[] args = path == null ? new String[0] : new String[] {path.toString()};
        return AuditChainVerifierCli.run(args, out, err);
    }

    @Test
    void intactChainExitsZeroAndPrintsTheLimitationOnACleanRun() throws IOException {
        Path path = tempDir.resolve("audit.log");
        try (FileAuditSink sink = new FileAuditSink(path)) {
            AuditRecorder recorder = new AuditRecorder(sink, FIXED, "instance-1");
            write(recorder);
            write(recorder);
        }

        ByteArrayOutputStream outBytes = new ByteArrayOutputStream();
        int code = run(path, outBytes, new ByteArrayOutputStream());
        String out = outBytes.toString(StandardCharsets.UTF_8);

        assertThat(code).isEqualTo(AuditChainVerifierCli.EXIT_INTACT);
        assertThat(out).contains("intact");
        assertThat(out).contains("cannot detect truncation");
        assertThat(out).contains("eventId, timestamp, instanceId");
        assertThat(out).contains("sourceSystems, rejectedArguments and previousHash");
        assertThat(out).contains("first sequence seen: 1");
        assertThat(out).doesNotContain("tamper-proof");
        assertThat(out).doesNotContain("immutable");
    }

    @Test
    void deletedHeadRecordsExitWithBreakDetectedNotIntact() throws IOException {
        Path path = tempDir.resolve("audit.log");
        try (FileAuditSink sink = new FileAuditSink(path)) {
            AuditRecorder recorder = new AuditRecorder(sink, FIXED, "instance-1");
            write(recorder);
            write(recorder);
            write(recorder);
        }

        List<String> lines = new java.util.ArrayList<>(Files.readAllLines(path, StandardCharsets.UTF_8));
        lines.remove(0);
        lines.remove(0);
        Files.writeString(path, String.join("\n", lines) + "\n", StandardCharsets.UTF_8);

        ByteArrayOutputStream outBytes = new ByteArrayOutputStream();
        int code = run(path, outBytes, new ByteArrayOutputStream());
        String out = outBytes.toString(StandardCharsets.UTF_8);

        assertThat(code).isEqualTo(AuditChainVerifierCli.EXIT_BREAK_DETECTED);
        assertThat(out).contains("CHAIN BREAK");
        assertThat(out).contains("GENESIS");
        assertThat(out).doesNotContain("intact: every record");
    }

    @Test
    void swappedRecordsExitWithBreakDetectedOnTheThirdRecordsPreviousHash() throws IOException {
        Path path = tempDir.resolve("audit.log");
        AuditEvent third;
        try (FileAuditSink sink = new FileAuditSink(path)) {
            AuditRecorder recorder = new AuditRecorder(sink, FIXED, "instance-1");
            write(recorder);
            write(recorder);
            third = write(recorder);
        }

        List<String> lines = new java.util.ArrayList<>(Files.readAllLines(path, StandardCharsets.UTF_8));
        // Swap records 2 and 3 on disk, so the file reads 1, 3, 2.
        String second = lines.get(1);
        lines.set(1, lines.get(2));
        lines.set(2, second);
        Files.writeString(path, String.join("\n", lines) + "\n", StandardCharsets.UTF_8);

        ByteArrayOutputStream outBytes = new ByteArrayOutputStream();
        int code = run(path, outBytes, new ByteArrayOutputStream());
        String out = outBytes.toString(StandardCharsets.UTF_8);

        assertThat(code).isEqualTo(AuditChainVerifierCli.EXIT_BREAK_DETECTED);
        assertThat(out).contains("CHAIN BREAK");
        assertThat(out).contains("sequence " + third.sequence());
        assertThat(out).contains("previousHash");
    }

    @Test
    void headDeletionMaskedByAPrependedMalformedLineExitsStructuralNeverIntactNeverZero() throws IOException {
        Path path = tempDir.resolve("audit.log");
        try (FileAuditSink sink = new FileAuditSink(path)) {
            AuditRecorder recorder = new AuditRecorder(sink, FIXED, "instance-1");
            write(recorder);
            write(recorder);
            write(recorder);
        }

        // The attack: delete the writer's first two records, then prepend one throwaway
        // malformed line so the missing head lands directly after a structural anomaly. An
        // earlier revision of AuditChainVerifier let this silence the head-deletion finding
        // entirely and report the writer "intact". It must not.
        List<String> lines = new java.util.ArrayList<>(Files.readAllLines(path, StandardCharsets.UTF_8));
        lines.remove(0);
        lines.remove(0);
        lines.add(0, "toofewfields");
        Files.writeString(path, String.join("\n", lines) + "\n", StandardCharsets.UTF_8);

        ByteArrayOutputStream outBytes = new ByteArrayOutputStream();
        int code = run(path, outBytes, new ByteArrayOutputStream());
        String out = outBytes.toString(StandardCharsets.UTF_8);

        assertThat(code).isEqualTo(AuditChainVerifierCli.EXIT_STRUCTURAL_ANOMALY);
        assertThat(code).isNotEqualTo(AuditChainVerifierCli.EXIT_INTACT);
        assertThat(out).contains("CHAIN DOES NOT START AT GENESIS");
        assertThat(out).contains("instance-1");
        assertThat(out).doesNotContain("intact: every record");
        assertThat(out).doesNotContain("CHAIN BREAK");
        assertThat(out).contains("cannot detect truncation");
        assertThat(out).contains("recordVersion").contains("fieldDispositions").contains("approvalId")
                .contains("approverId");
    }

    @Test
    void aTimestampEditIsNowDetectedAsAChainBreak() throws IOException {
        Path path = tempDir.resolve("audit.log");
        try (FileAuditSink sink = new FileAuditSink(path)) {
            AuditRecorder recorder = new AuditRecorder(sink, FIXED, "instance-1");
            write(recorder);
            write(recorder);
        }

        List<String> lines = new java.util.ArrayList<>(Files.readAllLines(path, StandardCharsets.UTF_8));
        String corrupted = lines.get(1).replaceFirst("2026-01-01T00:00:00Z", "2020-06-15T00:00:00Z");
        assertThat(corrupted).isNotEqualTo(lines.get(1));
        lines.set(1, corrupted);
        Files.writeString(path, String.join("\n", lines) + "\n", StandardCharsets.UTF_8);

        ByteArrayOutputStream outBytes = new ByteArrayOutputStream();
        int code = run(path, outBytes, new ByteArrayOutputStream());
        String out = outBytes.toString(StandardCharsets.UTF_8);

        // timestamp is now among the hashed fields, so backdating a record is detected as a break.
        assertThat(code).isEqualTo(AuditChainVerifierCli.EXIT_BREAK_DETECTED);
        assertThat(out).contains("CHAIN BREAK");
        assertThat(out).doesNotContain("intact: every record");
        // The limitation no longer claims timestamp and sourceSystems are excluded.
        assertThat(out).contains("eventId, timestamp, instanceId");
        assertThat(out).doesNotContain("backdated");
    }

    @Test
    void aSourceSystemsEditIsDetectedAsAChainBreak() throws IOException {
        Path path = tempDir.resolve("audit.log");
        AuditEvent second;
        try (FileAuditSink sink = new FileAuditSink(path)) {
            AuditRecorder recorder = new AuditRecorder(sink, FIXED, "instance-1");
            write(recorder);
            second = write(recorder);
        }

        List<String> lines = new java.util.ArrayList<>(Files.readAllLines(path, StandardCharsets.UTF_8));
        String corrupted = lines.get(1).replaceFirst("customer-api:ANSWERED", "rewritten-source:ANSWERED");
        assertThat(corrupted).isNotEqualTo(lines.get(1));
        lines.set(1, corrupted);
        Files.writeString(path, String.join("\n", lines) + "\n", StandardCharsets.UTF_8);

        ByteArrayOutputStream outBytes = new ByteArrayOutputStream();
        int code = run(path, outBytes, new ByteArrayOutputStream());
        String out = outBytes.toString(StandardCharsets.UTF_8);

        assertThat(code).isEqualTo(AuditChainVerifierCli.EXIT_BREAK_DETECTED);
        assertThat(out).contains("CHAIN BREAK");
        assertThat(out).contains("sequence " + second.sequence());
        assertThat(out).doesNotContain("intact: every record");
    }

    @Test
    void twoKeyFilesWithOneKeyIdExitUnreadableAndChangeNeitherFile() throws IOException {
        Path path = tempDir.resolve("audit.log");
        try (FileAuditSink sink = new FileAuditSink(path)) {
            write(new AuditRecorder(sink, FIXED, "instance-1"));
        }
        Path checkpoints = Files.writeString(tempDir.resolve("cp.jsonl"), "");
        Path keyFile = Files.writeString(tempDir.resolve("k.key"),
                "k1\n" + Base64.getEncoder().encodeToString(new byte[32]) + "\n");
        byte[] log = Files.readAllBytes(path);
        ByteArrayOutputStream errBytes = new ByteArrayOutputStream();

        int code = AuditChainVerifierCli.run(new String[] {path.toString(), "--checkpoints", checkpoints.toString(),
                        "--hmac-key-file", keyFile.toString(), "--hmac-key-file", keyFile.toString()},
                new PrintStream(new ByteArrayOutputStream()), new PrintStream(errBytes, true, StandardCharsets.UTF_8));

        assertThat(code).isEqualTo(AuditChainVerifierCli.EXIT_UNREADABLE_INPUT);
        assertThat(errBytes.toString(StandardCharsets.UTF_8)).contains("two keys with the same id");
        assertThat(Files.readAllBytes(path)).isEqualTo(log);
        assertThat(Files.readAllBytes(checkpoints)).isEmpty();
    }

    @Test
    void unreadableInputExitsWithItsOwnCode() {
        ByteArrayOutputStream outBytes = new ByteArrayOutputStream();
        ByteArrayOutputStream errBytes = new ByteArrayOutputStream();
        int code = run(tempDir.resolve("does-not-exist.log"), outBytes, errBytes);

        assertThat(code).isEqualTo(AuditChainVerifierCli.EXIT_UNREADABLE_INPUT);
        assertThat(errBytes.toString(StandardCharsets.UTF_8)).contains("UNREADABLE INPUT");
        assertThat(outBytes.toString(StandardCharsets.UTF_8)).contains("cannot detect truncation");
    }

    @Test
    void helpDocumentsEveryExitCodeAndTheLimitation() {
        ByteArrayOutputStream outBytes = new ByteArrayOutputStream();
        int code = AuditChainVerifierCli.run(new String[] {"--help"},
                new PrintStream(outBytes, true, StandardCharsets.UTF_8),
                new PrintStream(new ByteArrayOutputStream(), true, StandardCharsets.UTF_8));
        String out = outBytes.toString(StandardCharsets.UTF_8);

        assertThat(code).isEqualTo(AuditChainVerifierCli.EXIT_INTACT);
        assertThat(out).contains("0  intact");
        assertThat(out).contains("1  unreadable input");
        assertThat(out).contains("2  break detected");
        assertThat(out).contains("3  possibly-in-flight tail");
        assertThat(out).contains("4  structural anomaly");
        assertThat(out).contains("not starting at GENESIS");
        assertThat(out).contains("deletion of that writer's earliest records cannot be ruled out");
        assertThat(out).doesNotContain("4  structural non-tampering anomaly");
        assertThat(out).doesNotContain("non-tampering anomaly");
        assertThat(out).contains("never returned together with exit code 2");
        assertThat(out).contains("cannot detect truncation");
        assertThat(out).contains("accept-crash-line");
        assertThat(out).contains(AuditChainVerifierCli.EXIT_ACCEPT_REFUSED + "  accept-crash-line refused");
        assertThat(out).contains("do not prove a crash").contains("--no-boot-checkpoint")
                .contains("NO_MATCH_LOOKS_CUT").contains("UNKEYED_ONLY_FORGER_SHAPE").contains("KEYED_MATCH <i>")
                .contains("stop the server").contains("0.7.x");
    }

    @Test
    void aBreakExitsWithItsOwnCodeAndDistinctWordingFromTheFourOrdinaryOutcomes() throws IOException {
        Path path = tempDir.resolve("audit.log");
        try (FileAuditSink sink = new FileAuditSink(path)) {
            AuditRecorder recorder = new AuditRecorder(sink, FIXED, "instance-1");
            write(recorder);
            write(recorder);
        }
        List<String> lines = new java.util.ArrayList<>(Files.readAllLines(path, StandardCharsets.UTF_8));
        AuditEvent second = AuditRecordFormat.parse(lines.get(1));
        AuditEvent tampered = new AuditEvent(second.eventId(), second.timestamp(), second.principalId(),
                second.clientId(), second.tool(), second.entityType(), second.subjectPseudonym(),
                second.parameterFingerprint(), second.privacyProfile(), second.scopeId(), second.purpose(),
                second.caseId(), second.policyDecision(), second.sourceSystems(), second.rejectedArguments(),
                second.correlationId(), second.instanceId(), second.sequence(), second.previousHash(),
                "f".repeat(64));
        lines.set(1, AuditRecordFormat.serialize(tampered));
        Files.writeString(path, String.join("\n", lines) + "\n", StandardCharsets.UTF_8);

        ByteArrayOutputStream outBytes = new ByteArrayOutputStream();
        int code = run(path, outBytes, new ByteArrayOutputStream());
        String out = outBytes.toString(StandardCharsets.UTF_8);

        assertThat(code).isEqualTo(AuditChainVerifierCli.EXIT_BREAK_DETECTED);
        assertThat(out).contains("CHAIN BREAK");
        assertThat(out).contains("edited or deleted after being written");
        assertThat(out).doesNotContain("INTERRUPTED WRITE");
        assertThat(out).doesNotContain("SINK-CONTRACT VIOLATION");
        assertThat(out).doesNotContain("POSSIBLY IN FLIGHT");
        assertThat(out).contains("cannot detect truncation");
    }

    @Test
    void tornTrailingRecordReadsAsPossiblyInFlightNotABreakOnTheCli() throws IOException {
        Path path = tempDir.resolve("audit.log");
        try (FileAuditSink sink = new FileAuditSink(path)) {
            AuditRecorder recorder = new AuditRecorder(sink, FIXED, "instance-1");
            write(recorder);
        }
        try (FileChannel real = FileChannel.open(path, StandardOpenOption.WRITE, StandardOpenOption.APPEND);
                ShortWriteChannel faulty = new ShortWriteChannel(real, 10)) {
            FileAuditSink torn = FileAuditSinkTestAccess.over(path, faulty);
            AuditEvent unfinished = eventWithComputedHash("event-torn", "instance-1", 2, "irrelevant-prior");
            org.assertj.core.api.Assertions.assertThatThrownBy(() -> torn.record(unfinished))
                    .isInstanceOf(java.io.UncheckedIOException.class);
        }

        ByteArrayOutputStream outBytes = new ByteArrayOutputStream();
        int code = run(path, outBytes, new ByteArrayOutputStream());
        String out = outBytes.toString(StandardCharsets.UTF_8);

        assertThat(code).isEqualTo(AuditChainVerifierCli.EXIT_POSSIBLY_IN_FLIGHT);
        assertThat(out).contains("POSSIBLY IN FLIGHT");
        assertThat(out).contains("no terminating newline");
        assertThat(out).doesNotContain("CHAIN BREAK");
        assertThat(out).contains("cannot detect truncation");
    }

    @Test
    void midFileFragmentReadsAsInterruptedWriteNotABreakOnTheCli() throws IOException {
        Path path = tempDir.resolve("audit.log");
        AuditEvent before;
        try (FileAuditSink sink = new FileAuditSink(path)) {
            AuditRecorder recorder = new AuditRecorder(sink, FIXED, "instance-1");
            before = write(recorder);
        }
        try (FileChannel real = FileChannel.open(path, StandardOpenOption.WRITE, StandardOpenOption.APPEND);
                ShortWriteChannel faulty = new ShortWriteChannel(real, 60)) {
            FileAuditSink torn = FileAuditSinkTestAccess.over(path, faulty);
            AuditEvent unfinished = eventWithComputedHash("event-torn", "instance-1", 2, before.eventHash());
            org.assertj.core.api.Assertions.assertThatThrownBy(() -> torn.record(unfinished))
                    .isInstanceOf(java.io.UncheckedIOException.class);
        }
        try (FileAuditSink restarted = new FileAuditSink(path)) {
            write(new AuditRecorder(restarted, FIXED, "instance-2"));
        }

        ByteArrayOutputStream outBytes = new ByteArrayOutputStream();
        int code = run(path, outBytes, new ByteArrayOutputStream());
        String out = outBytes.toString(StandardCharsets.UTF_8);

        assertThat(code).isEqualTo(AuditChainVerifierCli.EXIT_STRUCTURAL_ANOMALY);
        assertThat(out).contains("INTERRUPTED WRITE, not tampering");
        assertThat(out).contains("carriage return");
        assertThat(out).doesNotContain("CHAIN BREAK");
        assertThat(out).doesNotContain("SINK-CONTRACT VIOLATION");
        assertThat(out).doesNotContain("POSSIBLY IN FLIGHT");
        assertThat(out).contains("cannot detect truncation");
    }

    @Test
    void legacyFusedFragmentReadsAsAFieldCountBreakNamingTheLegacyCauseOnTheCli() throws IOException {
        Path path = tempDir.resolve("audit.log");
        AuditEvent before;
        try (FileAuditSink sink = new FileAuditSink(path)) {
            before = write(new AuditRecorder(sink, FIXED, "instance-1"));
        }
        Path scratch = tempDir.resolve("scratch.log");
        try (FileAuditSink scratchSink = new FileAuditSink(scratch)) {
            write(new AuditRecorder(scratchSink, FIXED, "instance-1"));
        }
        // A real v3 line, torn after its recordVersion field (index 20) as in the review.
        String torn = Files.readString(scratch, StandardCharsets.UTF_8).split("\n")[0];
        int cut = 0;
        for (int seps = 0; seps < 21; cut++) {
            if (torn.charAt(cut) == '\u001f') {
                seps++;
            }
        }
        torn = torn.substring(0, cut + 3);
        Path restartedFile = tempDir.resolve("restarted.log");
        try (FileAuditSink restarted = new FileAuditSink(restartedFile)) {
            write(new AuditRecorder(restarted, FIXED, "instance-2"));
        }
        String firstOfRestart = Files.readString(restartedFile, StandardCharsets.UTF_8).split("\n")[0];
        // The pre-0.5.0 shape, built explicitly: no terminator between fragment and first record.
        Files.writeString(path, Files.readString(path, StandardCharsets.UTF_8) + torn + firstOfRestart + "\n",
                StandardCharsets.UTF_8);

        ByteArrayOutputStream outBytes = new ByteArrayOutputStream();
        int code = run(path, outBytes, new ByteArrayOutputStream());
        String out = outBytes.toString(StandardCharsets.UTF_8);

        assertThat(code).isEqualTo(AuditChainVerifierCli.EXIT_BREAK_DETECTED);
        assertThat(out).contains("FIELD_COUNT_MISMATCH").contains("before 0.5.0");
    }

    @Test
    void duplicateSequenceReadsAsASinkContractViolationNotABreakOnTheCli() throws IOException {
        Path path = tempDir.resolve("audit.log");
        AuditEvent first;
        String instanceId;
        try (FileAuditSink sink = new FileAuditSink(path)) {
            AuditRecorder recorder = new AuditRecorder(sink, FIXED, "instance-1");
            instanceId = recorder.instanceId();
            first = write(recorder);
        }
        AuditEvent duplicate = eventWithComputedHash("event-dup", instanceId, first.sequence(), "f".repeat(64));
        try (FileAuditSink sink = new FileAuditSink(path)) {
            sink.record(duplicate);
        }

        ByteArrayOutputStream outBytes = new ByteArrayOutputStream();
        int code = run(path, outBytes, new ByteArrayOutputStream());
        String out = outBytes.toString(StandardCharsets.UTF_8);

        assertThat(code).isEqualTo(AuditChainVerifierCli.EXIT_STRUCTURAL_ANOMALY);
        assertThat(out).contains("SINK-CONTRACT VIOLATION, not tampering");
        assertThat(out).contains(instanceId);
        assertThat(out).doesNotContain("CHAIN BREAK");
        assertThat(out).doesNotContain("INTERRUPTED WRITE");
        assertThat(out).doesNotContain("POSSIBLY IN FLIGHT");
        assertThat(out).contains("cannot detect truncation");
    }

    private static AuditEvent eventWithComputedHash(String eventId, String instanceId, long sequence,
                                                       String previousHash) {
        AuditEvent draft = new AuditEvent(eventId, FIXED.instant(), "investigator-1", "client-1",
                "get_entity_context", "CUSTOMER", "pseudo-1", "fp-1", "DEFAULT", "scope-1", "investigation",
                "CASE-1", "ALLOW", Set.of("customer-api:ANSWERED"), Set.of(), "corr-1", instanceId, sequence,
                previousHash, "placeholder");
        String hash = AuditEventHash.compute(draft);
        return new AuditEvent(eventId, FIXED.instant(), "investigator-1", "client-1", "get_entity_context",
                "CUSTOMER", "pseudo-1", "fp-1", "DEFAULT", "scope-1", "investigation", "CASE-1", "ALLOW",
                Set.of("customer-api:ANSWERED"), Set.of(), "corr-1", instanceId, sequence, previousHash, hash);
    }

    /** A minimal short-write-then-throw {@link FileChannel}, producing a genuine torn fragment on disk. */
    private static final class ShortWriteChannel extends FileChannel {

        private final FileChannel delegate;
        private final int bytesBeforeFailure;

        ShortWriteChannel(FileChannel delegate, int bytesBeforeFailure) {
            this.delegate = delegate;
            this.bytesBeforeFailure = bytesBeforeFailure;
        }

        @Override
        public int write(java.nio.ByteBuffer src) throws IOException {
            java.nio.ByteBuffer limited = src.duplicate();
            limited.limit(Math.min(src.limit(), src.position() + bytesBeforeFailure));
            int written = delegate.write(limited);
            src.position(src.position() + written);
            throw new IOException("simulated short write failure");
        }

        @Override
        public void force(boolean metaData) throws IOException {
            delegate.force(metaData);
        }

        @Override
        protected void implCloseChannel() throws IOException {
            delegate.close();
        }

        @Override
        public int read(java.nio.ByteBuffer dst) {
            throw new UnsupportedOperationException();
        }

        @Override
        public long read(java.nio.ByteBuffer[] dsts, int offset, int length) {
            throw new UnsupportedOperationException();
        }

        @Override
        public long write(java.nio.ByteBuffer[] srcs, int offset, int length) {
            throw new UnsupportedOperationException();
        }

        @Override
        public long position() {
            throw new UnsupportedOperationException();
        }

        @Override
        public FileChannel position(long newPosition) {
            throw new UnsupportedOperationException();
        }

        @Override
        public long size() {
            throw new UnsupportedOperationException();
        }

        @Override
        public FileChannel truncate(long size) {
            throw new UnsupportedOperationException();
        }

        @Override
        public long transferTo(long position, long count, java.nio.channels.WritableByteChannel target) {
            throw new UnsupportedOperationException();
        }

        @Override
        public long transferFrom(java.nio.channels.ReadableByteChannel src, long position, long count) {
            throw new UnsupportedOperationException();
        }

        @Override
        public int read(java.nio.ByteBuffer dst, long position) {
            throw new UnsupportedOperationException();
        }

        @Override
        public int write(java.nio.ByteBuffer src, long position) {
            throw new UnsupportedOperationException();
        }

        @Override
        public java.nio.MappedByteBuffer map(MapMode mode, long position, long size) {
            throw new UnsupportedOperationException();
        }

        @Override
        public java.nio.channels.FileLock lock(long position, long size, boolean shared) {
            throw new UnsupportedOperationException();
        }

        @Override
        public java.nio.channels.FileLock tryLock(long position, long size, boolean shared) {
            throw new UnsupportedOperationException();
        }
    }

    /**
     * Runs the CLI as a real, separate process — {@code java -cp <this test JVM's own classpath>
     * ...AuditChainVerifierCli <path>} — against a file produced by an actual {@link AuditRecorder}
     * + {@link FileAuditSink} run, not against an in-process call or a hand-written fixture.
     */
    @Test
    void runsAsARealProcessAgainstARealFile() throws IOException, InterruptedException {
        Path path = tempDir.resolve("audit.log");
        try (FileAuditSink sink = new FileAuditSink(path)) {
            AuditRecorder recorder = new AuditRecorder(sink, FIXED, "instance-1");
            write(recorder);
            write(recorder);
            write(recorder);
        }

        String javaBin = System.getProperty("java.home") + "/bin/java";
        String classpath = System.getProperty("java.class.path");
        Process process = new ProcessBuilder(javaBin, "-cp", classpath,
                "io.github.aindriub.dataprism.audit.verify.AuditChainVerifierCli", path.toString())
                .redirectErrorStream(true)
                .start();

        boolean finished = process.waitFor(30, TimeUnit.SECONDS);
        assertThat(finished).isTrue();
        String output = new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8);

        assertThat(process.exitValue()).isEqualTo(AuditChainVerifierCli.EXIT_INTACT);
        assertThat(output).contains("sequence count: 3");
        assertThat(output).contains("intact");
        assertThat(output).contains("cannot detect truncation");
    }
}
