package org.bunnys.bunnynexus.botapi;

import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import com.github.benmanes.caffeine.cache.Expiry;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.Deque;

/**
 * The Bot API's token buckets (docs/WEBSITE_DESIGN.md section 10.2): the last line, even if the website misbehaves.
 * A bucket holds {@code burst} tokens and refills continuously at {@code amount} per {@code per}. Keys live in one
 * Caffeine cache of at most 20,000 (section 6.5). An idle bucket is forgotten after 10 minutes, or after the time it
 * takes to refill from empty when that is longer, so forgetting one never hands out tokens early (a test DM bucket
 * refills in an hour).
 *
 * <p>Also the write block: a user who trips the write limits more than 20 times in 10 minutes is refused all writes
 * for an hour. The clock is injected so tests drive time.
 */
public class RateLimiter {
    /** Section 10.2. */
    public enum Limit {
        /** Every request whose signature verifies, any path: checked before its nonce is stored (pentest finding B3). */
        SIGNED(1200, Duration.ofMinutes(1), 300),
        PUBLIC_READ(120, Duration.ofMinutes(1), 60),
        EXCHANGE(60, Duration.ofMinutes(1), 30),
        USER_READ(120, Duration.ofMinutes(1), 40),
        USER_WRITE(20, Duration.ofMinutes(1), 10),
        GUILD_WRITE(30, Duration.ofMinutes(1), 10),
        SETUP_EVERYTHING(1, Duration.ofMinutes(10), 1),
        /** Turning your own DMs off: its own allowance, so saves and test DMs can't use it up. */
        TURN_OFF(10, Duration.ofMinutes(1), 10),
        TEST_DM(3, Duration.ofHours(1), 3),
        DISCORD_REST(5, Duration.ofSeconds(1), 10),
        /** Member lookups per user (audit finding 6), so a few accounts cycling through servers can't starve {@code discord-rest}. */
        MEMBER_LOOKUP(1, Duration.ofSeconds(1), 3),
        /** {@code POST /stats}: the website reports once a minute; this leaves room for a retry or a second copy. */
        STATS(6, Duration.ofMinutes(1), 3);

        public final int amount, burst;
        public final Duration per;
        Limit(int amount, Duration per, int burst) { this.amount = amount; this.per = per; this.burst = burst; }

        double perNano() { return (double) amount / per.toNanos(); }

        /** How long a bucket of this class takes to refill from empty. */
        Duration refill() { return Duration.ofNanos((long) Math.ceil(burst / perNano())); }

        /** How long an idle bucket is kept: 10 minutes, or the refill time when longer. */
        Duration forgetAfter() { return refill().compareTo(FORGET_AFTER) > 0 ? refill() : FORGET_AFTER; }
    }

    /**
     * @param retryAfter seconds until this request would pass (0 when allowed)
     */
    public record Decision(boolean allowed, int remaining, long retryAfter) {}

    public static final int MAX_KEYS = 20_000;
    public static final Duration FORGET_AFTER = Duration.ofMinutes(10);
    /** Section 10.2: more than this many refused writes in the window blocks the user's writes. */
    public static final int STRIKES = 20;
    public static final Duration STRIKE_WINDOW = Duration.ofMinutes(10);
    public static final Duration BLOCKED_FOR = Duration.ofHours(1);

    private static final class Bucket {
        final Limit limit;
        double tokens;
        long at;
        Bucket(Limit limit, long at) { this.limit = limit; this.tokens = limit.burst; this.at = at; }
    }

    private static final class Strikes {
        final Deque<Instant> times = new ArrayDeque<>();
        Instant blockedUntil = Instant.MIN;
    }

    private final Clock clock;
    private final Cache<String, Bucket> buckets;
    private final Cache<String, Strikes> strikes;

    private static final RateLimiter SHARED = new RateLimiter(Clock.systemUTC());

    /** The one set of per-person limits of this process: the Bot API and the DM buttons in Discord take from it alike. */
    public static RateLimiter shared() { return SHARED; }

    public RateLimiter(Clock clock) { this(clock, MAX_KEYS); }

    RateLimiter(Clock clock, int maxKeys) {
        this.clock = clock;
        // Maintenance on the calling thread: deterministic in tests, and cheap.
        this.buckets = Caffeine.newBuilder().maximumSize(maxKeys).expireAfter(new Expiry<String, Bucket>() {
                    @Override public long expireAfterCreate(String key, Bucket b, long now) { return b.limit.forgetAfter().toNanos(); }
                    @Override public long expireAfterUpdate(String key, Bucket b, long now, long left) { return b.limit.forgetAfter().toNanos(); }
                    @Override public long expireAfterRead(String key, Bucket b, long now, long left) { return b.limit.forgetAfter().toNanos(); }
                }).ticker(this::nanos).executor(Runnable::run).build();
        Duration keepStrikes = BLOCKED_FOR.compareTo(STRIKE_WINDOW) > 0 ? BLOCKED_FOR : STRIKE_WINDOW;
        this.strikes = Caffeine.newBuilder().maximumSize(maxKeys).expireAfterAccess(keepStrikes)
                .ticker(this::nanos).executor(Runnable::run).build();
    }

    private long nanos() {
        var now = clock.instant();
        return now.getEpochSecond() * 1_000_000_000L + now.getNano();
    }

    /** Takes one token from {@code key}'s bucket of this class ({@code ""} for the global classes). */
    public Decision take(Limit limit, String key) {
        long now = nanos();
        Bucket bucket = buckets.get(limit.name() + '|' + key, k -> new Bucket(limit, now));
        synchronized (bucket) {
            bucket.tokens = Math.min(limit.burst, bucket.tokens + Math.max(0, now - bucket.at) * limit.perNano());
            bucket.at = now;
            boolean allowed = bucket.tokens >= 1;
            if (allowed) bucket.tokens -= 1;
            long retry = allowed ? 0 : Math.max(1, (long) Math.ceil((1 - bucket.tokens) / limit.perNano() / 1e9));
            return new Decision(allowed, (int) Math.floor(bucket.tokens), retry);
        }
    }

    /** Gives back the token a request took when nothing ran after all (a refused "Set Up Everything"), up to the burst. */
    public void refund(Limit limit, String key) {
        Bucket bucket = buckets.getIfPresent(limit.name() + '|' + key);
        if (bucket == null) return;
        synchronized (bucket) { bucket.tokens = Math.min(limit.burst, bucket.tokens + 1); }
    }

    /**
     * Records that {@code userId} tripped a write limit; returns true when that makes more than {@link #STRIKES} in
     * {@link #STRIKE_WINDOW}, which blocks the user's writes for {@link #BLOCKED_FOR}.
     */
    public boolean strike(String userId) {
        Instant now = clock.instant();
        Strikes s = strikes.get(userId, k -> new Strikes());
        synchronized (s) {
            s.times.addLast(now);
            while (!s.times.isEmpty() && !s.times.peekFirst().isAfter(now.minus(STRIKE_WINDOW))) s.times.removeFirst();
            if (s.times.size() > STRIKES && !now.isBefore(s.blockedUntil)) {
                s.blockedUntil = now.plus(BLOCKED_FOR);
                s.times.clear();
                return true;
            }
            return false;
        }
    }

    /** Seconds left on a write block, or 0. */
    public long writeBlocked(String userId) {
        Strikes s = strikes.getIfPresent(userId);
        if (s == null) return 0;
        synchronized (s) {
            Instant now = clock.instant();
            return now.isBefore(s.blockedUntil) ? Math.max(1, Duration.between(now, s.blockedUntil).toSeconds()) : 0;
        }
    }

    /** Buckets held right now (after pending evictions), for tests. */
    long size() {
        buckets.cleanUp();
        return buckets.estimatedSize();
    }
}
