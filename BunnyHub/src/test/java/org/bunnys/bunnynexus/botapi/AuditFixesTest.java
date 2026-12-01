package org.bunnys.bunnynexus.botapi;

import org.bunnys.bunnynexus.accounts.StoreUnavailable;
import org.bunnys.bunnynexus.accounts.WebSessions;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Function;

import static org.bunnys.bunnynexus.botapi.TestRequests.*;
import static org.junit.jupiter.api.Assertions.*;

/**
 * The 2026-12-01 audit's pipeline findings: a MongoDB outage can't take the public reads down (2), a write is never
 * interrupted and past its budget answers {@code still_saving} (3), shutdown drains running writes (3), and the writes
 * kill switch leaves data deletion alone.
 */
class AuditFixesTest {
    private final MutableClock clock = new MutableClock(Instant.parse("2026-12-01T12:00:00Z"));
    private final List<Pipeline> opened = new ArrayList<>();
    private final AtomicBoolean writeFinished = new AtomicBoolean(), writeInterrupted = new AtomicBoolean();
    private final CountDownLatch writeStarted = new CountDownLatch(1);
    private volatile long writeMillis = 600;

    private Router router() {
        return new Router()
                .get("/x", Router.Kind.PUBLIC, RateLimiter.Limit.PUBLIC_READ, r -> ApiResponse.json(200, "{\"a\":1}".getBytes()))
                .add("GET", "/private", Router.Kind.SESSION, RateLimiter.Limit.USER_READ, true, null, r -> ApiResponse.json(200, "{}".getBytes()))
                .add("PUT", "/save", Router.Kind.WRITE, RateLimiter.Limit.USER_WRITE, false, null, true, r -> {
                    writeStarted.countDown();
                    try {
                        Thread.sleep(writeMillis);
                    } catch (InterruptedException e) {
                        writeInterrupted.set(true);
                        throw e;
                    }
                    writeFinished.set(true);
                    return ApiResponse.json(200, "{}".getBytes());
                })
                .unpausableChange("DELETE", "/mine", RateLimiter.Limit.USER_WRITE, null, r -> ApiResponse.json(200, "{}".getBytes()));
    }

    private Pipeline pipeline(Function<String, Optional<WebSessions.Session>> sessions, Pipeline.WriteNonces nonces, boolean writesOn) {
        var p = new Pipeline(router(), new Signatures(KEYS, clock, clock.instant().minusSeconds(60)), new RateLimiter(clock), o -> {},
                Pipeline.MAX_IN_FLIGHT, Duration.ofMillis(300), false, clock, sessions, nonces, () -> writesOn);
        opened.add(p);
        return p;
    }

    @AfterEach void close() { opened.forEach(Pipeline::close); }

    static String token() { return "t".repeat(43); }

    @Test void sessionLookupsDuringAMongoOutageAre503AndNeverStarveThePublicReads() throws Exception {
        // Each lookup waits as the driver would (shortened), then reports the outage.
        var p = pipeline(t -> {
            try { Thread.sleep(400); } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
            throw new StoreUnavailable(null);
        }, n -> true, true);
        ExecutorService pool = Executors.newFixedThreadPool(40);
        List<Future<ApiResponse>> waiting = new ArrayList<>();
        for (int i = 0; i < 40; i++) waiting.add(pool.submit(() -> p.handle(signed(clock).target("/private").session(token()).build())));
        Thread.sleep(100);
        // 40 lookups are hanging on MongoDB right now; none of them holds an in-flight permit.
        assertEquals(0, p.inFlight());
        for (int i = 0; i < 10; i++) assertEquals(200, p.handle(signed(clock).target("/x").build()).status(), "public reads keep working");
        for (var f : waiting) {
            ApiResponse r = f.get(5, TimeUnit.SECONDS);
            assertEquals(503, r.status());
            assertTrue(r.bodyText().contains("\"error\":\"unavailable\""), r.bodyText());
        }
        pool.shutdownNow();
    }

    @Test void aNonceStoreOutageRefusesTheWriteWith503() {
        var p = pipeline(t -> Optional.empty(), n -> { throw new StoreUnavailable(null); }, true);
        ApiResponse r = p.handle(signed(clock).method("PUT").target("/save").body("{}").build());
        assertEquals(503, r.status());
        assertTrue(r.bodyText().contains("\"unavailable\""));
        assertFalse(writeFinished.get(), "a write whose nonce isn't stored never starts");
    }

    @Test void aWritePastItsBudgetIsStillSavingNotInterruptedAndKeepsItsPermitUntilItEnds() throws Exception {
        var p = pipeline(t -> Optional.empty(), n -> true, true);
        ApiResponse r = p.handle(signed(clock).method("PUT").target("/save").body("{}").build());
        assertEquals(503, r.status());
        assertTrue(r.bodyText().contains("\"error\":\"still_saving\""), r.bodyText());
        assertEquals(1, p.inFlight(), "the running write still counts as in flight");
        assertEquals(1, p.writesRunning());
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
        while ((!writeFinished.get() || p.inFlight() > 0 || p.writesRunning() > 0) && System.nanoTime() < deadline) Thread.onSpinWait();
        assertTrue(writeFinished.get(), "the write finished");
        assertFalse(writeInterrupted.get(), "and was never interrupted");
        assertEquals(0, p.inFlight(), "its permit came back when it ended");
        assertEquals(0, p.writesRunning());
    }

    @Test void shutdownRefusesNewWritesAndWaitsForRunningOnes() throws Exception {
        writeMillis = 500;
        var p = pipeline(t -> Optional.empty(), n -> true, true);
        var running = CompletableFuture.supplyAsync(() -> p.handle(signed(clock).method("PUT").target("/save").body("{}").build()));
        assertTrue(writeStarted.await(5, TimeUnit.SECONDS));
        var drained = CompletableFuture.supplyAsync(() -> p.drain(Duration.ofSeconds(5)));
        Thread.sleep(50);
        ApiResponse late = p.handle(signed(clock).method("PUT").target("/save").body("{}").build());
        assertEquals(503, late.status());
        assertTrue(late.bodyText().contains("restarting"), late.bodyText());
        assertEquals(0, drained.get(5, TimeUnit.SECONDS), "the drain waited for the running write");
        assertTrue(writeFinished.get());
        assertFalse(writeInterrupted.get());
        running.get(5, TimeUnit.SECONDS);
        assertEquals(200, p.handle(signed(clock).target("/x").build()).status(), "reads still answer while shutting down");
    }

    @Test void theDrainGivesUpAfterItsLimit() throws Exception {
        writeMillis = 2_000;
        var p = pipeline(t -> Optional.empty(), n -> true, true);
        CompletableFuture.runAsync(() -> p.handle(signed(clock).method("PUT").target("/save").body("{}").build()));
        assertTrue(writeStarted.await(5, TimeUnit.SECONDS));
        assertEquals(1, p.drain(Duration.ofMillis(100)), "one write still running when the wait ended");
    }

    @Test void theKillSwitchPausesChangesButNotDeletingYourData() {
        var user = new WebSessions.Session("h".repeat(64), "300000000000000001", "Bunny", Optional.empty(), List.of(), Instant.EPOCH, Instant.EPOCH,
                Instant.MAX, Instant.EPOCH);
        var p = pipeline(t -> Optional.of(user), n -> true, false);
        assertTrue(p.handle(signed(clock).method("PUT").target("/save").body("{}").build()).bodyText().contains("writes_off"));
        assertEquals(200, p.handle(signed(clock).method("DELETE").target("/mine").session(token()).build()).status());
    }
}
