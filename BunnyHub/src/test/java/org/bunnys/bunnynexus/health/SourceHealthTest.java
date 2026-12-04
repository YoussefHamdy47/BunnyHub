package org.bunnys.bunnynexus.health;

import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.time.Instant;
import java.util.*;

import static org.junit.jupiter.api.Assertions.*;

class SourceHealthTest {
    static final Instant T0 = Instant.parse("2026-12-05T00:00:00Z");

    /** Rows kept in memory; survives a "restart" by being handed to a new SourceHealth. */
    static final class Memory implements SourceHealth.Store {
        final Map<String, SourceHealth.Row> rows = new HashMap<>();
        boolean broken;
        @Override public Optional<SourceHealth.Row> find(String id) { return Optional.ofNullable(rows.get(id)); }
        @Override public void save(SourceHealth.Row row) {
            if (broken) throw new IllegalStateException("database down");
            rows.put(row.id(), row);
        }
    }

    static final List<SourceHealth.Source> SOURCES = List.of(new SourceHealth.Source("ps_plus", "PS Plus", SourceHealth.CONSOLE),
            new SourceHealth.Source("deals_xbox", "Xbox deals", SourceHealth.DEALS),
            new SourceHealth.Source("free_play_days", "Free Play Days posts", SourceHealth.FREE_PLAY_POSTS));

    @Test void warnsOnceThenRecoversOnce() {
        var store = new Memory();
        List<String> sent = new ArrayList<>();
        var health = new SourceHealth(SOURCES, store, sent::add);
        health.success("ps_plus", T0, T0);
        for (int h = 3; h <= 11; h += 3) { health.failure("ps_plus", "HTTP 503", T0.plus(Duration.ofHours(h))); health.check(T0.plus(Duration.ofHours(h))); }
        assertTrue(sent.isEmpty(), "under 12 h: nothing");
        for (int h = 12; h <= 30; h += 3) { health.failure("ps_plus", "HTTP 503", T0.plus(Duration.ofHours(h))); health.check(T0.plus(Duration.ofHours(h))); }
        assertEquals(1, sent.size(), "one warning, never repeated");
        assertTrue(sent.getFirst().contains("PS Plus") && sent.getFirst().contains("HTTP 503"));
        health.success("ps_plus", T0.plus(Duration.ofHours(33)), T0.plus(Duration.ofHours(33)));
        health.check(T0.plus(Duration.ofHours(33)));
        health.success("ps_plus", T0.plus(Duration.ofHours(36)), T0.plus(Duration.ofHours(36)));
        health.check(T0.plus(Duration.ofHours(36)));
        assertEquals(2, sent.size(), "one recovery note");
        assertTrue(sent.get(1).startsWith("Source recovered: PS Plus"));
    }

    @Test void aRestartNeverRepeatsAWarning() {
        var store = new Memory();
        List<String> sent = new ArrayList<>();
        var before = new SourceHealth(SOURCES, store, sent::add);
        before.failure("deals_xbox", "timeout", T0);
        before.check(T0.plus(Duration.ofHours(9)));
        assertEquals(1, sent.size());
        // The bot restarts: a new checker on the same stored rows.
        var after = new SourceHealth(SOURCES, store, sent::add);
        after.failure("deals_xbox", "timeout", T0.plus(Duration.ofHours(10)));
        after.check(T0.plus(Duration.ofHours(10)));
        after.check(T0.plus(Duration.ofHours(20)));
        assertEquals(1, sent.size());
        // And a recovery after the restart is still sent once.
        after.success("deals_xbox", T0.plus(Duration.ofHours(21)), T0.plus(Duration.ofHours(21)));
        after.check(T0.plus(Duration.ofHours(21)));
        new SourceHealth(SOURCES, store, sent::add).check(T0.plus(Duration.ofHours(22)));
        assertEquals(2, sent.size());
    }

    @Test void nothingIsSentWhenTheStateCannotBeSaved() {
        var store = new Memory();
        List<String> sent = new ArrayList<>();
        var health = new SourceHealth(SOURCES, store, sent::add);
        health.failure("ps_plus", "x", T0);
        store.broken = true;
        assertThrows(IllegalStateException.class, () -> health.check(T0.plus(Duration.ofHours(13))));
        assertTrue(sent.isEmpty());
    }

    @Test void aFailedNoticeIsNotRetried() {
        var store = new Memory();
        int[] tries = {0};
        var health = new SourceHealth(SOURCES, store, text -> { tries[0]++; throw new IllegalStateException("DMs closed"); });
        health.failure("ps_plus", "x", T0);
        health.check(T0.plus(Duration.ofHours(12)));
        health.check(T0.plus(Duration.ofHours(15)));
        assertEquals(1, tries[0]);
    }

    @Test void freePlayDaysWarnsAfter15DaysWithoutAPost() {
        var store = new Memory();
        List<String> sent = new ArrayList<>();
        var health = new SourceHealth(SOURCES, store, sent::add);
        // A content source: its success time is the newest post, not the read.
        health.success("free_play_days", T0, T0);
        health.success("free_play_days", T0, T0.plus(Duration.ofDays(14)));
        health.check(T0.plus(Duration.ofDays(14)));
        assertTrue(sent.isEmpty());
        health.check(T0.plus(Duration.ofDays(15)));
        assertEquals(1, sent.size());
        assertTrue(sent.getFirst().contains("15 days"));
    }

    @Test void anOlderSuccessNeverMovesTheLastSuccessBack() {
        var store = new Memory();
        var health = new SourceHealth(SOURCES, store, t -> {});
        health.success("free_play_days", T0.plus(Duration.ofDays(2)), T0.plus(Duration.ofDays(2)));
        health.success("free_play_days", T0, T0.plus(Duration.ofDays(3)));
        assertEquals(Map.of("free_play_days", T0.plus(Duration.ofDays(2))), health.lastSuccesses());
    }

    @Test void aNeverWorkingSourceIsMeasuredFromItsFirstReport() {
        var store = new Memory();
        List<String> sent = new ArrayList<>();
        var health = new SourceHealth(SOURCES, store, sent::add);
        health.failure("deals_xbox", "x", T0);
        health.check(T0.plus(Duration.ofHours(8)));
        assertTrue(sent.isEmpty());
        health.check(T0.plus(Duration.ofHours(9)));
        assertEquals(1, sent.size());
        assertTrue(sent.getFirst().contains("No success since"));
    }

    @Test void problemsCannotPingOrFormat() {
        var store = new Memory();
        List<String> sent = new ArrayList<>();
        var health = new SourceHealth(SOURCES, store, sent::add);
        health.failure("ps_plus", "@everyone <@1> **bold**", T0);
        health.check(T0.plus(Duration.ofHours(12)));
        assertFalse(sent.getFirst().contains("@") || sent.getFirst().contains("*") || sent.getFirst().contains("<@"));
    }
}
