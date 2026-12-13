package org.bunnys.bunnynexus.consoles;

import net.dv8tion.jda.api.utils.messages.MessageCreateData;
import org.bunnys.bunnynexus.freebies.FreebieStore;
import org.bunnys.bunnynexus.freebies.FreebieSubscriptions.Subscription;
import org.bunnys.utils.BunnyLog;
import org.bunnys.utils.FailureDiagnostics;

import java.io.IOException;
import java.time.Duration;
import java.time.Instant;
import java.util.*;
import java.util.function.BooleanSupplier;
import java.util.function.Function;

/**
 * Finds new console news and posts it to the channels whose Console section has the matching choice ticked, pinging
 * that setting's role:
 * <ul>
 *   <li>PS Plus monthly games and Game Catalog: each new PlayStation Blog post, once, if under a week old.</li>
 *   <li>Game Pass: the first check only records what the lists hold; after that, games new on a list wait and go out
 *       together, at most one post a day. Free Play Days weekends go to the same channels, once each.</li>
 *   <li>Console in-game items: like Game Pass, the first check records what is listed and new items go out at most
 *       once a day.</li>
 * </ul>
 * Each post reaches each channel at most once, and is offered for {@link #OPEN} (so a channel that turns it on
 * meanwhile still gets it). Not thread-safe: one thread runs it.
 */
final class ConsoleNews {
    static final Duration RECENT = Duration.ofDays(7), DAILY = Duration.ofHours(20), OPEN = Duration.ofDays(3),
            WEEKEND_MAX_AGE = Duration.ofDays(3), FORGET = Duration.ofDays(60),
            KEEP = Duration.ofDays(90);
    static final int TRIES = 3, SEEN_KEPT = 200;

    /** The feeds. Empty: unchanged since the last committed read. */
    interface Source {
        Optional<List<PsPlusPost>> psPlus() throws IOException;
        List<String> shelf(GamePass.Shelf shelf) throws IOException;
        List<GamePass.Game> games(List<String> ids) throws IOException;
        Optional<List<FreeWeekend>> freeWeekends() throws IOException;
        Optional<List<ConsoleItem>> items() throws IOException;
        /** Xbox Wire's Free Play Days posts; empty when unchanged since the last committed read. */
        default Optional<List<XboxWire.Week>> xboxWireFreePlay() throws IOException { return Optional.empty(); }
        /** Game Pass leaving and arrival dates from Xbox Wire; empty when unchanged. */
        default Optional<XboxWire.Dates> xboxWireGamePass() throws IOException { return Optional.empty(); }
        /** The Steam players' rating of the one Steam game with exactly this title, if any. */
        default Optional<org.bunnys.bunnynexus.ratings.GameRating> steamRating(String title) { return Optional.empty(); }
        /** What was read is stored: unchanged feeds may be skipped from now on. */
        default void committed() {}
        /** Storing failed: read everything again next time. */
        default void rolledBack() {}
    }

    /**
     * What has been seen. {@code seen}: per Game Pass list, each game's last sighting; {@code pending}: games new on a
     * list, not posted yet; {@code seeded}: the lists were read once. The {@code items} fields work the same way.
     */
    record State(List<String> psSeen, Map<GamePass.Shelf, Map<String, Instant>> seen, Map<GamePass.Shelf, List<String>> pending,
                 Optional<Instant> lastGamePassPost, boolean seeded, boolean migrated, List<String> weekendsSeen,
                 Map<String, Instant> itemsSeen, List<String> itemsPending, Optional<Instant> lastItemsPost, boolean itemsSeeded) {
        static final State EMPTY = new State(List.of(), Map.of(), Map.of(), Optional.empty(), false, false, List.of(), Map.of(),
                List.of(), Optional.empty(), false);

        State withPsSeen(List<String> ids) {
            return new State(ids, seen, pending, lastGamePassPost, seeded, migrated, weekendsSeen, itemsSeen, itemsPending, lastItemsPost, itemsSeeded);
        }
        State withGamePass(Map<GamePass.Shelf, Map<String, Instant>> seen, Map<GamePass.Shelf, List<String>> pending, Optional<Instant> last) {
            return new State(psSeen, seen, pending, last, true, migrated, weekendsSeen, itemsSeen, itemsPending, lastItemsPost, itemsSeeded);
        }
        State withMigrated() {
            return new State(psSeen, seen, pending, lastGamePassPost, seeded, true, weekendsSeen, itemsSeen, itemsPending, lastItemsPost, itemsSeeded);
        }
        State withWeekendsSeen(List<String> ids) {
            return new State(psSeen, seen, pending, lastGamePassPost, seeded, migrated, ids, itemsSeen, itemsPending, lastItemsPost, itemsSeeded);
        }
        State withItems(Map<String, Instant> seen, List<String> pending, Optional<Instant> last) {
            return new State(psSeen, this.seen, this.pending, lastGamePassPost, this.seeded, migrated, weekendsSeen, seen, pending, last, true);
        }
    }

    /**
     * One post: exactly one of {@code psPlus}, {@code gamePass} (non-empty), {@code weekend} or {@code items}
     * (non-empty). {@code delivered}: channels it was sent to (or is being sent to); {@code failures}: failed tries per
     * channel.
     */
    record Post(String id, FreebieStore store, Instant createdAt, Optional<PsPlusPost> psPlus,
                Map<GamePass.Shelf, List<GamePass.Game>> gamePass, Optional<FreeWeekend> weekend, List<ConsoleItem> items,
                Set<String> delivered, Map<String, Integer> failures, Map<String, java.time.LocalDate> leavingOn) {
        Post(String id, FreebieStore store, Instant createdAt, Optional<PsPlusPost> psPlus,
             Map<GamePass.Shelf, List<GamePass.Game>> gamePass, Optional<FreeWeekend> weekend, List<ConsoleItem> items,
             Set<String> delivered, Map<String, Integer> failures) {
            this(id, store, createdAt, psPlus, gamePass, weekend, items, delivered, failures, Map.of());
        }

        /** One wave of games leaving Game Pass, with the day Xbox gave for each (by game id) where known. */
        static Post leaving(String id, Instant at, List<GamePass.Game> games, Map<String, java.time.LocalDate> leavingOn) {
            return new Post(id, FreebieStore.GAME_PASS_LEAVING, at, Optional.empty(), Map.of(GamePass.Shelf.LEAVING, games), Optional.empty(),
                    List.of(), Set.of(), Map.of(), Map.copyOf(leavingOn));
        }
        static Post of(String id, FreebieStore store, Instant at, PsPlusPost ps) {
            return new Post(id, store, at, Optional.of(ps), Map.of(), Optional.empty(), List.of(), Set.of(), Map.of());
        }
        static Post of(String id, FreebieStore store, Instant at, Map<GamePass.Shelf, List<GamePass.Game>> games) {
            return new Post(id, store, at, Optional.empty(), games, Optional.empty(), List.of(), Set.of(), Map.of());
        }
        static Post of(String id, FreebieStore store, Instant at, FreeWeekend weekend) {
            return new Post(id, store, at, Optional.empty(), Map.of(), Optional.of(weekend), List.of(), Set.of(), Map.of());
        }
        static Post of(String id, FreebieStore store, Instant at, List<ConsoleItem> items) {
            return new Post(id, store, at, Optional.empty(), Map.of(), Optional.empty(), items, Set.of(), Map.of());
        }
        Post with(Set<String> delivered, Map<String, Integer> failures) {
            return new Post(id, store, createdAt, psPlus, gamePass, weekend, items, delivered, failures, leavingOn);
        }
        MessageCreateData message(Optional<String> role) { return card(role).message(); }

        org.bunnys.handler.cards.Card card(Optional<String> role) {
            if (psPlus.isPresent()) return ConsoleNewsCards.psPlusCard(psPlus.get(), role);
            if (weekend.isPresent()) return ConsoleNewsCards.freeWeekendCard(weekend.get(), role);
            if (!items.isEmpty()) return ConsoleNewsCards.itemsCard(items, role, store == FreebieStore.CONSOLE_ITEMS ? Optional.empty() : Optional.of(store));
            if (store == FreebieStore.GAME_PASS_LEAVING)
                return ConsoleNewsCards.leavingCard(gamePass.getOrDefault(GamePass.Shelf.LEAVING, List.of()), leavingOn, role);
            return ConsoleNewsCards.gamePassCard(gamePass, role);
        }

        /** A Game Pass update without its Leaving list, for a channel that gets the Leaving waves on their own; empty if nothing is left. */
        Optional<Post> withoutLeaving() {
            if (store != FreebieStore.GAME_PASS || !gamePass.containsKey(GamePass.Shelf.LEAVING)) return Optional.of(this);
            Map<GamePass.Shelf, List<GamePass.Game>> rest = new EnumMap<>(GamePass.Shelf.class);
            gamePass.forEach((shelf, games) -> { if (shelf != GamePass.Shelf.LEAVING) rest.put(shelf, games); });
            return rest.isEmpty() ? Optional.empty()
                    : Optional.of(new Post(id, store, createdAt, psPlus, rest, weekend, items, delivered, failures, leavingOn));
        }
    }

    interface Store {
        State state();
        void save(State state);
        /** Inserts the post unless one with its ID exists. */
        void create(Post post);
        List<Post> open();
        /** Marks the channel as delivered unless it already is; true when this call claimed it. */
        boolean claim(String postId, String channelId);
        /** The send failed: the channel is unclaimed and its failure counted. */
        void failed(String postId, String channelId);
        void close(String postId);
        /** Deletes closed posts created before {@code before}: they only record who got them. */
        default void forget(Instant before) {}
        /** PS Plus and Game Pass posts created since {@code since}, open or closed, oldest first (the catch-up's candidates). */
        default List<Post> recent(Instant since) { return List.of(); }
        /** One post, open or closed; empty when it is gone. */
        default Optional<Post> find(String id) { return Optional.empty(); }
        /** What the Console page shows that the posts don't hold (contract v8). */
        default PageData page() { return PageData.EMPTY; }
        default void savePage(PageData page) {}
    }

    interface Discord {
        boolean ready();
        /** @return an error to log, or empty when sent */
        Optional<String> send(String guildId, String channelId, MessageCreateData message);
    }

    private final Source source;
    private final Store store;
    private final Discord discord;

    /** Queues news DMs for people who ticked an extra alert ({@code freebies.FreebieDmNews}); nothing in tests. */
    interface Dms {
        void extra(org.bunnys.bunnynexus.freebies.FreebieDmNews.Extra extra, String key, String postId, Instant until, Instant now);
        Dms NONE = (extra, key, postId, until, now) -> {};
    }

    private Dms dms = Dms.NONE;
    ConsoleNews withDms(Dms dms) { this.dms = dms; return this; }
    private final Function<FreebieStore, Iterable<Subscription>> audience;
    private final BooleanSupplier paused;
    /** Null in tests that don't check health. */
    private org.bunnys.bunnynexus.health.SourceHealth health;
    /** The page data while a run is in progress. */
    private PageData page = PageData.EMPTY;
    /** What each source did in this run, for the one success line. */
    private final Map<String, String> status = new LinkedHashMap<>();

    /** Source IDs for {@link org.bunnys.bunnynexus.health.SourceHealth}. */
    static final String PS_PLUS = "ps_plus", XBOX_WIRE = "xbox_wire", PURE_XBOX = "pure_xbox", FREE_PLAY = "free_play_days",
            ITEMS = "gamerpower_console";
    static String shelfSource(GamePass.Shelf shelf) { return "game_pass_" + shelf.id; }

    /** Every console source and its limit (12 h; Free Play Days: 15 days without a post). */
    static List<org.bunnys.bunnynexus.health.SourceHealth.Source> sources() {
        var c = org.bunnys.bunnynexus.health.SourceHealth.CONSOLE;
        List<org.bunnys.bunnynexus.health.SourceHealth.Source> all = new ArrayList<>(List.of(
                new org.bunnys.bunnynexus.health.SourceHealth.Source(PS_PLUS, "PS Plus (PlayStation Blog)", c)));
        for (GamePass.Shelf shelf : GamePass.Shelf.values())
            all.add(new org.bunnys.bunnynexus.health.SourceHealth.Source(shelfSource(shelf), "Game Pass " + shelf.id + " list", c));
        all.add(new org.bunnys.bunnynexus.health.SourceHealth.Source(XBOX_WIRE, "Xbox Wire feeds", c));
        all.add(new org.bunnys.bunnynexus.health.SourceHealth.Source(PURE_XBOX, "Pure Xbox feed", c));
        all.add(new org.bunnys.bunnynexus.health.SourceHealth.Source(FREE_PLAY, "Free Play Days posts",
                org.bunnys.bunnynexus.health.SourceHealth.FREE_PLAY_POSTS));
        all.add(new org.bunnys.bunnynexus.health.SourceHealth.Source(ITEMS, "GamerPower console items", c));
        return all;
    }

    ConsoleNews withHealth(org.bunnys.bunnynexus.health.SourceHealth health) { this.health = health; return this; }

    /**
     * What the Console page needs beyond the posts: Xbox Wire's and Pure Xbox's Free Play Days weeks, Xbox Wire's Game
     * Pass dates, the three Game Pass lists as they are now (console games only), when the bot first saw each game on
     * the Added list, the console items listed now, and the PlayStation Blog's newest PS Plus post of each kind (from
     * the feed, whether or not it was posted to Discord).
     */
    record PageData(List<XboxWire.Week> wire, List<FreeWeekend> pure, XboxWire.Dates dates,
                    Map<GamePass.Shelf, List<GamePass.Game>> shelves, Map<String, Instant> addedAt, List<ConsoleItem> items, List<PsPlusPost> ps) {
        static final PageData EMPTY = new PageData(List.of(), List.of(), XboxWire.Dates.NONE, Map.of(), Map.of(), List.of(), List.of());

        PageData(List<XboxWire.Week> wire, List<FreeWeekend> pure, XboxWire.Dates dates,
                 Map<GamePass.Shelf, List<GamePass.Game>> shelves, Map<String, Instant> addedAt, List<ConsoleItem> items) {
            this(wire, pure, dates, shelves, addedAt, items, List.of());
        }

        static final int WEEKS_KEPT = 6;

        PageData {
            wire = List.copyOf(wire); pure = List.copyOf(pure); shelves = Map.copyOf(shelves); addedAt = Map.copyOf(addedAt); items = List.copyOf(items);
            ps = List.copyOf(ps);
        }
        PageData withWire(List<XboxWire.Week> w) { return new PageData(w.stream().limit(WEEKS_KEPT).toList(), pure, dates, shelves, addedAt, items, ps); }
        PageData withPure(List<FreeWeekend> p) { return new PageData(wire, p.stream().limit(WEEKS_KEPT).toList(), dates, shelves, addedAt, items, ps); }
        PageData withDates(XboxWire.Dates d) { return new PageData(wire, pure, d, shelves, addedAt, items, ps); }
        PageData withShelves(Map<GamePass.Shelf, List<GamePass.Game>> s, Map<String, Instant> a) { return new PageData(wire, pure, dates, s, a, items, ps); }
        PageData withItems(List<ConsoleItem> i) { return new PageData(wire, pure, dates, shelves, addedAt, i, ps); }
        PageData withPs(List<PsPlusPost> p) { return new PageData(wire, pure, dates, shelves, addedAt, items, p); }
        List<FreePlayDays.Week> weeks() { return FreePlayDays.merge(wire, pure); }
    }

    ConsoleNews(Source source, Store store, Discord discord, Function<FreebieStore, Iterable<Subscription>> audience, BooleanSupplier paused) {
        this.source = source; this.store = store; this.discord = discord; this.audience = audience; this.paused = paused;
    }

    private interface Step { State run(State state, Instant now) throws IOException; }

    /** Checks every source (a failure of one leaves the others working), then delivers. */
    void run(Instant now) {
        long started = System.nanoTime();
        status.clear();
        var state = store.state();
        page = store.page();
        state = step("PS Plus", PS_PLUS, this::psPlus, state, now);
        state = step("Game Pass", null, this::gamePass, state, now);
        state = step("Xbox Wire", XBOX_WIRE, this::xboxWire, state, now);
        state = step("Pure Xbox", PURE_XBOX, this::freeWeekends, state, now);
        state = step("In-game items", ITEMS, this::items, state, now);
        var newest = FreePlayDays.newestPost(page.weeks());
        if (newest.isPresent()) healthy(FREE_PLAY, newest.get(), now);
        else unhealthy(FREE_PLAY, "no Free Play Days post read yet", now);
        try { store.save(state); store.savePage(page); }
        catch (RuntimeException failure) { source.rolledBack(); throw failure; }
        source.committed();
        deliver(now);
        store.forget(now.minus(KEEP));
        if (health != null) {
            try { health.check(now); }
            catch (RuntimeException failure) { BunnyLog.warning("[Console] Health check failed | " + FailureDiagnostics.describe(failure)); }
        }
        // Printed even with action logs off, so a quiet success can be told apart from nothing running.
        StringJoiner line = new StringJoiner(", ");
        status.forEach((what, how) -> line.add(what + " " + how));
        BunnyLog.success("[Console] Refreshed | " + line + " | " + Duration.ofNanos(System.nanoTime() - started).toMillis() + " ms");
    }

    /** One source's check; {@code sourceId} null when the step reports its own sources. */
    private State step(String what, String sourceId, Step step, State state, Instant now) {
        try {
            var after = step.run(state, now);
            status.putIfAbsent(what, "ok");
            if (sourceId != null) healthy(sourceId, now, now);
            return after;
        } catch (IOException | RuntimeException failure) {
            BunnyLog.warning("[Console] " + what + " check failed | " + FailureDiagnostics.describe(failure));
            status.put(what, "failed");
            if (sourceId != null) unhealthy(sourceId, FailureDiagnostics.describe(failure), now);
            return state;
        }
    }

    private void healthy(String id, Instant at, Instant now) {
        if (health == null) return;
        try { health.success(id, at, now); }
        catch (RuntimeException failure) { BunnyLog.warning("[Console] Health not saved | " + FailureDiagnostics.describe(failure)); }
    }

    private void unhealthy(String id, String problem, Instant now) {
        if (health == null) return;
        try { health.failure(id, problem, now); }
        catch (RuntimeException failure) { BunnyLog.warning("[Console] Health not saved | " + FailureDiagnostics.describe(failure)); }
    }

    /** Xbox Wire: this week's Free Play Days and the Game Pass dates, for the Console page only (no posts). */
    State xboxWire(State state, Instant now) throws IOException {
        var weeks = source.xboxWireFreePlay();
        var dates = source.xboxWireGamePass();
        weeks.ifPresent(w -> page = page.withWire(w));
        dates.ifPresent(d -> page = page.withDates(d));
        page = page.withWire(withArt(page.wire(), now));
        status.put("Xbox Wire", weeks.isEmpty() && dates.isEmpty() ? "ok (unchanged)" : "ok");
        return state;
    }

    /**
     * Free Play Days pictures, for weeks not over yet: the Game Pass lists' picture when a listed game has the same
     * title, else the Microsoft Store's for the product the post links the game to, when the store's title is the
     * same game ({@link XboxWire#sameGame}). A game with no such match keeps no picture.
     */
    List<XboxWire.Week> withArt(List<XboxWire.Week> weeks, Instant now) {
        Instant open = now.minus(Duration.ofDays(1));
        List<GamePass.Game> listed = page.shelves().values().stream().flatMap(List::stream).toList();
        Set<String> wanted = new LinkedHashSet<>();
        for (var w : weeks)
            for (var g : w.games())
                if (g.image().isEmpty() && g.until().isAfter(open) && listed.stream().noneMatch(l -> l.image().isPresent() && XboxWire.sameGame(l.title(), g.title())))
                    g.productId().ifPresent(wanted::add);
        Map<String, GamePass.Game> store = new HashMap<>();
        if (!wanted.isEmpty()) {
            try { for (GamePass.Game game : source.games(List.copyOf(wanted))) store.put(game.id(), game); }
            catch (IOException | RuntimeException failure) {
                BunnyLog.warning("[Console] Free Play Days pictures not read | " + FailureDiagnostics.describe(failure));
            }
        }
        List<XboxWire.Week> out = new ArrayList<>();
        for (var w : weeks) {
            List<XboxWire.Game> games = new ArrayList<>();
            for (var g : w.games()) {
                if (g.image().isPresent() || !g.until().isAfter(open)) { games.add(g); continue; }
                var art = listed.stream().filter(l -> l.image().isPresent() && XboxWire.sameGame(l.title(), g.title())).findFirst()
                        .or(() -> g.productId().map(store::get).filter(s -> s.image().isPresent() && XboxWire.sameGame(s.title(), g.title())))
                        .flatMap(GamePass.Game::image);
                games.add(art.map(g::withImage).orElse(g));
            }
            out.add(new XboxWire.Week(w.from(), w.until(), w.link(), w.published(), games));
        }
        return out;
    }

    State psPlus(State state, Instant now) throws IOException {
        var feed = source.psPlus();
        if (feed.isEmpty()) return state;
        page = page.withPs(newestOfEachKind(feed.get()));
        // A post is known by its feed ID and by its blog link: one already sent stays sent even if another feed (the
        // PS Plus category feed, the main feed) gives it a different ID.
        List<String> before = new ArrayList<>(state.psSeen());
        for (PsPlusPost p : feed.get()) if (before.contains(linkKey(p)) && !before.contains(p.id())) before.add(p.id());
        for (PsPlusPost p : feed.get()) if (before.contains(p.id()) && !before.contains(linkKey(p))) before.add(linkKey(p));
        var seen = once(before, feed.get(), PsPlusPost::id, PsPlusPost::published, RECENT, now,
                post -> {
                    // Each game's Steam rating, looked up once when the post is new (two small requests per game).
                    var rated = post.withDetails(post.details().stream().map(g -> g.withRating(rating(g.name()))).toList());
                    boolean monthly = post.kind() == PsPlusPost.Kind.MONTHLY;
                    // Monthly games and the Extra catalog are separate choices since the console split.
                    store.create(Post.of(post.id(), monthly ? FreebieStore.PS_PLUS : FreebieStore.PS_PLUS_CATALOG, now, rated));
                    // The month's lineup reaches each person who ticked it at most once a month.
                    if (monthly) dms.extra(org.bunnys.bunnynexus.freebies.FreebieDmNews.Extra.PS_PLUS_MONTHLY, monthKey(post), post.id(),
                            monthlyUntil(post, now), now);
                    BunnyLog.success("[Console] New: " + post.heading());
                });
        List<String> withLinks = new ArrayList<>(seen);
        for (PsPlusPost p : feed.get()) if (!withLinks.contains(linkKey(p))) withLinks.add(linkKey(p));
        return state.withPsSeen(withLinks.size() > SEEN_KEPT ? List.copyOf(withLinks.subList(withLinks.size() - SEEN_KEPT, withLinks.size())) : List.copyOf(withLinks));
    }

    /** The month a monthly-games post is for: the month its claim window starts, else the month it was published. */
    static String monthKey(PsPlusPost post) {
        var day = post.from().orElse(java.time.LocalDate.ofInstant(post.published(), java.time.ZoneOffset.UTC));
        return java.time.YearMonth.from(day).toString();
    }

    /** Until the end of the claim window's last day, else a month after it was published. */
    static Instant monthlyUntil(PsPlusPost post, Instant now) {
        return post.until().map(d -> d.plusDays(1).atStartOfDay(java.time.ZoneOffset.UTC).toInstant())
                .orElse(post.published().plus(Duration.ofDays(31)));
    }

    /** A wave of games leaving Game Pass: the same games are the same wave, so it is never sent twice. */
    static String waveKey(List<GamePass.Game> games) {
        String ids = String.join(",", games.stream().map(GamePass.Game::id).sorted().toList());
        try {
            return java.util.HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256")
                    .digest(ids.getBytes(java.nio.charset.StandardCharsets.UTF_8)), 0, 8);
        } catch (java.security.NoSuchAlgorithmException e) { throw new IllegalStateException(e); }
    }

    /** A PS Plus post's blog page, without query or trailing slash: the same post in any feed. */
    static String linkKey(PsPlusPost p) {
        String path = p.link().getPath() == null ? "" : p.link().getPath().replaceAll("/+$", "");
        return "psplus-link:" + p.link().getHost() + path.toLowerCase(java.util.Locale.ROOT);
    }

    /** The newest post of each kind (monthly games, Game Catalog) in the feed. */
    static List<PsPlusPost> newestOfEachKind(List<PsPlusPost> feed) {
        Map<PsPlusPost.Kind, PsPlusPost> newest = new EnumMap<>(PsPlusPost.Kind.class);
        for (PsPlusPost p : feed) newest.merge(p.kind(), p, (a, b) -> a.published().isAfter(b.published()) ? a : b);
        return List.copyOf(newest.values());
    }

    private Optional<org.bunnys.bunnynexus.ratings.GameRating> rating(String title) {
        try { return source.steamRating(title); }
        catch (RuntimeException failure) { return Optional.empty(); }
    }

    State freeWeekends(State state, Instant now) throws IOException {
        var feed = source.freeWeekends();
        if (feed.isEmpty()) { status.put("Pure Xbox", "ok (unchanged)"); return state; }
        page = page.withPure(feed.get());
        var seen = once(state.weekendsSeen(), feed.get(), FreeWeekend::id, FreeWeekend::published, WEEKEND_MAX_AGE, now,
                weekend -> {
                    store.create(Post.of(weekend.id(), FreebieStore.GAME_PASS, now, weekend));
                    BunnyLog.success("[Console] New: Free Play Days " + weekend.dates());
                });
        return state.withWeekendsSeen(seen);
    }

    /** Posts each entry not seen before that is at most {@code maxAge} old; returns the IDs seen, newest kept. */
    private static <T> List<String> once(List<String> before, List<T> entries, Function<T, String> id, Function<T, Instant> published,
                                         Duration maxAge, Instant now, java.util.function.Consumer<T> post) {
        List<String> seen = new ArrayList<>(before);
        for (T entry : entries.reversed()) {
            if (seen.contains(id.apply(entry))) continue;
            seen.add(id.apply(entry));
            Instant at = published.apply(entry);
            if (at.isAfter(now.minus(maxAge)) && !at.isAfter(now.plus(Duration.ofDays(1)))) post.accept(entry);
        }
        return List.copyOf(seen.size() > SEEN_KEPT ? seen.subList(seen.size() - SEEN_KEPT, seen.size()) : seen);
    }

    State gamePass(State state, Instant now) throws IOException {
        Map<GamePass.Shelf, List<String>> current = new EnumMap<>(GamePass.Shelf.class);
        for (GamePass.Shelf shelf : GamePass.Shelf.values()) {
            List<String> ids;
            try { ids = source.shelf(shelf); }
            catch (IOException | RuntimeException failure) { unhealthy(shelfSource(shelf), FailureDiagnostics.describe(failure), now); throw failure; }
            // An empty Coming or Leaving list is normal; an empty Added list means the list broke.
            if (ids.isEmpty() && shelf == GamePass.Shelf.ADDED) {
                unhealthy(shelfSource(shelf), "empty list", now);
                throw new IOException("empty Game Pass list " + shelf.id);
            }
            healthy(shelfSource(shelf), now, now);
            current.put(shelf, ids);
        }
        status.put("Game Pass", "ok (" + current.get(GamePass.Shelf.ADDED).size() + " added, " + current.get(GamePass.Shelf.COMING).size()
                + " coming, " + current.get(GamePass.Shelf.LEAVING).size() + " leaving)");
        try { page = page.withShelves(shelves(current), addedAt(current.get(GamePass.Shelf.ADDED), now)); }
        catch (IOException | RuntimeException failure) {
            // The page keeps its last lists; posting goes on.
            BunnyLog.warning("[Console] Game Pass page lists not updated | " + FailureDiagnostics.describe(failure));
        }

        Map<GamePass.Shelf, Map<String, Instant>> seen = new EnumMap<>(GamePass.Shelf.class);
        Map<GamePass.Shelf, List<String>> pending = new EnumMap<>(GamePass.Shelf.class);
        for (GamePass.Shelf shelf : GamePass.Shelf.values()) {
            var diff = diff(state.seen().getOrDefault(shelf, Map.of()), state.pending().getOrDefault(shelf, List.of()),
                    current.get(shelf), state.seeded(), now);
            seen.put(shelf, diff.seen());
            pending.put(shelf, diff.pending());
        }
        if (!state.seeded()) {
            BunnyLog.success("[Console] Game Pass lists recorded; changes post from now on.");
            return state.withGamePass(seen, pending, state.lastGamePassPost());
        }
        if (!due(state.lastGamePassPost(), now) || pending.values().stream().allMatch(List::isEmpty))
            return state.withGamePass(seen, pending, state.lastGamePassPost());

        List<String> ids = pending.values().stream().flatMap(List::stream).distinct().toList();
        Map<String, GamePass.Game> byId = new HashMap<>();
        for (GamePass.Game game : source.games(ids)) byId.put(game.id(), game);
        Map<GamePass.Shelf, List<GamePass.Game>> shown = new EnumMap<>(GamePass.Shelf.class);
        Map<GamePass.Shelf, List<String>> none = new EnumMap<>(GamePass.Shelf.class);
        for (var entry : pending.entrySet()) {
            none.put(entry.getKey(), List.of());
            // PC-only games are left out: this goes to console channels.
            List<GamePass.Game> games = entry.getValue().stream().map(byId::get).filter(Objects::nonNull).filter(GamePass.Game::console).toList();
            if (!games.isEmpty()) shown.put(entry.getKey(), games);
        }
        if (shown.isEmpty()) return state.withGamePass(seen, none, state.lastGamePassPost());
        store.create(Post.of("gamepass:" + now.getEpochSecond(), FreebieStore.GAME_PASS, now, shown));
        var leaving = shown.getOrDefault(GamePass.Shelf.LEAVING, List.of());
        if (!leaving.isEmpty()) {
            // The same wave on its own, with dates, for channels and people who chose "Leaving Game Pass soon".
            Map<String, java.time.LocalDate> on = new HashMap<>();
            for (GamePass.Game g : leaving)
                Optional.ofNullable(page.dates().leaving().get(XboxWire.normalize(g.title()))).ifPresent(d -> on.put(g.id(), d));
            String wave = waveKey(leaving);
            store.create(Post.leaving("leaving:" + wave, now, leaving, on));
            Instant until = on.values().stream().max(Comparator.naturalOrder())
                    .map(d -> d.plusDays(1).atStartOfDay(java.time.ZoneOffset.UTC).toInstant()).orElse(now.plus(Duration.ofDays(14)));
            dms.extra(org.bunnys.bunnynexus.freebies.FreebieDmNews.Extra.GAME_PASS_LEAVING, wave, "leaving:" + wave, until, now);
            BunnyLog.success("[Console] New Leaving Game Pass wave: " + leaving.size() + " game(s)");
        }
        BunnyLog.success("[Console] New Game Pass update: " + shown.values().stream().mapToInt(List::size).sum() + " game(s)");
        return state.withGamePass(seen, none, Optional.of(now));
    }

    static final int SHELF_MAX = 60;

    /**
     * The lists as they are now, console games only, in the list's order: games already known are reused and only new
     * IDs are looked up (ten per request).
     */
    private Map<GamePass.Shelf, List<GamePass.Game>> shelves(Map<GamePass.Shelf, List<String>> current) throws IOException {
        Map<String, GamePass.Game> known = new HashMap<>();
        page.shelves().values().forEach(games -> games.forEach(g -> known.put(g.id(), g)));
        List<String> missing = current.values().stream().flatMap(ids -> ids.stream().limit(SHELF_MAX)).distinct().filter(id -> !known.containsKey(id)).toList();
        if (!missing.isEmpty()) for (GamePass.Game g : source.games(missing)) known.put(g.id(), g);
        Map<GamePass.Shelf, List<GamePass.Game>> out = new EnumMap<>(GamePass.Shelf.class);
        current.forEach((shelf, ids) -> out.put(shelf, ids.stream().limit(SHELF_MAX).map(known::get).filter(Objects::nonNull).filter(GamePass.Game::console).toList()));
        return out;
    }

    /** Stands for "on the list before the bot started recording": no date is shown. */
    static final Instant UNKNOWN = Instant.EPOCH;

    /** When each game was first seen on the Added list; games on the very first read are {@link #UNKNOWN}. */
    private Map<String, Instant> addedAt(List<String> added, Instant now) {
        boolean first = page.addedAt().isEmpty();
        Map<String, Instant> out = new HashMap<>();
        for (String id : added) out.put(id, page.addedAt().getOrDefault(id, first ? UNKNOWN : now));
        return out;
    }

    State items(State state, Instant now) throws IOException {
        var feed = source.items();
        if (feed.isEmpty()) return state;
        var listed = feed.get();
        page = page.withItems(listed.stream().filter(i -> i.ends().map(end -> end.isAfter(now)).orElse(true)).toList());
        status.put("In-game items", "ok (" + listed.size() + ")");
        Map<String, ConsoleItem> byId = new LinkedHashMap<>();
        for (ConsoleItem item : listed) byId.putIfAbsent(item.id(), item);
        var diff = diff(state.itemsSeen(), state.itemsPending(), List.copyOf(byId.keySet()), state.itemsSeeded(), now);
        if (!state.itemsSeeded()) {
            BunnyLog.success("[Console] In-game items recorded (" + byId.size() + "); new ones post from now on.");
            return state.withItems(diff.seen(), diff.pending(), state.lastItemsPost());
        }
        if (!due(state.lastItemsPost(), now) || diff.pending().isEmpty()) return state.withItems(diff.seen(), diff.pending(), state.lastItemsPost());
        // Already ended items are dropped rather than posted.
        var items = diff.pending().stream().map(byId::get).filter(Objects::nonNull)
                .filter(i -> i.ends().map(end -> end.isAfter(now)).orElse(true)).toList();
        if (items.isEmpty()) return state.withItems(diff.seen(), List.of(), state.lastItemsPost());
        // One post per console, with the items for that console only.
        for (var console : org.bunnys.bunnynexus.freebies.FreebieSection.CONSOLES) {
            var mine = items.stream().filter(i -> i.platforms().contains(console.label())).toList();
            if (!mine.isEmpty()) store.create(Post.of("items:" + console.code() + ":" + now.getEpochSecond(), FreebieStore.items(console), now, mine));
        }
        BunnyLog.success("[Console] New in-game items: " + items.size());
        return state.withItems(diff.seen(), List.of(), Optional.of(now));
    }

    private static boolean due(Optional<Instant> last, Instant now) {
        return last.map(at -> !now.isBefore(at.plus(DAILY))).orElse(true);
    }

    private record Diff(Map<String, Instant> seen, List<String> pending) {}

    /**
     * One list read against what was seen before: entries still listed stay pending, entries new since the last read
     * (once the list has been read before) are added, and sightings older than {@link #FORGET} are forgotten.
     */
    private static Diff diff(Map<String, Instant> before, List<String> wasPending, List<String> current, boolean seeded, Instant now) {
        List<String> pending = new ArrayList<>();
        // Still listed: a game that moved from "coming" to "added" is posted once, as added.
        for (String id : wasPending) if (current.contains(id)) pending.add(id);
        if (seeded) for (String id : current) if (!before.containsKey(id) && !pending.contains(id)) pending.add(id);
        Map<String, Instant> seen = new HashMap<>();
        before.forEach((id, at) -> { if (at.isAfter(now.minus(FORGET))) seen.put(id, at); });
        for (String id : current) seen.put(id, now);
        return new Diff(seen, List.copyOf(pending));
    }

    /** Sends each open post to every channel that wants it and does not have it yet. */
    void deliver(Instant now) {
        if (!discord.ready() || paused.getAsBoolean()) return;
        Set<String> leavingChannels = null;
        for (Post post : store.open()) {
            if (now.isAfter(post.createdAt().plus(OPEN))) { store.close(post.id()); continue; }
            int sent = 0;
            // Channels that get the Leaving waves on their own get the Game Pass update without its Leaving list.
            if (leavingChannels == null && post.store() == FreebieStore.GAME_PASS && post.gamePass().containsKey(GamePass.Shelf.LEAVING))
                leavingChannels = channels(audience.apply(FreebieStore.GAME_PASS_LEAVING));
            for (Subscription s : audience.apply(post.store())) {
                if (post.delivered().contains(s.channelId()) || post.failures().getOrDefault(s.channelId(), 0) >= TRIES) continue;
                var shown = leavingChannels != null && leavingChannels.contains(s.channelId()) ? post.withoutLeaving() : Optional.of(post);
                if (shown.isEmpty()) continue; // Only the Leaving list was new, and that channel gets it on its own.
                if (!store.claim(post.id(), s.channelId())) continue;
                var error = discord.send(s.guildId(), s.channelId(), shown.get().message(s.roleId()));
                if (error.isPresent()) {
                    store.failed(post.id(), s.channelId());
                    BunnyLog.warning("[Console] Post to " + s.guildId() + " failed: " + error.get());
                } else sent++;
            }
            if (sent > 0) BunnyLog.success("[Console] Delivered " + post.id() + " to " + sent + " channel(s)");
        }
    }

    private static Set<String> channels(Iterable<Subscription> subscriptions) {
        Set<String> out = new HashSet<>();
        for (Subscription s : subscriptions) out.add(s.channelId());
        return out;
    }

    // ---- Catch-up for a channel new to the Console section ----------------------------------------------------------

    /**
     * A Game Pass game counts as still current while Microsoft still lists it on the same list: seen in the last check
     * or the one before (checks run every 3 h), plus an hour of slack.
     */
    static final Duration LISTED_WITHIN = Duration.ofHours(7);

    /**
     * The "Fill new channels with current games" catch-up for console news: {@code channel} holds the PS Plus and Game
     * Pass settings of one channel that is new to its section. Each post that is still current is sent once per channel
     * (the same delivered list as {@link #deliver}): the newest PS Plus post of each kind while its claim window lasts,
     * Game Pass games still on their list, and a Free Play Days weekend within {@link #WEEKEND_MAX_AGE}. Never an older
     * month's PS Plus, never in-game items. Returns how many posts were sent.
     */
    int catchUp(List<Subscription> channel, Instant now) {
        if (!discord.ready() || paused.getAsBoolean()) return 0;
        var state = store.state();
        int sent = 0, tried = 0;
        for (Post post : ordered(current(store.recent(now.minus(KEEP)), state, now)))
            for (Subscription s : channel) {
                if (tried >= CATCH_UP_MAX) return sent;
                if (s.store() != post.store() || !store.claim(post.id(), s.channelId())) continue;
                tried++;
                var error = discord.send(s.guildId(), s.channelId(), post.message(s.roleId()));
                if (error.isPresent()) {
                    store.failed(post.id(), s.channelId());
                    BunnyLog.warning("[Console] Catch-up post to " + s.guildId() + " failed: " + error.get());
                } else sent++;
            }
        return sent;
    }

    /** At most this many console posts reach one channel in one catch-up. */
    static final int CATCH_UP_MAX = 5;

    /** The current PS Plus monthly games first (always within the cap), then the rest newest first. */
    static List<Post> ordered(List<Post> current) {
        Comparator<Post> monthlyFirst = Comparator.comparing((Post p) -> !p.psPlus().map(ps -> ps.kind() == PsPlusPost.Kind.MONTHLY).orElse(false));
        return current.stream().sorted(monthlyFirst.thenComparing(Post::createdAt, Comparator.reverseOrder())).toList();
    }

    /** The posts of {@code recent} that are still current, Game Pass posts trimmed to the games still listed. */
    static List<Post> current(List<Post> recent, State state, Instant now) {
        java.time.LocalDate today = java.time.LocalDate.ofInstant(now, java.time.ZoneOffset.UTC);
        List<Post> out = new ArrayList<>();
        // PS Plus: only the newest post of each kind (monthly games, Game Catalog), and only while it can be claimed.
        Map<PsPlusPost.Kind, Post> newest = new EnumMap<>(PsPlusPost.Kind.class);
        for (Post post : recent)
            post.psPlus().filter(ps -> post.store() == FreebieStore.PS_PLUS || post.store() == FreebieStore.PS_PLUS_CATALOG).ifPresent(ps -> newest.merge(ps.kind(), post,
                    (a, b) -> a.psPlus().get().published().isAfter(b.psPlus().get().published()) ? a : b));
        for (Post post : newest.values()) {
            var ps = post.psPlus().get();
            boolean claimable = ps.until().map(until -> !today.isAfter(until))
                    .orElse(java.time.YearMonth.from(ps.published().atZone(java.time.ZoneOffset.UTC)).equals(java.time.YearMonth.from(today)));
            if (claimable) out.add(post);
        }
        for (Post post : recent) {
            if (post.store() != FreebieStore.GAME_PASS) continue;
            if (post.weekend().isPresent()) {
                if (now.isBefore(post.weekend().get().published().plus(WEEKEND_MAX_AGE))) out.add(post);
                continue;
            }
            Map<GamePass.Shelf, List<GamePass.Game>> listed = new EnumMap<>(GamePass.Shelf.class);
            post.gamePass().forEach((shelf, games) -> {
                var seen = state.seen().getOrDefault(shelf, Map.of());
                var still = games.stream().filter(g -> Optional.ofNullable(seen.get(g.id()))
                        .map(at -> !at.isBefore(now.minus(LISTED_WITHIN))).orElse(false)).toList();
                if (!still.isEmpty()) listed.put(shelf, still);
            });
            if (!listed.isEmpty()) out.add(new Post(post.id(), post.store(), post.createdAt(), Optional.empty(), listed, Optional.empty(),
                    List.of(), post.delivered(), post.failures()));
        }
        return out;
    }
}
