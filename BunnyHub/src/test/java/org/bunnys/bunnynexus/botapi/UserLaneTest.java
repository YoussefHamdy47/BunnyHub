package org.bunnys.bunnynexus.botapi;

import org.bunnys.handler.InteractionExecutor;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

class UserLaneTest {
    static void await(CountDownLatch latch) {
        try { latch.await(5, TimeUnit.SECONDS); } catch (InterruptedException ignored) { /* the test ends */ }
    }

    @Test void itWaitsForThePersonsRunningCommand() {
        try (var executor = new InteractionExecutor("lane", 2, 10)) {
            var finish = new CountDownLatch(1);
            var order = new ConcurrentLinkedQueue<String>();
            executor.submit("1", () -> { await(finish); order.add("command"); });
            CompletableFuture.delayedExecutor(100, TimeUnit.MILLISECONDS).execute(finish::countDown);
            assertEquals(7, UserLane.of(executor::submit, executor::submitLast).last("1", () -> { order.add("deletion"); return 7; }));
            assertEquals("[command, deletion]", order.toString());
        }
    }

    @Test void whatArrivesDuringADeletionIsRefusedAndTheLaneOpensAgainAfterIt() throws Exception {
        try (var executor = new InteractionExecutor("lane", 2, 10)) {
            var lane = UserLane.of(executor::submit, executor::submitLast);
            CountDownLatch running = new CountDownLatch(1), finish = new CountDownLatch(1);
            var deletion = CompletableFuture.supplyAsync(() -> lane.last("1", () -> { running.countDown(); await(finish); return true; }));
            await(running);
            assertThrows(RejectedExecutionException.class, () -> executor.submit("1", () -> fail("a command")));
            assertThrows(UserLane.Busy.class, () -> lane.call("1", () -> fail("a change on the website")));
            assertEquals(2, lane.call("2", () -> 2), "someone else is not held up");
            finish.countDown();
            assertTrue(deletion.get(5, TimeUnit.SECONDS));
            // The lane is taken away once its worker is done with the deletion.
            for (int i = 0; i < 100 && executor.snapshot().keys() > 0; i++) Thread.sleep(10);
            assertEquals(3, lane.call("1", () -> 3));
        }
    }

    @Test void aChangeThatRunsLongerThanTheWaitIsWaitedFor() {
        try (var executor = new InteractionExecutor("lane", 1, 10)) {
            var lane = UserLane.of(executor::submit, executor::submitLast, Duration.ofMillis(50), Duration.ofMillis(50));
            assertEquals(1, lane.call("1", () -> {
                try { Thread.sleep(200); } catch (InterruptedException e) { return 0; }
                return 1;
            }));
        }
    }

    @Test void whatNobodyWaitsForNeverStarts() {
        try (var executor = new InteractionExecutor("lane", 1, 10)) {
            var finish = new CountDownLatch(1);
            var runs = new AtomicInteger();
            executor.submit("1", () -> await(finish));
            assertThrows(UserLane.Busy.class, () -> UserLane.of(executor::submit, executor::submitLast, Duration.ofMillis(50), Duration.ofMillis(50)).call("1", runs::incrementAndGet));
            finish.countDown();
            var done = new CountDownLatch(1);
            executor.submit("1", done::countDown);
            await(done);
            assertEquals(0, done.getCount());
            assertEquals(0, runs.get());
        }
    }

    @Test void aFullQueueIsBusyAndAFailureIsPassedOn() {
        assertThrows(UserLane.Busy.class, () -> UserLane.of((u, r) -> { throw new RejectedExecutionException(); }, (u, r) -> {}).call("1", () -> 1));
        assertThrows(IllegalArgumentException.class, () -> UserLane.of((u, r) -> r.run(), (u, r) -> r.run()).call("1", () -> { throw new IllegalArgumentException(); }));
    }
}
