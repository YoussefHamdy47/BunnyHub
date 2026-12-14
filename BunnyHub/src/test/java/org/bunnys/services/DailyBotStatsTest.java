package org.bunnys.services;

import org.junit.jupiter.api.Test;
import java.time.Instant;
import static org.junit.jupiter.api.Assertions.*;

class DailyBotStatsTest {
    @Test void noonUsesCairosWinterAndSummerOffsets() {
        assertFalse(DailyBotStats.due(Instant.parse("2026-12-14T09:59:59Z")));
        assertTrue(DailyBotStats.due(Instant.parse("2026-12-14T10:00:00Z")));
        assertFalse(DailyBotStats.due(Instant.parse("2026-07-14T08:59:59Z")));
        assertTrue(DailyBotStats.due(Instant.parse("2026-07-14T09:00:00Z")));
        assertTrue(DailyBotStats.due(Instant.parse("2026-12-14T21:59:59Z")), "catch up later the same Cairo day");
        assertFalse(DailyBotStats.due(Instant.parse("2026-12-14T22:00:00Z")), "the next Cairo day waits for noon");
    }
}
