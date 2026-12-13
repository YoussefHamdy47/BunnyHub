package org.bunnys.bunnynexus.botapi;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import java.time.Duration;
import java.time.Instant;

import static org.junit.jupiter.api.Assertions.*;

/** Section 10.2: the Bot API's buckets, and the write block. */
class RateLimiterTest {
    private final MutableClock clock = new MutableClock(Instant.parse("2026-11-30T12:00:00Z"));

    @Test void theTableIsSection102() {
        assertLimit(RateLimiter.Limit.PUBLIC_READ, 120, Duration.ofMinutes(1), 60);
        assertLimit(RateLimiter.Limit.EXCHANGE, 60, Duration.ofMinutes(1), 30);
        assertLimit(RateLimiter.Limit.USER_READ, 120, Duration.ofMinutes(1), 40);
        assertLimit(RateLimiter.Limit.USER_WRITE, 20, Duration.ofMinutes(1), 10);
        assertLimit(RateLimiter.Limit.GUILD_WRITE, 30, Duration.ofMinutes(1), 10);
        assertLimit(RateLimiter.Limit.SETUP_EVERYTHING, 1, Duration.ofMinutes(10), 1);
        assertLimit(RateLimiter.Limit.TEST_DM, 3, Duration.ofHours(1), 3);
        assertLimit(RateLimiter.Limit.DISCORD_REST, 5, Duration.ofSeconds(1), 10);
        assertLimit(RateLimiter.Limit.MEMBER_LOOKUP, 1, Duration.ofSeconds(1), 3);
        assertLimit(RateLimiter.Limit.SIGNED, 1200, Duration.ofMinutes(1), 300);
        assertLimit(RateLimiter.Limit.STATS, 6, Duration.ofMinutes(1), 3);
        assertLimit(RateLimiter.Limit.TURN_OFF, 10, Duration.ofMinutes(1), 10);
        assertEquals(12, RateLimiter.Limit.values().length);
    }

    private static void assertLimit(RateLimiter.Limit l, int amount, Duration per, int burst) {
        assertEquals(amount, l.amount, l.name());
        assertEquals(per, l.per, l.name());
        assertEquals(burst, l.burst, l.name());
    }

    @ParameterizedTest @EnumSource(RateLimiter.Limit.class)
    void aBurstPassesThenTheNextIsRefusedUntilOneTokenRefills(RateLimiter.Limit limit) {
        var limiter = new RateLimiter(clock);
        for (int i = 0; i < limit.burst; i++) assertTrue(limiter.take(limit, "k").allowed(), limit + " request " + i);
        var refused = limiter.take(limit, "k");
        assertFalse(refused.allowed());
        long oneToken = (long) Math.ceil(limit.per.toSeconds() / (double) limit.amount);
        assertEquals(Math.max(1, oneToken), refused.retryAfter(), limit.name());
        clock.advance(Duration.ofNanos(limit.per.toNanos() / limit.amount + 1));
        assertTrue(limiter.take(limit, "k").allowed(), limit + " refills one token");
        assertFalse(limiter.take(limit, "k").allowed());
    }

    @Test void classesAndKeysAreIndependent() {
        var limiter = new RateLimiter(clock);
        for (int i = 0; i < 10; i++) limiter.take(RateLimiter.Limit.USER_WRITE, "user-a");
        assertFalse(limiter.take(RateLimiter.Limit.USER_WRITE, "user-a").allowed());
        assertTrue(limiter.take(RateLimiter.Limit.USER_READ, "user-a").allowed(), "reads are a separate bucket");
        assertTrue(limiter.take(RateLimiter.Limit.USER_WRITE, "user-b").allowed(), "other users are untouched");
    }

    @Test void refillStopsAtTheBurst() {
        var limiter = new RateLimiter(clock);
        limiter.take(RateLimiter.Limit.PUBLIC_READ, "");
        clock.advance(Duration.ofMinutes(5));
        assertEquals(59, limiter.take(RateLimiter.Limit.PUBLIC_READ, "").remaining());
    }

    @ParameterizedTest @EnumSource(RateLimiter.Limit.class)
    void memoryStaysBoundedUnderAHundredThousandKeys(RateLimiter.Limit limit) {
        var limiter = new RateLimiter(clock);
        for (int i = 0; i < 100_000; i++) assertTrue(limiter.take(limit, "key" + i).allowed(), "a new key starts full");
        assertTrue(limiter.size() <= RateLimiter.MAX_KEYS, limit + " held " + limiter.size());
        for (int i = 0; i < 100_000; i++) limiter.strike("user" + i);
        assertEquals(0, limiter.writeBlocked("user99999"), "one strike each blocks nobody");
    }

    @Test void idleBucketsAreForgottenAfterTenMinutes() {
        var limiter = new RateLimiter(clock);
        limiter.take(RateLimiter.Limit.USER_READ, "a");
        clock.advance(RateLimiter.FORGET_AFTER.plusSeconds(1));
        assertEquals(0, limiter.size());
    }

    @Test void slowBucketsAreKeptUntilTheyWouldBeFullAnyway() {
        var limiter = new RateLimiter(clock);
        for (int i = 0; i < 3; i++) assertTrue(limiter.take(RateLimiter.Limit.TEST_DM, "u").allowed());
        clock.advance(Duration.ofMinutes(21));
        assertTrue(limiter.take(RateLimiter.Limit.TEST_DM, "u").allowed(), "21 idle minutes refill one of the three tokens");
        assertFalse(limiter.take(RateLimiter.Limit.TEST_DM, "u").allowed(), "forgetting the bucket would have handed out three");
        assertEquals(Duration.ofHours(1), RateLimiter.Limit.TEST_DM.forgetAfter());
        assertEquals(RateLimiter.FORGET_AFTER, RateLimiter.Limit.PUBLIC_READ.forgetAfter());
    }

    @Test void moreThanTwentyStrikesInTenMinutesBlockWritesForAnHour() {
        var limiter = new RateLimiter(clock);
        for (int i = 0; i < RateLimiter.STRIKES; i++) assertFalse(limiter.strike("u"), "strike " + i);
        assertEquals(0, limiter.writeBlocked("u"));
        assertTrue(limiter.strike("u"), "the 21st blocks");
        assertEquals(3600, limiter.writeBlocked("u"));
        assertEquals(0, limiter.writeBlocked("other"));
        clock.advance(RateLimiter.BLOCKED_FOR);
        assertEquals(0, limiter.writeBlocked("u"), "an hour later");
    }

    @Test void strikesOutsideTheWindowDoNotCount() {
        var limiter = new RateLimiter(clock);
        for (int i = 0; i < 30; i++) {
            assertFalse(limiter.strike("u"));
            clock.advance(Duration.ofMinutes(1));
        }
        assertEquals(0, limiter.writeBlocked("u"), "one a minute stays at 10 in any 10 minutes");
    }
}
