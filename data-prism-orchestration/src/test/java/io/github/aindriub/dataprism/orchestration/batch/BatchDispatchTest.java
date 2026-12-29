package io.github.aindriub.dataprism.orchestration.batch;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Semaphore;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.assertj.core.api.Assertions.assertThat;

/** The order of starts and permits, and how a dispatch ends. */
@Timeout(30)
class BatchDispatchTest {

    private static final class Item implements BatchDispatch.Item {
        final List<String> journal;
        final String name;
        Body body = permits -> { };
        volatile boolean ended;

        Item(List<String> journal, String name) {
            this.journal = journal;
            this.name = name;
        }

        interface Body {
            void run(Semaphore permits) throws InterruptedException;
        }

        @Override
        public boolean reads() {
            return true;
        }

        @Override
        public void start() {
            journal.add("start " + name);
        }

        @Override
        public void fetch(Instant deadline, Semaphore permits, Runnable queued) {
            try {
                permits.acquire();
                try {
                    journal.add("permit " + name);
                    queued.run();
                    body.run(permits);
                } finally {
                    permits.release();
                }
            } catch (InterruptedException e) {
                journal.add("interrupted " + name);
            } finally {
                ended = true;
            }
        }
    }

    private static BatchDispatch dispatch(int permits) {
        return new BatchDispatch(() -> Instant.EPOCH, Duration.ofSeconds(20), permits);
    }

    @Test
    @DisplayName("the next item is not started before the one before it holds its permit")
    void permitsGoInInputOrder() {
        List<String> journal = Collections.synchronizedList(new ArrayList<>());
        var items = List.of(new Item(journal, "a"), new Item(journal, "b"), new Item(journal, "c"));

        assertThat(dispatch(1).run(items)).isEqualTo(3);

        assertThat(journal).containsExactly("start a", "permit a", "start b", "permit b", "start c", "permit c");
    }

    @Test
    @DisplayName("an interrupt ends the dispatch, ends what was started, and leaves the thread interrupted")
    void interruptEndsTheDispatch() {
        List<String> journal = Collections.synchronizedList(new ArrayList<>());
        var first = new Item(journal, "a");
        var second = new Item(journal, "b");
        Thread caller = Thread.currentThread();
        first.body = permits -> {
            caller.interrupt();
            new CountDownLatch(1).await();
        };
        var stillInterrupted = new AtomicBoolean();

        int started = dispatch(1).run(List.of(first, second));
        stillInterrupted.set(Thread.interrupted());

        assertThat(started).isEqualTo(1);
        assertThat(first.ended).isTrue();
        assertThat(journal).contains("interrupted a").doesNotContain("start b");
        assertThat(stillInterrupted).isTrue();
    }
}
