package io.github.aindriub.dataprism.orchestration.batch;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Supplier;

/**
 * Starts the source calls of a batch's items, under one deadline and one concurrency limit.
 *
 * <p>Invariants:
 * <ul>
 * <li>Items are started in input order, on the calling thread. The first item that is not started ends the
 *     dispatch: it and every later one are never started, so the unstarted items are always a suffix.</li>
 * <li>The deadline runs from the start of the first item that reads. An item is started only before it, and
 *     only when a permit is free, so an item is not started into a queue behind earlier ones.</li>
 * <li>All items share one semaphore, and the next item is looked at only once every call of the one before
 *     holds a permit or has given up, so permits go in input order.</li>
 * <li>{@link #run} returns, normally or not, only after every started item has ended.</li>
 * </ul>
 */
public final class BatchDispatch {

    /** One item of the batch, as dispatch sees it. */
    public interface Item {

        /** Whether the item will call a source. */
        boolean reads();

        /** The item is within the deadline: told on the calling thread, in input order, before it reads. */
        void start();

        /**
         * Calls the sources, on a thread of its own, taking every permit from {@code permits} and returning by
         * {@code deadline}. Runs {@code queued} once its calls hold permits or have given up.
         */
        void fetch(Instant deadline, Semaphore permits, Runnable queued);
    }

    private final Supplier<Instant> now;
    private final Duration deadline;
    private final Semaphore permits;

    public BatchDispatch(Supplier<Instant> now, Duration deadline, int maxConcurrency) {
        this.now = now;
        this.deadline = deadline;
        this.permits = new Semaphore(maxConcurrency, true);
    }

    /**
     * @return how many items were started; the rest, from that index on, were not. An interrupt of the calling
     *         thread ends the dispatch as the deadline does, and the thread stays interrupted
     */
    public int run(List<? extends Item> items) {
        List<Thread> threads = new ArrayList<>();
        AtomicReference<Throwable> failed = new AtomicReference<>();
        int started = 0;
        boolean interrupted = false;
        try {
            Instant end = null;
            for (Item item : items) {
                if (end != null && !now.get().isBefore(end)) {
                    break;
                }
                if (item.reads()) {
                    if (end == null) {
                        end = now.get().plus(deadline);
                    } else if (!permitFree(end)) {
                        break;
                    }
                }
                item.start();
                started++;
                if (item.reads()) {
                    Instant until = end;
                    CountDownLatch queued = new CountDownLatch(1);
                    threads.add(Thread.ofVirtual().start(() -> {
                        try {
                            item.fetch(until, permits, queued::countDown);
                        } catch (Throwable failure) {
                            failed.compareAndSet(null, failure);
                        } finally {
                            queued.countDown();
                        }
                    }));
                    queued.await();
                }
            }
        } catch (InterruptedException stopped) {
            interrupted = true;
            threads.forEach(Thread::interrupt);
        } finally {
            interrupted |= join(threads);
            if (interrupted) {
                Thread.currentThread().interrupt();
            }
        }
        if (failed.get() instanceof Error error) {
            throw error;
        }
        if (failed.get() != null) {
            throw new IllegalStateException("a batch item's fetch failed", failed.get());
        }
        return started;
    }

    /** Waits for a permit to be free, no longer than the deadline, and says whether the deadline still holds. */
    private boolean permitFree(Instant end) throws InterruptedException {
        Duration left = Duration.between(now.get(), end);
        if (left.isNegative() || left.isZero()
                || !permits.tryAcquire(left.toNanos(), TimeUnit.NANOSECONDS)) {
            return false;
        }
        // Nothing else is waiting for it: every earlier call has its own.
        permits.release();
        return now.get().isBefore(end);
    }

    private static boolean join(List<Thread> threads) {
        boolean interrupted = false;
        for (Thread thread : threads) {
            while (true) {
                try {
                    thread.join();
                    break;
                } catch (InterruptedException e) {
                    interrupted = true;
                    threads.forEach(Thread::interrupt);
                }
            }
        }
        return interrupted;
    }
}
