package org.bunnys.bunnynexus.botapi;

import org.bunnys.utils.BunnyLog;

import java.time.Clock;
import java.util.Locale;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicLongArray;
import java.util.function.Consumer;

/**
 * Counts for the hourly line (section 14):
 * {@code [BotApi] 1h: 1,210 calls (public 60 · session 400 · writes 12) · 401s 0 · 429s 2 · 5xx 0 · p95 22 ms · logins 3},
 * and the warning when more than 10 requests in one minute fail their signature (someone is probing, or the keys are
 * out of sync). Fixed-size counters and a latency histogram, so memory never grows with traffic.
 */
final class ApiMetrics implements Consumer<Pipeline.Outcome> {
    /** Upper bounds of the latency buckets, in milliseconds; the last bucket is everything slower. */
    static final long[] BOUNDS_MS = {1, 2, 3, 5, 8, 10, 15, 20, 30, 40, 50, 75, 100, 150, 200, 300, 500, 750, 1000, 2000, 5000, 10000};
    /** Section 14: a burst is more than this many 401s in a minute. */
    static final int UNSIGNED_BURST = 10;

    private static final int TOTAL = 0, PUBLIC = 1, SESSION = 2, WRITES = 3, UNSIGNED = 4, LIMITED = 5, SERVER_ERROR = 6, LOGINS = 7;
    private volatile AtomicLongArray counts = new AtomicLongArray(8);
    private volatile AtomicLongArray latency = new AtomicLongArray(BOUNDS_MS.length + 1);

    private final Clock clock;
    private final Consumer<String> warn;
    private final AtomicLong burstMinute = new AtomicLong(-1);
    private int burstCount;
    private boolean burstWarned;

    ApiMetrics(Clock clock) { this(clock, BunnyLog::warning); }

    ApiMetrics(Clock clock, Consumer<String> warn) { this.clock = clock; this.warn = warn; }

    @Override public void accept(Pipeline.Outcome o) {
        AtomicLongArray c = counts, l = latency;
        c.incrementAndGet(TOTAL);
        if (o.kind() == Router.Kind.PUBLIC) c.incrementAndGet(PUBLIC);
        if (o.kind() == Router.Kind.SESSION) c.incrementAndGet(SESSION);
        if (o.kind() == Router.Kind.WRITE) c.incrementAndGet(WRITES);
        if (o.status() == 401 && o.refused() != null) {
            c.incrementAndGet(UNSIGNED);
            unsigned();
        }
        if (o.status() == 429) c.incrementAndGet(LIMITED);
        // A login is a successful code exchange (nothing called login() before, so the line always said "logins 0").
        if (o.status() == 200 && EXCHANGE.equals(o.route())) c.incrementAndGet(LOGINS);
        if (o.status() >= 500) c.incrementAndGet(SERVER_ERROR);
        long ms = o.nanos() / 1_000_000;
        int bucket = 0;
        while (bucket < BOUNDS_MS.length && ms > BOUNDS_MS[bucket]) bucket++;
        l.incrementAndGet(bucket);
    }

    /** The route whose 200 is a login. */
    static final String EXCHANGE = "/internal/v1/auth/exchange";

    private synchronized void unsigned() {
        long minute = clock.instant().getEpochSecond() / 60;
        if (burstMinute.getAndSet(minute) != minute) {
            burstCount = 0;
            burstWarned = false;
        }
        if (++burstCount > UNSIGNED_BURST && !burstWarned) {
            burstWarned = true;
            warn.accept("[BotApi] More than " + UNSIGNED_BURST + " requests failed their signature this minute: "
                    + "someone is probing, or the website's key is out of sync.");
        }
    }

    /** The line for the hour just ended, and a fresh start for the next one. */
    String drainLine() {
        AtomicLongArray c = counts, l = latency;
        counts = new AtomicLongArray(8);
        latency = new AtomicLongArray(BOUNDS_MS.length + 1);
        long total = c.get(TOTAL);
        return String.format(Locale.ROOT, "[BotApi] 1h: %,d calls (public %,d · session %,d · writes %,d) · 401s %,d · 429s %,d · 5xx %,d · p95 %s · logins %,d",
                total, c.get(PUBLIC), c.get(SESSION), c.get(WRITES), c.get(UNSIGNED), c.get(LIMITED), c.get(SERVER_ERROR), p95(l, total), c.get(LOGINS));
    }

    static String p95(AtomicLongArray l, long total) {
        if (total == 0) return "-";
        long needed = (long) Math.ceil(total * 0.95), seen = 0;
        for (int i = 0; i < l.length(); i++) {
            seen += l.get(i);
            if (seen >= needed) return i < BOUNDS_MS.length ? BOUNDS_MS[i] + " ms" : "over " + BOUNDS_MS[BOUNDS_MS.length - 1] + " ms";
        }
        return "-";
    }
}
