package io.github.aindriub.dataprism.hazelcast;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.OptionalInt;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Several permits taken in one step on the shared caller rate limit. */
class WeightedCallerRateTest {

    private static final Instant NOW = Instant.parse("2030-01-01T00:00:00Z");
    private static final Duration WINDOW = Duration.ofMinutes(1);

    private PrivacyCluster[] members;
    private HazelcastCallerRateLimiter onA;
    private HazelcastCallerRateLimiter onB;

    private void pair() {
        members = TestMembers.pair(TestMembers.uniqueName("dataprism-weighted-rate"), OptionalInt.empty());
        onA = new HazelcastCallerRateLimiter(members[0]);
        onB = new HazelcastCallerRateLimiter(members[1]);
    }

    @AfterEach
    void shutDown() {
        if (members != null) {
            TestMembers.close(members);
        }
    }

    @Test
    void severalPermitsAreTakenTogetherOrNotAtAll() {
        pair();
        assertThat(onA.tryAcquire("alice", 10, WINDOW, NOW, 7)).isTrue();
        assertThat(onB.tryAcquire("alice", 10, WINDOW, NOW, 4)).isFalse();
        assertThat(onB.tryAcquire("alice", 10, WINDOW, NOW, 3)).isTrue();
        assertThat(onA.tryAcquire("alice", 10, WINDOW, NOW)).isFalse();
        assertThat(onA.tryAcquire("alice", 10, WINDOW, NOW.plus(WINDOW), 10)).isTrue();
    }

    @Test
    void morePermitsThanTheLimitAreRefusedWithoutOverflowAndZeroOrFewerThrow() {
        pair();
        assertThat(onA.tryAcquire("alice", 5, WINDOW, NOW, 6)).isFalse();
        assertThat(onA.tryAcquire("alice", Integer.MAX_VALUE, WINDOW, NOW, 1)).isTrue();
        assertThat(onA.tryAcquire("alice", Integer.MAX_VALUE, WINDOW, NOW, Integer.MAX_VALUE)).isFalse();
        for (int permits : new int[] {0, -1}) {
            assertThatThrownBy(() -> onA.tryAcquire("alice", 5, WINDOW, NOW, permits))
                    .isInstanceOf(IllegalArgumentException.class);
        }
    }

    @Test
    void twoMembersAskingAtOnceCannotTogetherPassTheLimit() throws Exception {
        pair();
        ExecutorService pool = Executors.newFixedThreadPool(16);
        try {
            List<Callable<Boolean>> attempts = new ArrayList<>();
            for (int i = 0; i < 40; i++) {
                HazelcastCallerRateLimiter limiter = i % 2 == 0 ? onA : onB;
                attempts.add(() -> limiter.tryAcquire("alice", 20, WINDOW, NOW, 3));
            }
            int admitted = 0;
            for (Future<Boolean> attempt : pool.invokeAll(attempts)) {
                if (attempt.get()) {
                    admitted++;
                }
            }
            assertThat(admitted).isEqualTo(6);
        } finally {
            pool.shutdownNow();
        }
        assertThat(onA.tryAcquire("alice", 20, WINDOW, NOW, 2)).isTrue();
        assertThat(onB.tryAcquire("alice", 20, WINDOW, NOW, 1)).isFalse();
    }

    @Test
    void aRequestSentWithoutAPermitCountIsChargedAsOne() {
        // What deserialisation hands the constructor when the sending member has no such field.
        assertThat(new HazelcastCallerRateLimiter.AcquireWithinWindow(5, 0L, 1000L, 0).permits()).isEqualTo(1);
    }
}
