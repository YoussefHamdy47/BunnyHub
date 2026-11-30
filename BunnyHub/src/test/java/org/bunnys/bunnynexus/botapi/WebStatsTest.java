package org.bunnys.bunnynexus.botapi;

import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/** Section 6.4: aggregate counts, summed per hour and path, bounded, retried after a failed write. */
class WebStatsTest {
    static final Instant AT = Instant.parse("2026-11-30T12:34:00Z"), HOUR = Instant.parse("2026-11-30T12:00:00Z");
    private final WebStats stats = new WebStats();

    @Test void countsAreSummedPerHourAndPath() {
        assertTrue(stats.add(AT, "/free-games", 3, Map.of("discord", 2L, "DISCORD", 1L, "evil-campaign", 5L), 0));
        assertTrue(stats.add(AT.plusSeconds(60), "/free-games", 1, Map.of("topgg", 1L), 0));
        assertTrue(stats.add(AT, "/go/free/epic", 0, Map.of(), 2));
        assertTrue(stats.add(AT.plusSeconds(3600), "/", 1, Map.of(), 0));
        assertEquals(List.of(
                new WebStats.Row("2026-11-30T12|/free-games", HOUR, 4, Map.of("discord", 3L, "topgg", 1L), 0),
                new WebStats.Row("2026-11-30T12|/go/free/epic", HOUR, 0, Map.of(), 2),
                new WebStats.Row("2026-11-30T13|/", HOUR.plusSeconds(3600), 1, Map.of(), 0)), stats.drain());
        assertTrue(stats.drain().isEmpty(), "drained");
    }

    @Test void foreignPathsAndNegativeCountsAreRefused() {
        assertFalse(stats.add(AT, "https://evil.example.com", 1, Map.of(), 0));
        assertFalse(stats.add(AT, "/Free-Games", 1, Map.of(), 0));
        assertFalse(stats.add(AT, "/x", -1, Map.of(), 0));
        assertFalse(stats.add(AT, "/" + "a".repeat(200), 1, Map.of(), 0));
        assertTrue(stats.drain().isEmpty());
    }

    @Test void aFailedWriteKeepsTheCountsForTheNextFlush() {
        stats.add(AT, "/", 1, Map.of("discord", 1L), 0);
        assertThrows(IllegalStateException.class, () -> stats.flush(rows -> { throw new IllegalStateException("mongo down"); }));
        stats.add(AT, "/", 1, Map.of(), 0);
        List<WebStats.Row> written = new ArrayList<>();
        stats.flush(written::addAll);
        assertEquals(1, written.size());
        assertEquals(2, written.getFirst().views());
        assertEquals(Map.of("discord", 1L), written.getFirst().refs());
    }

    @Test void keysStayBounded() {
        for (int i = 0; i < 5_000; i++) stats.add(AT, "/go/free/store" + i, 0, Map.of(), 1);
        assertEquals(WebStats.MAX_KEYS, stats.drain().size());
    }
}
