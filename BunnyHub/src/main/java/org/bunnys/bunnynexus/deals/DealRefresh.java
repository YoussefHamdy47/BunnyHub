package org.bunnys.bunnynexus.deals;

import org.bunnys.utils.BunnyLog;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.*;
import java.util.function.Consumer;
import java.util.function.Supplier;

/**
 * One refresh (docs/deals/02-architecture.md): Steam (two search pages, then item details for their games) and GOG
 * (one catalog page), at most five requests. The good deals are saved and published. When one store fails, its deals
 * from the previous refresh are kept (while fresh); when both fail, the previous snapshot stays.
 */
final class DealRefresh {
    static final Duration EVERY = Duration.ofHours(3), FIRST_WITHOUT_SNAPSHOT = Duration.ofSeconds(15);
    static final List<Duration> BACKOFF = List.of(Duration.ofMinutes(30), Duration.ofHours(1), Duration.ofHours(3));

    /** The stores' endpoints; {@link DealFeed} in production. */
    interface Source {
        DealFeed.Fetch steamSearch(String order);
        DealFeed.Fetch steamItems(List<Long> appIds);
        DealFeed.Fetch gog();
        /** The console stores; a source without them (older tests) reads Steam and GOG only. */
        default DealFeed.Fetch xbox(Optional<String> next) { return new DealFeed.Failed("not read", Optional.empty()); }
        default DealFeed.Fetch playstation() { return new DealFeed.Failed("not read", Optional.empty()); }
        default DealFeed.Fetch playstationGame(String productId) { return new DealFeed.Failed("not read", Optional.empty()); }
        default DealFeed.Fetch nintendo() { return new DealFeed.Failed("not read", Optional.empty()); }
        /** Steam players' rating of a game by its title: percent positive and review count. Empty: not on Steam, or unknown. */
        default Optional<SteamScore> steamRating(String title, Optional<String> publisher) { return Optional.empty(); }
        /** Critics' score out of 100 and how many critics, for a Switch game Steam does not have. Empty: unknown, or IGDB not set up. */
        default Optional<CriticScore> criticRating(String title, Optional<String> publisher) { return Optional.empty(); }
        /** False for sources without the console stores, so their absence is not logged as a failure. */
        default boolean consoles() { return false; }
    }

    record SteamScore(int percent, int reviews) {}
    record CriticScore(int score, int critics) {}
    /** A Nintendo game's rating: Steam players' when it is on Steam, otherwise critics'. */
    private record NintendoScore(int value, int reviews, boolean critics) {}

    /** Ratings read from a game's page (PlayStation) or Steam (Nintendo) are kept this long before being read again. */
    static final Duration RATING_KEPT = Duration.ofDays(3);
    /** New game pages and Steam lookups per refresh, so one refresh stays a few requests per store. */
    static final int NEW_RATINGS_PER_REFRESH = 20;
    private record Rated<T>(Optional<T> rating, Instant at) {}
    private final Map<String, Rated<DealConsoleIntake.PlayStationRating>> playstationRatings = new HashMap<>();
    private final Map<String, Rated<NintendoScore>> nintendoRatings = new HashMap<>();

    /** What a refresh writes; {@link DealRepository} in production. */
    interface Store {
        void saveSnapshot(DealSnapshot snapshot);
    }

    private final Source source;
    private final Store store;
    private final Clock clock;
    private final Supplier<DealSnapshot> previous;
    private final Consumer<DealSnapshot> publish;
    private int failures;
    /** The longest Retry-After seen in this refresh. */
    private Optional<Duration> rateLimited = Optional.empty();

    DealRefresh(Source source, Store store, Clock clock, Supplier<DealSnapshot> previous, Consumer<DealSnapshot> publish) {
        this.source = source; this.store = store; this.clock = clock; this.previous = previous; this.publish = publish;
    }

    /** No request on start while the saved snapshot is younger than {@link #EVERY}. */
    static Duration firstDelay(Optional<DealSnapshot> saved, Instant now) {
        if (saved.isEmpty() || saved.get().fetchedAt().equals(Instant.EPOCH)) return FIRST_WITHOUT_SNAPSHOT;
        Duration left = Duration.between(now, saved.get().fetchedAt().plus(EVERY));
        return left.isNegative() ? Duration.ZERO : left;
    }

    /** One refresh; returns the delay until the next one. */
    Duration run() {
        long started = System.nanoTime();
        rateLimited = Optional.empty();
        Instant now = clock.instant();
        var steam = steam();
        var gog = read("GOG", source.gog(), DealIntake::gog);
        Optional<List<Deal>> xbox = Optional.empty(), playstation = Optional.empty(), nintendo = Optional.empty();
        // Console sales run for days and their pages are large (about 1 MB a check), so the consoles are read every
        // CONSOLES_EVERY; in between, their deals from the last read are kept.
        boolean consolesRead = false;
        if (source.consoles() && (lastConsoles == null || !now.isBefore(lastConsoles.plus(CONSOLES_EVERY)))) {
            consolesRead = true;
            xbox = xbox(); playstation = playstation(now); nintendo = nintendo(now);
            if (xbox.isPresent() || playstation.isPresent() || nintendo.isPresent()) lastConsoles = now;
        }
        Map<DealStore, Boolean> read = new EnumMap<>(DealStore.class);
        read.put(DealStore.STEAM, steam.isPresent());
        read.put(DealStore.GOG, gog.isPresent());
        if (consolesRead) {
            read.put(DealStore.XBOX, xbox.isPresent());
            read.put(DealStore.PLAYSTATION, playstation.isPresent());
            read.put(DealStore.NINTENDO, nintendo.isPresent());
        }
        report(read, now);
        if (steam.isEmpty() && gog.isEmpty() && xbox.isEmpty() && playstation.isEmpty() && nintendo.isEmpty()) return failed();
        var before = previous.get();
        List<Deal> rows = new ArrayList<>();
        rows.addAll(orKept(steam, before, DealStore.STEAM, now));
        rows.addAll(orKept(gog, before, DealStore.GOG, now));
        rows.addAll(orKept(xbox, before, DealStore.XBOX, now));
        rows.addAll(orKept(playstation, before, DealStore.PLAYSTATION, now));
        rows.addAll(orKept(nintendo, before, DealStore.NINTENDO, now));
        var snapshot = new DealSnapshot(DealRules.rank(rows), now, rows.size());
        store.saveSnapshot(snapshot);
        publish.accept(snapshot);
        failures = 0;
        // Printed even with action logs off, so a quiet success can be told apart from nothing running.
        StringJoiner stores = new StringJoiner(", ");
        for (DealStore s : DealStore.values())
            stores.add(s.label + (read.containsKey(s) ? (read.get(s) ? " ok" : " failed (kept)") : " not due"));
        BunnyLog.success("[Deals] Refreshed | " + snapshot.deals().size() + " deals (" + rows.size() + " on sale) | " + stores + " | "
                + Duration.ofNanos(System.nanoTime() - started).toMillis() + " ms");
        return rateLimited.filter(wait -> wait.compareTo(EVERY) > 0).orElse(EVERY);
    }

    /**
     * Both Steam search pages, then one details request for the games on them that show a big enough discount
     * (at most 100, in page order). Empty when Steam failed.
     */
    private Optional<List<Deal>> steam() {
        LinkedHashSet<Long> ids = new LinkedHashSet<>();
        boolean searched = false;
        for (String order : DealFeed.STEAM_ORDERS) {
            var page = read("Steam search", source.steamSearch(order), body -> DealIntake.steamSearch(body, 1));
            if (page.isEmpty()) continue;
            searched = true;
            for (long id : page.get()) if (ids.size() < STEAM_GAMES) ids.add(id);
        }
        if (!searched) return Optional.empty();
        if (ids.isEmpty()) return Optional.of(List.of());
        // One details request per 100 games. If one fails, Steam counts as failed and its last deals are kept, so a
        // refresh never shows half of Steam.
        List<Long> all = List.copyOf(ids);
        List<Deal> deals = new ArrayList<>();
        for (int from = 0; from < all.size(); from += DealIntake.MAX_ROWS) {
            var chunk = read("Steam items", source.steamItems(all.subList(from, Math.min(all.size(), from + DealIntake.MAX_ROWS))), DealIntake::steamItems);
            if (chunk.isEmpty()) return Optional.empty();
            deals.addAll(chunk.get());
        }
        return Optional.of(deals);
    }

    /** Games read from Steam per refresh: both search pages (100 each), so up to two details requests. */
    static final int STEAM_GAMES = 2 * DealIntake.MAX_ROWS;

    /** The most popular Xbox console games on sale, {@link DealFeed#XBOX_PAGES} pages. Empty when the first page failed. */
    private Optional<List<Deal>> xbox() {
        List<Deal> deals = new ArrayList<>();
        Optional<String> next = Optional.empty();
        for (int page = 0; page < DealFeed.XBOX_PAGES; page++) {
            var read = read("Xbox", source.xbox(next), DealConsoleIntake::xbox);
            if (read.isEmpty()) return page == 0 ? Optional.empty() : Optional.of(deals);
            deals.addAll(read.get().deals());
            next = read.get().next();
            if (next.isEmpty()) break;
        }
        return Optional.of(deals);
    }

    /**
     * PlayStation's best-selling deals, every one. Each game's store page is read for the star rating and sale end, at
     * most {@link #NEW_RATINGS_PER_REFRESH} new ones per refresh; a page is read again after {@link #RATING_KEPT}.
     */
    private Optional<List<Deal>> playstation(Instant now) {
        var rows = read("PlayStation", source.playstation(), DealConsoleIntake::playstation);
        if (rows.isEmpty()) return Optional.empty();
        playstationRatings.values().removeIf(r -> r.at().plus(RATING_KEPT).isBefore(now));
        List<Deal> deals = new ArrayList<>();
        int fresh = 0;
        for (var row : rows.get()) {
            var known = playstationRatings.get(row.productId());
            if (known == null && fresh++ < NEW_RATINGS_PER_REFRESH) { // The rest wait for the next refresh.
                var page = source.playstationGame(row.productId());
                if (page instanceof DealFeed.Ok ok) { // Otherwise asked again next refresh.
                    known = new Rated<>(DealConsoleIntake.playstationRating(ok.body()), now);
                    playstationRatings.put(row.productId(), known);
                }
            }
            // A game not rated yet (page not read yet, or no stars) is still a deal: it ranks after the rated ones.
            var rating = known == null ? Optional.<DealConsoleIntake.PlayStationRating>empty() : known.rating();
            deals.add(rating.map(row::withRating).orElseGet(row::unrated));
        }
        return Optional.of(deals);
    }

    /**
     * Nintendo's featured deals, rated by Steam players of the same game, or by critics (IGDB) when Steam does not have
     * it. Looked up once per {@link #RATING_KEPT}; a game neither knows is shown unrated.
     */
    private Optional<List<Deal>> nintendo(Instant now) {
        var rows = read("Nintendo", source.nintendo(), DealConsoleIntake::nintendo);
        if (rows.isEmpty()) return Optional.empty();
        nintendoRatings.values().removeIf(r -> r.at().plus(RATING_KEPT).isBefore(now));
        List<Deal> deals = new ArrayList<>();
        int fresh = 0;
        for (var row : rows.get()) {
            var known = nintendoRatings.get(row.nsuid());
            if (known == null && fresh++ < NEW_RATINGS_PER_REFRESH) {
                String title = steamTitle(row.title());
                var score = source.steamRating(title, row.publisher()).map(s -> new NintendoScore(s.percent(), s.reviews(), false))
                        .or(() -> source.criticRating(title, row.publisher()).map(c -> new NintendoScore(c.score(), c.critics(), true)));
                known = new Rated<>(score, now);
                nintendoRatings.put(row.nsuid(), known);
            }
            // Neither Steam nor the critics know it (or not looked up yet): still a deal, ranked after the rated ones.
            var rating = known == null ? Optional.<NintendoScore>empty() : known.rating();
            deals.add(rating.map(r -> r.critics() ? row.withCritics(r.value(), r.reviews()) : row.withRating(r.value(), r.reviews()))
                    .orElseGet(row::unrated));
        }
        return Optional.of(deals);
    }

    /** The eShop's title without its marks and Switch edition suffix, as Steam lists the game. */
    static String steamTitle(String eshop) {
        return eshop.replaceAll("[®™©]", "").replaceAll("(?i)\\s*[–-]\\s*Nintendo Switch(?:™)?\\s*2?\\s*Edition.*$", "")
                .replaceAll("(?i)\\s+for Nintendo Switch$", "").replaceAll("\\s+", " ").strip();
    }

    /**
     * What a store read, or its deals from the previous refresh when it failed. A store that answered with no deals at
     * all while it had some a moment ago counts as failed too: a page that changed shape reads as empty, and an empty
     * store would wipe its part of every board.
     */
    private static List<Deal> orKept(Optional<List<Deal>> read, DealSnapshot before, DealStore store, Instant now) {
        if (read.isPresent() && !read.get().isEmpty()) return read.get();
        var kept = kept(before, store, now);
        if (read.isPresent() && !kept.isEmpty())
            BunnyLog.warning("[Deals] " + store.label + " answered with no deals; its " + kept.size() + " deals from the last refresh are kept");
        return kept;
    }

    /** A store's deals from the previous refresh, while that one is fresh; a sale that has ended is dropped. */
    private static List<Deal> kept(DealSnapshot before, DealStore store, Instant now) {
        return before.stale(now) ? List.of() : before.forStore(Optional.of(store)).stream()
                .filter(d -> d.endsAt().map(now::isBefore).orElse(true)).toList();
    }

    /** How often the console stores are read; Steam and GOG are read every {@link #EVERY}. */
    static final Duration CONSOLES_EVERY = Duration.ofHours(9);
    private Instant lastConsoles;

    private interface Reader<T> { T read(byte[] body) throws DealIntake.Invalid; }

    private <T> Optional<T> read(String what, DealFeed.Fetch fetch, Reader<T> reader) {
        switch (fetch) {
            case DealFeed.Failed failed -> {
                failed.retryAfter().ifPresent(wait -> rateLimited = Optional.of(rateLimited.filter(w -> w.compareTo(wait) > 0).orElse(wait)));
                BunnyLog.warning("[Deals] " + what + " failed: " + failed.reason());
                return Optional.empty();
            }
            case DealFeed.Ok ok -> {
                try { return Optional.of(reader.read(ok.body())); }
                catch (DealIntake.Invalid invalid) {
                    BunnyLog.warning("[Deals] " + what + " unusable: " + invalid.getMessage());
                    return Optional.empty();
                }
            }
        }
    }

    /** Null in tests that don't check health. */
    private org.bunnys.bunnynexus.health.SourceHealth health;

    DealRefresh withHealth(org.bunnys.bunnynexus.health.SourceHealth health) { this.health = health; return this; }

    static String sourceId(DealStore store) { return "deals_" + store.choice; }

    /** Every deal store, 9 h each. */
    static List<org.bunnys.bunnynexus.health.SourceHealth.Source> sources() {
        return Arrays.stream(DealStore.values()).map(s -> new org.bunnys.bunnynexus.health.SourceHealth.Source(sourceId(s), s.label + " deals",
                org.bunnys.bunnynexus.health.SourceHealth.DEALS)).toList();
    }

    /** Each store read in this refresh, worked or not; then the warnings and recovery notes due. Never fails the refresh. */
    private void report(Map<DealStore, Boolean> read, Instant now) {
        if (health == null) return;
        try {
            read.forEach((store, ok) -> {
                if (ok) health.success(sourceId(store), now, now);
                else health.failure(sourceId(store), "the store's page could not be read", now);
            });
            health.check(now);
        } catch (RuntimeException failure) {
            BunnyLog.warning("[Deals] Health not saved | " + org.bunnys.utils.FailureDiagnostics.describe(failure));
        }
    }

    private Duration failed() {
        failures++;
        Duration next = rateLimited.map(wait -> wait.compareTo(EVERY) > 0 ? wait : EVERY)
                .orElse(BACKOFF.get(Math.min(failures, BACKOFF.size()) - 1));
        BunnyLog.warning("[Deals] Refresh failed for every store; next try in " + human(next));
        return next;
    }

    private static String human(Duration duration) {
        return duration.toMinutes() >= 60 && duration.toMinutesPart() == 0 ? duration.toHours() + "h" : duration.toMinutes() + " min";
    }
}
