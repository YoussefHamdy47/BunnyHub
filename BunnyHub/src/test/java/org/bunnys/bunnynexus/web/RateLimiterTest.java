package org.bunnys.bunnynexus.web;

import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.time.Instant;

import static org.junit.jupiter.api.Assertions.*;

/** Section 9.4. */
class RateLimiterTest {
    private final MutableClock clock = new MutableClock(Instant.parse("2026-11-28T12:00:00Z"));

    @Test void aBurstPassesThenTheNextRequestIsRefused() {
        var limiter = new RateLimiter(clock);
        for (int i = 0; i < 40; i++) assertTrue(limiter.take(RateLimiter.Limit.PAGE, "1.2.3.4", 1).allowed(), "request " + i);
        var refused = limiter.take(RateLimiter.Limit.PAGE, "1.2.3.4", 1);
        assertFalse(refused.allowed());
        assertEquals(1, refused.retryAfter(), "120/min refills one token every half second");
        assertEquals(40, refused.limit());
        assertEquals(0, refused.remaining());
    }

    @Test void tokensRefillAsTimePasses() {
        var limiter = new RateLimiter(clock);
        for (int i = 0; i < 20; i++) limiter.take(RateLimiter.Limit.API, "k", 1);
        assertFalse(limiter.take(RateLimiter.Limit.API, "k", 1).allowed());
        clock.advance(Duration.ofSeconds(1));
        assertTrue(limiter.take(RateLimiter.Limit.API, "k", 1).allowed(), "60/min = one token a second");
        assertFalse(limiter.take(RateLimiter.Limit.API, "k", 1).allowed());
        clock.advance(Duration.ofMinutes(5));
        assertEquals(19, limiter.take(RateLimiter.Limit.API, "k", 1).remaining(), "refill stops at the burst");
    }

    @Test void classesAndKeysAreIndependent() {
        var limiter = new RateLimiter(clock);
        for (int i = 0; i < 40; i++) limiter.take(RateLimiter.Limit.PAGE, "a", 1);
        assertFalse(limiter.take(RateLimiter.Limit.PAGE, "a", 1).allowed());
        assertTrue(limiter.take(RateLimiter.Limit.API, "a", 1).allowed(), "the API bucket is separate");
        assertTrue(limiter.take(RateLimiter.Limit.HEALTH, "a", 1).allowed(), "so is /healthz");
        assertTrue(limiter.take(RateLimiter.Limit.PAGE, "b", 1).allowed(), "other clients are untouched");
    }

    @Test void assetsCostATenth() {
        var limiter = new RateLimiter(clock);
        int passed = 0;
        while (limiter.take(RateLimiter.Limit.PAGE, "a", 0.1).allowed()) passed++;
        assertTrue(passed >= 399 && passed <= 400, "40 tokens at 0.1 each: " + passed);
    }

    @Test void healthHasItsOwnThirtyAMinute() {
        var limiter = new RateLimiter(clock);
        for (int i = 0; i < 30; i++) assertTrue(limiter.take(RateLimiter.Limit.HEALTH, "m", 1).allowed());
        assertFalse(limiter.take(RateLimiter.Limit.HEALTH, "m", 1).allowed());
    }

    @Test void memoryStaysBoundedUnderAFloodOfKeys() {
        var limiter = new RateLimiter(clock);
        for (int i = 0; i < 100_000; i++) limiter.take(RateLimiter.Limit.PAGE, "10." + (i >> 16) + "." + ((i >> 8) & 255) + "." + (i & 255), 1);
        assertTrue(limiter.size() <= RateLimiter.MAX_KEYS, "held " + limiter.size());
    }

    @Test void idleKeysAreForgotten() {
        var limiter = new RateLimiter(clock);
        limiter.take(RateLimiter.Limit.PAGE, "a", 1);
        clock.advance(RateLimiter.FORGET_AFTER.plusSeconds(1));
        assertEquals(0, limiter.size());
    }
}
