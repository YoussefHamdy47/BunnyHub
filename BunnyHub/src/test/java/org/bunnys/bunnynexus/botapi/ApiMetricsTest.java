package org.bunnys.bunnynexus.botapi;

import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/** Section 14: the hourly line and the 401 burst warning. */
class ApiMetricsTest {
    private final MutableClock clock = new MutableClock(Instant.parse("2026-11-30T12:00:05Z"));
    private final List<String> warnings = new ArrayList<>();
    private final ApiMetrics metrics = new ApiMetrics(clock, warnings::add);

    private void outcome(Router.Kind kind, int status, long ms, Signatures.Failure refused) {
        metrics.accept(new Pipeline.Outcome(kind, status, ms * 1_000_000, refused));
    }

    @Test void aSuccessfulCodeExchangeCountsAsALogin() {
        metrics.accept(new Pipeline.Outcome(Router.Kind.WRITE, 200, 1_000_000, null, ApiMetrics.EXCHANGE));
        metrics.accept(new Pipeline.Outcome(Router.Kind.WRITE, 400, 1_000_000, null, ApiMetrics.EXCHANGE));
        metrics.accept(new Pipeline.Outcome(Router.Kind.WRITE, 200, 1_000_000, null, "/internal/v1/me/alerts"));
        assertTrue(metrics.drainLine().endsWith("logins 1"), "only the successful exchange");
    }

    @Test void hourlyLine() {
        for (int i = 0; i < 3; i++) outcome(Router.Kind.PUBLIC, 200, 4, null);
        outcome(Router.Kind.SESSION, 200, 4, null);
        outcome(Router.Kind.WRITE, 429, 1, null);
        outcome(null, 401, 1, Signatures.Failure.BAD_SIGNATURE);
        outcome(Router.Kind.PUBLIC, 503, 2500, null);
        assertEquals("[BotApi] 1h: 7 calls (public 4 · session 1 · writes 1) · 401s 1 · 429s 1 · 5xx 1 · p95 5000 ms · logins 0", metrics.drainLine());
        assertEquals("[BotApi] 1h: 0 calls (public 0 · session 0 · writes 0) · 401s 0 · 429s 0 · 5xx 0 · p95 - · logins 0", metrics.drainLine(), "reset each hour");
    }

    @Test void moreThanTenSignatureFailuresInAMinuteWarnOnce() {
        for (int i = 0; i < ApiMetrics.UNSIGNED_BURST; i++) outcome(null, 401, 1, Signatures.Failure.MISSING_HEADER);
        assertTrue(warnings.isEmpty(), "ten is not a burst");
        outcome(null, 401, 1, Signatures.Failure.MISSING_HEADER);
        outcome(null, 401, 1, Signatures.Failure.MISSING_HEADER);
        assertEquals(1, warnings.size());
        assertFalse(warnings.getFirst().contains("x-bunny"), "no header values");
        clock.advance(Duration.ofMinutes(1));
        for (int i = 0; i < 11; i++) outcome(null, 401, 1, Signatures.Failure.MISSING_HEADER);
        assertEquals(2, warnings.size(), "a new minute can warn again");
    }
}
