package org.bunnys.bunnynexus.updates;

import org.bunnys.bunnynexus.freebies.FreebieSystem;

import java.time.Duration;
import java.time.Instant;

/**
 * Games given away in the last 30 days and their combined worth: the ads' "$312 in free games this month" and the
 * website's stats. One query, kept for an hour and shared by both, so the website adds no database work.
 */
public final class MonthTotals {
    private MonthTotals() {}

    static final Duration KEPT = Duration.ofHours(1);
    static final Duration WINDOW = Duration.ofDays(30);
    static final int LIMIT = 300;

    /** @param cents combined worth in US cents (games without a price count as $0) */
    public record Total(int games, long cents) {
        public static final Total NONE = new Total(0, 0);
        /** "$312" or "$44.98". */
        public String worth() { return AdContext.dollars(cents); }
    }

    private record Cached(Total total, Instant at) {}
    private static volatile Cached cached;

    /** The cached total, re-read when older than an hour; zero while free-game alerts are off. */
    public static Total get(Instant now) {
        Cached current = cached;
        if (current != null && current.at().plus(KEPT).isAfter(now)) return current.total();
        var freebies = FreebieSystem.current();
        if (freebies.isEmpty()) return Total.NONE;
        long[] total = AdContexts.total(freebies.get().givenAwaySince(now.minus(WINDOW), LIMIT));
        Total fresh = new Total((int) total[0], total[1]);
        cached = new Cached(fresh, now);
        return fresh;
    }
}
