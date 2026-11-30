package org.bunnys.bunnynexus.web;

import net.dv8tion.jda.api.JDA;
import org.bunnys.bunnynexus.deals.DealSnapshot;
import org.bunnys.bunnynexus.deals.DealStore;
import org.bunnys.bunnynexus.deals.DealSystem;
import org.bunnys.bunnynexus.freebies.FreebieInvite;
import org.bunnys.bunnynexus.freebies.FreebieSystem;
import org.bunnys.bunnynexus.updates.MonthTotals;
import org.bunnys.handler.BunnyHub;
import org.bunnys.utils.BunnyLog;
import org.bunnys.utils.FailureDiagnostics;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.locks.ReentrantLock;

/**
 * {@link SiteData} over the running bot (section 6.1). Free games come from MongoDB, so the mapped list is kept for
 * 60 seconds and refreshed by one thread at a time: a burst of visitors costs one query, and everyone else gets the
 * last good list. Deals are already in memory. When the systems are down the last good list stays.
 */
final class LiveSiteData implements SiteData {
    static final Duration FREE_KEPT = Duration.ofSeconds(60);
    /** Section 6.1: the website's page of free games, larger than a Discord message's. */
    static final int FREE_LIMIT = 200;

    private record Loaded(List<PublicFreebie> games, Instant at, long version) {}

    private final BunnyHub client;
    private final Clock clock;
    private final ReentrantLock refreshing = new ReentrantLock();
    private volatile Loaded free = new Loaded(List.of(), null, 0);
    private volatile Instant lastAttempt = Instant.EPOCH;

    LiveSiteData(BunnyHub client, Clock clock) { this.client = client; this.clock = clock; }

    @Override public Instant now() { return clock.instant(); }

    @Override public List<PublicFreebie> free() {
        Instant now = clock.instant();
        if (lastAttempt.plus(FREE_KEPT).isAfter(now) || !refreshing.tryLock()) return free.games();
        try {
            if (lastAttempt.plus(FREE_KEPT).isAfter(now)) return free.games();
            lastAttempt = now;
            var system = FreebieSystem.current();
            if (system.isEmpty()) return free.games();
            List<PublicFreebie> games = SiteMapping.freebies(system.get().liveNow(Optional.empty(), FREE_LIMIT), now);
            Loaded previous = free;
            free = new Loaded(games, now, games.equals(previous.games()) ? previous.version() : previous.version() + 1);
        } catch (RuntimeException failure) {
            BunnyLog.warning("[Web] Free games could not be read; showing the last good list | " + FailureDiagnostics.describe(failure));
        } finally {
            refreshing.unlock();
        }
        return free.games();
    }

    @Override public Optional<Instant> freeUpdatedAt() { return Optional.ofNullable(free.at()); }

    private Optional<DealSnapshot> snapshot() {
        Instant now = clock.instant();
        return DealSystem.current().map(DealSystem::snapshot).filter(s -> !s.stale(now));
    }

    @Override public List<PublicDeal> deals(Optional<DealStore> store) {
        return snapshot().map(s -> SiteMapping.deals(s).stream().filter(d -> store.isEmpty() || d.store() == store.get()).toList())
                .orElse(List.of());
    }

    @Override public Optional<Instant> dealsUpdatedAt() { return snapshot().map(DealSnapshot::fetchedAt); }

    @Override public Stats stats() {
        JDA jda = client.getJDA();
        int servers = jda == null ? 0 : (int) jda.getGuildCache().size();
        MonthTotals.Total month;
        try {
            month = MonthTotals.get(clock.instant());
        } catch (RuntimeException failure) {
            month = MonthTotals.Total.NONE;
        }
        return new Stats(servers, month.games(), month.worth());
    }

    @Override public Optional<String> inviteUrl() { return FreebieInvite.url(); }

    @Override public long version() {
        free();
        Stats stats = stats();
        long deals = snapshot().map(s -> s.fetchedAt().toEpochMilli() * 31 + s.deals().size()).orElse(0L);
        long minute = clock.instant().getEpochSecond() / 60;
        long v = free.version();
        v = v * 1_000_003 + deals;
        v = v * 1_000_003 + stats.hashCode();
        v = v * 1_000_003 + inviteUrl().map(String::hashCode).orElse(0);
        return v * 1_000_003 + minute;
    }
}
