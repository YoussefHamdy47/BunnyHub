package org.bunnys.bunnynexus.web;

import java.util.Locale;
import java.util.concurrent.atomic.AtomicLongArray;
import java.util.function.Consumer;

/**
 * Counts for the hourly summary line (section 11):
 * {@code [Web] 1h: 4,210 requests (pages 3,900 · api 250) · 304s 41% · 429s 12 · 5xx 0 · p95 38 ms}.
 * Fixed-size counters and a latency histogram, so memory never grows with traffic. Phase 1 has no dashboard, logins
 * or saves, so those parts of the line come with phase 2.
 */
final class WebMetrics implements Consumer<Pipeline.Outcome> {
    /** Upper bounds of the latency buckets, in milliseconds; the last bucket is everything slower. */
    static final long[] BOUNDS_MS = {1, 2, 3, 5, 8, 10, 15, 20, 30, 40, 50, 75, 100, 150, 200, 300, 500, 750, 1000, 2000, 5000, 10000};

    private static final int TOTAL = 0, API = 1, NOT_MODIFIED = 2, LIMITED = 3, SERVER_ERROR = 4;
    private volatile AtomicLongArray counts = new AtomicLongArray(5);
    private volatile AtomicLongArray latency = new AtomicLongArray(BOUNDS_MS.length + 1);

    @Override public void accept(Pipeline.Outcome o) {
        AtomicLongArray c = counts, l = latency;
        c.incrementAndGet(TOTAL);
        if (o.routeClass() == Router.RouteClass.API) c.incrementAndGet(API);
        if (o.status() == 304) c.incrementAndGet(NOT_MODIFIED);
        if (o.status() == 429) c.incrementAndGet(LIMITED);
        if (o.status() >= 500) c.incrementAndGet(SERVER_ERROR);
        long ms = o.nanos() / 1_000_000;
        int bucket = 0;
        while (bucket < BOUNDS_MS.length && ms > BOUNDS_MS[bucket]) bucket++;
        l.incrementAndGet(bucket);
    }

    /** The line for the hour just ended, and a fresh start for the next one. */
    String drainLine() {
        AtomicLongArray c = counts, l = latency;
        counts = new AtomicLongArray(5);
        latency = new AtomicLongArray(BOUNDS_MS.length + 1);
        long total = c.get(TOTAL), api = c.get(API);
        long percent304 = total == 0 ? 0 : Math.round(100.0 * c.get(NOT_MODIFIED) / total);
        return String.format(Locale.ROOT, "[Web] 1h: %,d requests (pages %,d · api %,d) · 304s %d%% · 429s %,d · 5xx %,d · p95 %s",
                total, total - api, api, percent304, c.get(LIMITED), c.get(SERVER_ERROR), p95(l, total));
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
