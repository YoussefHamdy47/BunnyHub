package org.bunnys.bunnynexus.web;

import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;

import java.time.Clock;
import java.time.Duration;

/**
 * In-memory token buckets (section 9.2): a capacity (burst) refilled continuously at a rate. Keys live in one
 * Caffeine cache, at most 20,000 of them, each forgotten 10 minutes after its last use (section 6.3), so a flood of
 * distinct addresses cannot grow memory. The clock is injected so tests drive time.
 */
public final class RateLimiter {
    /** Section 9.2, the phase 1 classes. Rate is per minute. */
    public enum Limit {
        PAGE(120, 40), API(60, 20),
        /** {@code /healthz}: 30 a minute per IP (section 9.2); the doc gives no burst, so the burst is the full minute. */
        HEALTH(30, 30);

        public final int perMinute, burst;
        Limit(int perMinute, int burst) { this.perMinute = perMinute; this.burst = burst; }
        double perNano() { return perMinute / 60e9; }
    }

    /**
     * @param retryAfter seconds until this request would pass (0 when allowed)
     * @param reset      seconds until the bucket is full again
     */
    public record Decision(boolean allowed, int limit, int remaining, long retryAfter, long reset) {}

    public static final int MAX_KEYS = 20_000;
    public static final Duration FORGET_AFTER = Duration.ofMinutes(10);

    private static final class Bucket {
        double tokens;
        long at;
        Bucket(double tokens, long at) { this.tokens = tokens; this.at = at; }
    }

    private final Clock clock;
    private final Cache<String, Bucket> buckets;

    public RateLimiter(Clock clock) { this(clock, MAX_KEYS); }

    RateLimiter(Clock clock, int maxKeys) {
        this.clock = clock;
        // Maintenance on the calling thread: deterministic in tests, and cheap.
        this.buckets = Caffeine.newBuilder().maximumSize(maxKeys).expireAfterAccess(FORGET_AFTER)
                .ticker(this::nanos).executor(Runnable::run).build();
    }

    private long nanos() {
        var now = clock.instant();
        return now.getEpochSecond() * 1_000_000_000L + now.getNano();
    }

    /** Takes {@code cost} tokens (assets cost 0.1) from {@code key}'s bucket of this class. */
    public Decision take(Limit limit, String key, double cost) {
        long now = nanos();
        Bucket bucket = buckets.get(limit.name() + '|' + key, k -> new Bucket(limit.burst, now));
        synchronized (bucket) {
            bucket.tokens = Math.min(limit.burst, bucket.tokens + Math.max(0, now - bucket.at) * limit.perNano());
            bucket.at = now;
            boolean allowed = bucket.tokens >= cost;
            if (allowed) bucket.tokens -= cost;
            long retry = allowed ? 0 : (long) Math.ceil((cost - bucket.tokens) / limit.perNano() / 1e9);
            long reset = (long) Math.ceil((limit.burst - bucket.tokens) / limit.perNano() / 1e9);
            return new Decision(allowed, limit.burst, (int) Math.floor(bucket.tokens), Math.max(allowed ? 0 : 1, retry), reset);
        }
    }

    /** Buckets held right now (after pending evictions), for tests and the hourly summary. */
    long size() {
        buckets.cleanUp();
        return buckets.estimatedSize();
    }
}
