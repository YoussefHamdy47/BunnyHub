package org.bunnys.bunnynexus.botapi;

import org.bunnys.bunnynexus.deals.DealSnapshot;
import org.bunnys.bunnynexus.deals.DealStore;
import org.bunnys.bunnynexus.deals.DealSystem;
import org.bunnys.bunnynexus.details.GameDetails;
import org.bunnys.bunnynexus.details.GameDetailsSystem;
import org.bunnys.bunnynexus.freebies.FreebieSystem;
import org.bunnys.bunnynexus.updates.MonthTotals;
import org.bunnys.utils.BunnyLog;
import org.bunnys.utils.FailureDiagnostics;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.locks.ReentrantLock;

/**
 * {@link PublicData} over the running bot (section 6.3). {@code FreebieSystem.liveNow} reads MongoDB, so the mapped list
 * is kept for 60 seconds in a single entry refreshed by one thread at a time: a burst costs one query, and everyone
 * else gets the last good list. When MongoDB is down the last good list stays, with its {@code updatedAt}. Deals are
 * already in memory; the month totals come from the hour-long cache the ads share ({@link MonthTotals}).
 */
final class LivePublicData implements PublicData {
    static final Duration FREE_KEPT = Duration.ofSeconds(60);
    /** Section 6.3: the website's page of free games, larger than a Discord message's. */
    static final int FREE_LIMIT = 200;

    private record Loaded(List<PublicFreebie> games, Instant at) {}

    private final DiscordView discord;
    /** Empty when game details are not running. */
    private final Optional<GameDetailsSystem> details;
    private final Clock clock;
    private final ReentrantLock refreshing = new ReentrantLock();
    private volatile Loaded free = new Loaded(List.of(), null);
    private volatile Instant lastAttempt = Instant.EPOCH;

    LivePublicData(DiscordView discord, Optional<GameDetailsSystem> details, Clock clock) {
        this.discord = discord; this.details = details; this.clock = clock;
    }

    private PublicMapping.Refs refs() { return details.<PublicMapping.Refs>map(d -> d::ref).orElse(PublicMapping.NO_DETAILS); }

    @Override public Optional<GameDetails> details(String detailsId) { return details.flatMap(d -> d.find(detailsId)); }

    @Override public List<PublicFreebie> free() {
        Instant now = clock.instant();
        if (lastAttempt.plus(FREE_KEPT).isAfter(now) || !refreshing.tryLock()) return free.games();
        try {
            if (lastAttempt.plus(FREE_KEPT).isAfter(now)) return free.games();
            lastAttempt = now;
            var system = FreebieSystem.current();
            if (system.isEmpty()) return free.games();
            free = new Loaded(PublicMapping.freebies(system.get().liveNow(Optional.empty(), FREE_LIMIT), now, refs()), now);
        } catch (RuntimeException failure) {
            BunnyLog.warning("[BotApi] Free games could not be read; answering with the last good list | " + FailureDiagnostics.describe(failure));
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
        return snapshot().map(s -> PublicMapping.deals(s.forStore(store), refs())).orElse(List.of());
    }

    @Override public Optional<Instant> dealsUpdatedAt() { return snapshot().map(DealSnapshot::fetchedAt); }

    @Override public Stats stats() {
        MonthTotals.Total month;
        try {
            month = MonthTotals.get(clock.instant());
        } catch (RuntimeException failure) {
            month = MonthTotals.Total.NONE;
        }
        return new Stats(discord.serverCount(), month.games(), month.worth());
    }
}
