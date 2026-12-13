package org.bunnys.bunnynexus.botapi;

import org.bunnys.bunnynexus.consoles.ConsoleCurrent;
import org.bunnys.bunnynexus.consoles.ConsoleNewsSystem;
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

    /** Empty when console game pages are not running. */
    private final Optional<org.bunnys.bunnynexus.consolegames.ConsoleGamesSystem> consoleGames;

    LivePublicData(DiscordView discord, Optional<GameDetailsSystem> details, Clock clock) { this(discord, details, Optional.empty(), clock); }

    LivePublicData(DiscordView discord, Optional<GameDetailsSystem> details, Optional<org.bunnys.bunnynexus.consolegames.ConsoleGamesSystem> consoleGames,
                   Clock clock) {
        this.discord = discord; this.details = details; this.consoleGames = consoleGames; this.clock = clock;
    }

    @Override public Optional<String> consoleGameId(String key) { return consoleGames.flatMap(s -> s.publicId(key)); }

    @Override public Optional<String> psPlusGameId(String name) { return consoleGames.flatMap(s -> s.psPlusPublicId(name)); }

    private record ConsoleKept(Optional<org.bunnys.bunnynexus.consolegames.ConsoleGameStore.Game> game, Instant at) {}
    private final java.util.Map<String, ConsoleKept> consolePages = new java.util.LinkedHashMap<>(64, 0.75f, true) {
        @Override protected boolean removeEldestEntry(java.util.Map.Entry<String, ConsoleKept> eldest) { return size() > PAGES_KEPT; }
    };

    /** Kept a minute like {@link #freePage}, "not found" included; a read failure is thrown, never kept. */
    @Override public Optional<org.bunnys.bunnynexus.consolegames.ConsoleGameStore.Game> consoleGame(String publicId) {
        Instant now = clock.instant();
        synchronized (consolePages) {
            ConsoleKept kept = consolePages.get(publicId);
            if (kept != null && kept.at().plus(FREE_KEPT).isAfter(now)) return kept.game();
        }
        if (consoleGames.isEmpty()) throw new IllegalStateException("Console game pages have not started yet.");
        var game = consoleGames.get().page(publicId);
        synchronized (consolePages) { consolePages.put(publicId, new ConsoleKept(game, now)); }
        return game;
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
            // Not started yet: ask again in 5 s rather than answering "loading" for the whole minute.
            if (system.isEmpty()) { lastAttempt = now.minus(FREE_KEPT).plusSeconds(5); return free.games(); }
            free = new Loaded(PublicMapping.offers(system.get().livePublic(FREE_LIMIT), now, refs()), now);
        } catch (RuntimeException failure) {
            BunnyLog.warning("[BotApi] Free games could not be read; answering with the last good list | " + FailureDiagnostics.describe(failure));
        } finally {
            refreshing.unlock();
        }
        return free.games();
    }

    @Override public Optional<Instant> freeUpdatedAt() { return Optional.ofNullable(free.at()); }

    /** Game pages, "not found" included, kept as long as the list: one read per page a minute however often it is asked for. */
    static final int PAGES_KEPT = 500;
    private record Page(Optional<FreePage> page, Instant at) {}
    private final java.util.Map<String, Page> pages = new java.util.LinkedHashMap<>(64, 0.75f, true) {
        @Override protected boolean removeEldestEntry(java.util.Map.Entry<String, Page> eldest) { return size() > PAGES_KEPT; }
    };

    @Override public Optional<FreePage> freePage(String publicId) {
        Instant now = clock.instant();
        synchronized (pages) {
            Page kept = pages.get(publicId);
            if (kept != null && kept.at().plus(FREE_KEPT).isAfter(now)) return kept.page();
        }
        var system = FreebieSystem.current();
        if (system.isEmpty()) throw new IllegalStateException("Free games have not started yet.");
        // A read failure is thrown, never kept as "not found".
        Optional<FreePage> page = system.get().publicPage(publicId).flatMap(p -> PublicMapping.page(p, now, refs(), StoreLinks.shared()));
        synchronized (pages) { pages.put(publicId, new Page(page, now)); }
        return page;
    }

    private Optional<DealSnapshot> snapshot() {
        Instant now = clock.instant();
        return DealSystem.current().map(DealSystem::snapshot).filter(s -> !s.stale(now));
    }

    @Override public List<PublicDeal> deals(Optional<DealStore> store) {
        return snapshot().map(s -> PublicMapping.deals(s.forStore(store), refs())).orElse(List.of());
    }

    @Override public Optional<Instant> dealsUpdatedAt() { return snapshot().map(DealSnapshot::fetchedAt); }

    private record Members(long count, Instant at) {}
    /** Counting every server's members walks the whole guild cache. */
    static final Duration MEMBERS_KEPT = Duration.ofMinutes(5);
    private volatile Members members;

    private long members() {
        Instant now = clock.instant();
        Members kept = members;
        if (kept == null || kept.at().plus(MEMBERS_KEPT).isBefore(now)) members = kept = new Members(discord.memberCount(), now);
        return kept.count();
    }

    private record Console(ConsoleCurrent current, org.bunnys.bunnynexus.consoles.ConsolePage page, Instant at) {}
    /** PS Plus and Game Pass change every few hours at most. */
    static final Duration CONSOLE_KEPT = Duration.ofMinutes(5);
    private final ReentrantLock refreshingConsole = new ReentrantLock();
    private volatile Console console;
    private volatile Instant consoleAttempt = Instant.EPOCH;

    @Override public Optional<ConsoleCurrent> console() {
        Instant now = clock.instant();
        // Nothing read yet: try again after 5 s rather than after the whole 5 minutes.
        Duration wait = console == null ? Duration.ofSeconds(5) : CONSOLE_KEPT;
        if (!consoleAttempt.plus(wait).isAfter(now) && refreshingConsole.tryLock()) {
            try {
                consoleAttempt = now;
                ConsoleNewsSystem.current(now).ifPresent(c -> console = new Console(c,
                        ConsoleNewsSystem.page(now).orElse(org.bunnys.bunnynexus.consoles.ConsolePage.EMPTY), now));
            } catch (RuntimeException failure) {
                BunnyLog.warning("[BotApi] Console news could not be read; answering with the last good list | " + FailureDiagnostics.describe(failure));
            } finally {
                refreshingConsole.unlock();
            }
        }
        return Optional.ofNullable(console).map(Console::current);
    }

    @Override public Optional<org.bunnys.bunnynexus.consoles.ConsolePage> consolePage() {
        console();
        return Optional.ofNullable(console).map(Console::page);
    }

    @Override public Optional<Instant> consoleUpdatedAt() { return Optional.ofNullable(console).map(Console::at); }

    @Override public List<org.bunnys.bunnynexus.nintendo.SwitchNewsStore.Item> switchNews() {
        return org.bunnys.bunnynexus.nintendo.SwitchNewsSystem.current(Instant.now());
    }

    @Override public Stats stats() {
        MonthTotals.Total month;
        try {
            month = MonthTotals.get(clock.instant());
        } catch (RuntimeException failure) {
            month = MonthTotals.Total.NONE;
        }
        return new Stats(discord.serverCount(), members(), month.games(), month.worth());
    }
}
