package io.github.aindriub.dataprism.core.link;

import io.github.aindriub.dataprism.core.link.LinkAttemptGate.Exhausted;
import io.github.aindriub.dataprism.core.link.LinkAttemptGate.ExhaustedCause;
import io.github.aindriub.dataprism.core.link.LinkAttemptGate.Invalid;
import io.github.aindriub.dataprism.core.link.LinkAttemptLimiter.Admission;
import io.github.aindriub.dataprism.core.link.LinkAttemptLimiter.LockState;
import io.github.aindriub.dataprism.core.link.LinkTestSupport.MapKeys;
import io.github.aindriub.dataprism.core.link.LinkTestSupport.TestClock;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;

import static io.github.aindriub.dataprism.core.link.LinkTestSupport.*;
import static org.assertj.core.api.Assertions.assertThat;

/** The record fingerprint and the gate's lock-only answer. */
class LinkLockCheckTest {

    private final LinkKeys keys = new LinkKeys(new MapKeys().with("k1", material(1, 32)), "k1", "pseudo-key");

    private static byte[] bytes(String text) {
        return text.getBytes(StandardCharsets.UTF_8);
    }

    // ---- record fingerprint ----

    @Test
    void theRecordFingerprintIsItsOwnLabelledMac() throws Exception {
        byte[] record = bytes("record-one");
        byte[] mark = keys.forScope("case-1").recordFingerprint(record);
        assertThat(mark).hasSize(12)
                .isEqualTo(LinkVectors.recordFingerprint(material(1, 32), "case-1", record))
                .isNotEqualTo(keys.forScope("case-1").fingerprint(record));
    }

    @Test
    void theRecordFingerprintDiffersBetweenScopesAndBetweenInputs() {
        byte[] mark = keys.forScope("case-1").recordFingerprint(bytes("record-one"));
        assertThat(keys.forScope("case-1").recordFingerprint(bytes("record-one"))).isEqualTo(mark);
        assertThat(keys.forScope("case-2").recordFingerprint(bytes("record-one"))).isNotEqualTo(mark);
        assertThat(keys.forScope("case-1").recordFingerprint(bytes("record-two"))).isNotEqualTo(mark);
    }

    @Test
    void aRecordOver65535BytesHasAFingerprint() {
        assertThat(keys.forScope("case-1").recordFingerprint(material(5, 70_000))).hasSize(12);
    }

    // ---- lock only ----

    /** A limiter that counts its calls. */
    private static final class SpyLimiter implements LinkAttemptLimiter {
        final AtomicInteger records = new AtomicInteger();
        Supplier<LockState> lock = () -> LockState.UNLOCKED;

        @Override
        public LockState lockState(AttemptSubject subject) {
            return lock.get();
        }

        @Override
        public Admission recordFailure(AttemptSubject subject) {
            records.incrementAndGet();
            return Admission.WITHIN_LIMIT;
        }
    }

    private final SpyLimiter limiter = new SpyLimiter();
    private final AtomicInteger opens = new AtomicInteger();
    private final LinkAttemptGate gate = new LinkAttemptGate((token, binding, accepted) -> {
        opens.incrementAndGet();
        return new LinkOpenResult.Refused(LinkReason.AUTH_FAILED, true);
    }, limiter);
    private final LinkBinding alice = binding("case-1", "alice");

    private void assertNothingRecordedOrOpened() {
        assertThat(limiter.records.get()).isZero();
        assertThat(opens.get()).isZero();
    }

    @Test
    void anUnlockedCallerIsNotRefused() {
        assertThat(gate.lockRefusal(alice)).isEmpty();
        assertNothingRecordedOrOpened();
    }

    @Test
    void aLockedCallerGetsTheRefusalThatOpenGives() {
        limiter.lock = () -> LockState.LOCKED;
        assertThat(gate.lockRefusal(alice)).contains(new Exhausted(ExhaustedCause.LOCKED));
        assertThat(gate.open("token", alice, follows())).isEqualTo(new Exhausted(ExhaustedCause.LOCKED));
        assertNothingRecordedOrOpened();
    }

    @Test
    void anUnavailableLimiterIsRefused() {
        Exhausted unavailable = new Exhausted(ExhaustedCause.LIMITER_UNAVAILABLE);
        limiter.lock = () -> LockState.UNAVAILABLE;
        assertThat(gate.lockRefusal(alice)).contains(unavailable);
        limiter.lock = () -> null;
        assertThat(gate.lockRefusal(alice)).contains(unavailable);
        limiter.lock = () -> {
            throw new IllegalStateException(SENTINEL);
        };
        assertThat(gate.lockRefusal(alice)).contains(unavailable);
        assertThat(gate.lockRefusal(alice).toString()).doesNotContain(SENTINEL);
        assertNothingRecordedOrOpened();
    }

    @Test
    void aBindingWithNoAttemptSubjectIsRefusedAsOpenRefusesIt() {
        for (LinkBinding none : new LinkBinding[] {null, binding("", "alice"), binding("case-1", "")}) {
            Invalid malformed = new Invalid(LinkReason.MALFORMED);
            assertThat(gate.lockRefusal(none)).contains(malformed);
            assertThat(gate.open("token", none, follows())).isEqualTo(malformed);
        }
        assertNothingRecordedOrOpened();
    }

    @Test
    void repeatedLockChecksNeverLockACaller() {
        LinkAttemptGate real = new LinkAttemptGate((token, binding, accepted) -> null,
                new InMemoryLinkAttemptLimiter(1, Duration.ofMinutes(10), new TestClock(T0)));
        for (int i = 0; i < 5; i++) {
            assertThat(real.lockRefusal(alice)).isEmpty();
        }
    }
}
