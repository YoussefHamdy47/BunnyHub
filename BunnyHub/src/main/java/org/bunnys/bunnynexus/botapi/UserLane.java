package org.bunnys.bunnynexus.botapi;

import java.time.Duration;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.BiConsumer;
import java.util.function.Supplier;

/**
 * Runs something in one person's own lane, where their Discord commands, buttons and forms run one at a time. Their
 * changes on the website run in it too, so nothing of theirs runs beside a deletion of their data.
 */
public interface UserLane {
    /** It never ran: the lane was full, closed by a deletion, or still busy when the wait was over. */
    final class Busy extends RuntimeException {
        Busy() { super(null, null, false, false); }
    }

    /** How long a change, and a deletion, may wait for its turn. Once it runs it is waited for. */
    Duration WAIT = Duration.ofSeconds(4), LAST_WAIT = Duration.ofSeconds(15);

    <T> T call(String userId, Supplier<T> work);

    /** Like {@link #call}; whatever else of the person's arrives before it is done is refused. */
    <T> T last(String userId, Supplier<T> work);

    /**
     * @param submit queues an action for a person, as {@code BunnyHub.executeForUser}
     * @param last   the same, closing the lane behind it, as {@code BunnyHub.executeLastForUser}
     */
    static UserLane of(BiConsumer<String, Runnable> submit, BiConsumer<String, Runnable> last) { return of(submit, last, WAIT, LAST_WAIT); }

    static UserLane of(BiConsumer<String, Runnable> submit, BiConsumer<String, Runnable> last, Duration wait, Duration lastWait) {
        return new UserLane() {
            @Override public <T> T call(String userId, Supplier<T> work) { return run(submit, userId, work, wait); }
            @Override public <T> T last(String userId, Supplier<T> work) { return run(last, userId, work, lastWait); }
        };
    }

    private static <T> T run(BiConsumer<String, Runnable> submit, String userId, Supplier<T> work, Duration wait) {
        var done = new CompletableFuture<T>();
        // Taken by whichever comes first: the work starting, or the caller giving up.
        var taken = new AtomicBoolean();
        try {
            submit.accept(userId, () -> {
                if (!taken.compareAndSet(false, true)) return;
                try { done.complete(work.get()); }
                catch (Throwable failure) { done.completeExceptionally(failure); }
            });
            try {
                return done.get(wait.toMillis(), TimeUnit.MILLISECONDS);
            } catch (TimeoutException late) {
                if (taken.compareAndSet(false, true)) throw new Busy();
                return done.get();
            }
        } catch (RejectedExecutionException full) {
            throw new Busy();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            if (taken.compareAndSet(false, true)) throw new Busy();
            // It is running and will finish; only this caller stops waiting.
            throw new IllegalStateException("Interrupted while a change was running", e);
        } catch (ExecutionException e) {
            if (e.getCause() instanceof RuntimeException failure) throw failure;
            if (e.getCause() instanceof Error error) throw error;
            throw new IllegalStateException(e.getCause());
        }
    }
}
