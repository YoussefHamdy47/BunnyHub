package org.bunnys.bunnynexus.details;

import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import com.mongodb.client.MongoDatabase;
import org.bunnys.bunnynexus.deals.Deal;
import org.bunnys.bunnynexus.deals.DealSystem;
import org.bunnys.bunnynexus.freebies.FreebieOffer;
import org.bunnys.bunnynexus.freebies.FreebieStore;
import org.bunnys.bunnynexus.freebies.FreebieSystem;
import org.bunnys.bunnynexus.ratings.SteamRatings;
import org.bunnys.utils.BunnyLog;
import org.bunnys.utils.FailureDiagnostics;

import java.io.IOException;
import java.net.URI;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Gathers, stores and serves game details for the live free games and current deals (section 6.6).
 *
 * <ul>
 *   <li>Only live games get details. A refresh marks them needed (30-day TTL), fetches at most {@link #BUDGET} new or
 *       stale ones (older than {@link #STALE}) in one batched Steam call plus exact-match lookups, and never retries a
 *       failed game more than once an hour. A failure keeps the old details.</li>
 *   <li>Steam games use Steam's details. A game from another store borrows them only through the exact-match rules
 *       ({@link SteamRatings#appIdFor}); otherwise a free game uses its own feed's text and art, and a deal (whose feed
 *       carries no description) has no details.</li>
 *   <li>Nothing is fetched on a website request: {@link #find} reads MongoDB through a 300-entry, 10-minute cache, and
 *       {@link #ref} answers from memory.</li>
 * </ul>
 */
public final class GameDetailsSystem {
    static final int BUDGET = 50;
    static final Duration STALE = Duration.ofDays(7), RETRY = Duration.ofHours(1), TAGS_KEPT = Duration.ofDays(1);
    static final Duration EVERY = Duration.ofMinutes(10), FIRST = Duration.ofMinutes(1);
    static final int CACHE_ENTRIES = 300;
    static final Duration CACHE_FOR = Duration.ofMinutes(10);
    private static final Pattern STEAM_APP = Pattern.compile("^https://store\\.steampowered\\.com/app/([0-9]{1,10})(/|$|\\?)");

    /** What list items show: the details ID, up to three genres, the store's art and how many reviews the game has. */
    /** @param mature the rating level ({@link GameDetails.Mature#level}); empty when not known */
    public record Ref(String detailsId, List<String> genres, List<String> art, Optional<Long> reviews, Optional<String> mature) {
        public Ref(String detailsId, List<String> genres) { this(detailsId, genres, List.of(), Optional.empty(), Optional.empty()); }
        public Ref(String detailsId, List<String> genres, List<String> art, Optional<Long> reviews) { this(detailsId, genres, art, reviews, Optional.empty()); }
    }

    /** One live game. {@code key} is the free-game or deal ID; {@code own} the details from the store's own feed, if any. */
    public record Wanted(String key, String title, OptionalLong steamAppId, Optional<GameDetails> own, boolean horror) {}

    /** The network side, faked in tests. */
    public interface Steam {
        Map<Integer, String> tagNames() throws IOException;
        byte[] items(Collection<Long> appIds) throws IOException;
        OptionalLong appIdFor(String title) throws IOException;
    }

    private final DetailsStore store;
    private final Steam steam;
    private final Clock clock;
    private final Cache<String, Optional<GameDetails>> cache;
    private volatile Map<String, Ref> refs = Map.of();
    private volatile Map<Integer, String> tagNames = Map.of();
    private volatile Instant tagsAt = Instant.EPOCH;
    private ScheduledExecutorService scheduler;
    private Runnable onClose = () -> {};

    GameDetailsSystem(DetailsStore store, Steam steam, Clock clock) {
        this.store = store;
        this.steam = steam;
        this.clock = clock;
        this.cache = Caffeine.newBuilder().maximumSize(CACHE_ENTRIES).expireAfterWrite(CACHE_FOR).ticker(() -> {
            var now = clock.instant();
            return now.getEpochSecond() * 1_000_000_000L + now.getNano();
        }).executor(Runnable::run).build();
    }

    /** Details for a page; never fetches. */
    public Optional<GameDetails> find(String detailsId) {
        if (!GameDetails.ID.matcher(detailsId).matches()) return Optional.empty();
        return cache.get(detailsId, store::find);
    }

    /** The details reference of a live free game or deal, by its ID. */
    public Optional<Ref> ref(String gameKey) { return Optional.ofNullable(refs.get(gameKey)); }

    // ------------------------------------------------------------------ refresh

    /** One refresh over the games live right now. Returns how many network entries it used (at most {@link #BUDGET}). */
    synchronized int refresh(List<Wanted> live) {
        Instant now = clock.instant();
        List<String> unknown = live.stream().filter(w -> w.steamAppId().isEmpty()).map(Wanted::key).toList();
        Map<String, DetailsStore.Match> matches = store.matches(unknown);

        Map<String, String> target = new LinkedHashMap<>();
        Set<Long> horror = new HashSet<>();
        for (Wanted w : live) {
            OptionalLong app = w.steamAppId().isPresent() ? w.steamAppId()
                    : Optional.ofNullable(matches.get(w.key())).map(DetailsStore.Match::appId).orElse(OptionalLong.empty());
            if (app.isPresent()) {
                target.put(w.key(), "steam:" + app.getAsLong());
                if (w.horror()) horror.add(app.getAsLong());
            } else w.own().ifPresent(own -> target.put(w.key(), own.id()));
        }
        Set<String> ids = new LinkedHashSet<>(target.values());
        List<String> needed = new ArrayList<>(ids);
        live.stream().filter(w -> matches.containsKey(w.key())).forEach(w -> needed.add("match:" + w.key()));
        store.touch(needed, now);
        Map<String, DetailsStore.Entry> stored = store.load(ids);

        // Own-feed details cost no network: save them when missing or stale.
        for (Wanted w : live)
            w.own().filter(own -> own.id().equals(target.get(w.key())))
                    .filter(own -> fresh(stored.get(own.id()), now).isEmpty()).ifPresent(own -> { store.save(own, now); cache.invalidate(own.id()); });

        // Steam: new first, then the oldest; never a game that failed in the last hour.
        List<Long> fetch = ids.stream().filter(id -> id.startsWith("steam:"))
                .filter(id -> fresh(stored.get(id), now).isEmpty() && retryAllowed(stored.get(id), now))
                .sorted(Comparator.comparing((String id) -> stored.get(id) == null ? Instant.MIN : stored.get(id).fetchedAt().orElse(Instant.MIN)))
                .limit(BUDGET).map(id -> Long.parseLong(id.substring(6))).toList();
        int used = fetch.size();
        if (!fetch.isEmpty()) fetchSteam(fetch, horror, now);

        // Exact-match lookups for games from other stores, with what is left of the budget.
        for (Wanted w : live) {
            if (used >= BUDGET) break;
            if (w.steamAppId().isPresent() || w.title() == null || w.title().isBlank()) continue;
            DetailsStore.Match m = matches.get(w.key());
            if (m != null && m.checkedAt().plus(STALE).isAfter(now)) continue;
            used++;
            try {
                store.saveMatch(w.key(), steam.appIdFor(w.title()), now);
            } catch (IOException failure) {
                BunnyLog.warning("[Details] Steam lookup failed; trying again next refresh | " + FailureDiagnostics.describe(failure));
                break;
            }
        }

        rebuildRefs(target, ids);
        return used;
    }

    private void fetchSteam(List<Long> appIds, Set<Long> horror, Instant now) {
        try {
            Map<Integer, String> names = tags(now);
            Map<Long, GameDetails> got = SteamDetails.parse(steam.items(appIds), names, horror, now);
            for (long id : appIds) {
                GameDetails d = got.get(id);
                if (d != null) store.save(d, now);
                else store.failed("steam:" + id, now);
                cache.invalidate("steam:" + id);
            }
        } catch (IOException | RuntimeException failure) {
            for (long id : appIds) store.failed("steam:" + id, now);
            BunnyLog.warning("[Details] Steam details failed for " + appIds.size() + " game(s); the old details stay | " + FailureDiagnostics.describe(failure));
        }
    }

    /** Tag names, kept a day; a failure keeps the last list, and with none at all the fetch waits (no half-empty pages). */
    private Map<Integer, String> tags(Instant now) throws IOException {
        if (!tagNames.isEmpty() && tagsAt.plus(TAGS_KEPT).isAfter(now)) return tagNames;
        try {
            Map<Integer, String> fresh = steam.tagNames();
            if (!fresh.isEmpty()) { tagNames = Map.copyOf(fresh); tagsAt = now; }
        } catch (IOException failure) {
            if (tagNames.isEmpty()) throw failure;
        }
        if (tagNames.isEmpty()) throw new IOException("no Steam tag names");
        return tagNames;
    }

    private void rebuildRefs(Map<String, String> target, Set<String> ids) {
        Map<String, DetailsStore.Entry> now = store.load(ids);
        Map<String, Ref> next = new HashMap<>();
        target.forEach((key, id) -> {
            var entry = now.get(id);
            if (entry != null) entry.details().ifPresent(d -> next.put(key, new Ref(d.id(), d.listGenres(), d.art(),
                    Optional.ofNullable(d.reviews()).map(GameDetails.Reviews::count), d.mature().level())));
        });
        refs = Map.copyOf(next);
    }

    /** The stored details when fetched within {@link #STALE}. */
    private static Optional<GameDetails> fresh(DetailsStore.Entry e, Instant now) {
        if (e == null || e.details().isEmpty() || e.fetchedAt().isEmpty() || !e.fetchedAt().get().plus(STALE).isAfter(now)) return Optional.empty();
        return e.details();
    }

    private static boolean retryAllowed(DetailsStore.Entry e, Instant now) {
        return e == null || e.failedAt().isEmpty() || !e.failedAt().get().plus(RETRY).isAfter(now);
    }

    // ------------------------------------------------------------------ what is live

    /** The live free games and current deals as wanted entries. */
    static List<Wanted> live(List<FreebieOffer> offers, List<Deal> deals, Instant now) {
        List<Wanted> out = new ArrayList<>();
        for (FreebieOffer o : offers) {
            if (o.ended(now) || o.store().news()) continue;
            OptionalLong app = steamApp(o.claimUrl()).isPresent() ? steamApp(o.claimUrl()) : steamApp(o.pageUrl());
            out.add(new Wanted(o.id(), o.title() == null ? "" : o.title().replaceFirst("\\s+Giveaway$", ""), app, own(o, now), o.horror()));
        }
        for (Deal d : deals) out.add(new Wanted(d.id(), d.title(), steamApp(d.link()), Optional.empty(), false));
        return out;
    }

    static OptionalLong steamApp(URI uri) {
        if (uri == null) return OptionalLong.empty();
        Matcher m = STEAM_APP.matcher(uri.toString());
        if (!m.find()) return OptionalLong.empty();
        try {
            return OptionalLong.of(Long.parseLong(m.group(1)));
        } catch (NumberFormatException e) {
            return OptionalLong.empty();
        }
    }

    /** A free game's details from its own feed: its text, its art and its claim link. */
    static Optional<GameDetails> own(FreebieOffer o, Instant now) {
        Optional<String> id = ownId(o);
        String title = DetailsText.line(o.title() == null ? "" : o.title().replaceFirst("\\s+Giveaway$", ""), GameDetails.MAX_TITLE);
        if (id.isEmpty() || title.isEmpty()) return Optional.empty();
        List<GameDetails.Screenshot> art = o.image().flatMap(u -> MediaHosts.allowed(u.toString())).map(u -> List.of(new GameDetails.Screenshot(u, u))).orElse(List.of());
        String store = o.claimUrl() != null && "https".equalsIgnoreCase(o.claimUrl().getScheme()) && o.claimUrl().getHost() != null
                && o.claimUrl().getRawUserInfo() == null ? o.claimUrl().toString() : null;
        return Optional.of(new GameDetails(id.get(), title, id.get().substring(0, id.get().indexOf(':')), now,
                DetailsText.line(o.description(), GameDetails.MAX_SHORT), DetailsText.paragraphs(o.description(), GameDetails.MAX_ABOUT),
                List.of(), List.of(), List.of(), List.of(), null, null, List.of(), art, null, null,
                new GameDetails.Mature(false, false, o.horror()), new GameDetails.Languages(List.of(), 0), null, new GameDetails.Links(store)));
    }

    static Optional<String> ownId(FreebieOffer o) {
        String id = o.id();
        int colon = id.indexOf(':');
        if (colon < 0) return Optional.empty();
        String prefix = id.substring(0, colon), rest = id.substring(colon + 1).replaceAll("[^A-Za-z0-9._:-]", "-");
        String kind = switch (prefix) {
            case "epic", "gog", "fanatical", "steam" -> prefix;
            case "console" -> o.store() == FreebieStore.XBOX ? "xbox" : o.store() == FreebieStore.SWITCH ? "nintendo" : "playstation";
            default -> "other";
        };
        String candidate = kind + ":" + (kind.equals("other") ? prefix + "-" + rest : rest);
        return GameDetails.ID.matcher(candidate).matches() ? Optional.of(candidate) : Optional.empty();
    }

    // ------------------------------------------------------------------ lifecycle

    /** Starts the refresh loop over the running systems. */
    public static GameDetailsSystem start(MongoDatabase db, String userAgent, Clock clock) {
        var collection = db.getCollection(DetailsStore.COLLECTION);
        var mongo = (DetailsStore.Mongo) DetailsStore.mongo(collection);
        SteamDetails details = new SteamDetails(userAgent);
        SteamRatings ratings = new SteamRatings(userAgent);
        var system = new GameDetailsSystem(mongo, new Steam() {
            @Override public Map<Integer, String> tagNames() throws IOException { return details.tagNames(); }
            @Override public byte[] items(Collection<Long> appIds) throws IOException { return details.items(appIds); }
            @Override public OptionalLong appIdFor(String title) throws IOException { return ratings.appIdFor(title, Optional.empty()); }
        }, clock);
        Supplier<List<Wanted>> live = () -> {
            Instant now = clock.instant();
            List<FreebieOffer> offers = FreebieSystem.current().map(s -> s.liveNow(Optional.empty(), 200)).orElse(List.of());
            List<Deal> deals = DealSystem.current().map(DealSystem::snapshot).filter(s -> !s.stale(now)).map(s -> s.deals()).orElse(List.of());
            return live(offers, deals, now);
        };
        system.scheduler = Executors.newSingleThreadScheduledExecutor(Thread.ofPlatform().name("BunnyDetails").daemon().factory());
        system.scheduler.execute(() -> guarded("indexes", mongo::ensureIndexes));
        system.scheduler.scheduleWithFixedDelay(() -> guarded("refresh", () -> {
            List<Wanted> wanted = live.get();
            int used = system.refresh(wanted);
            if (used > 0) BunnyLog.report("[Details] " + wanted.size() + " live games; fetched or looked up " + used + ".");
        }), FIRST.toSeconds(), EVERY.toSeconds(), TimeUnit.SECONDS);
        system.onClose = () -> { details.close(); ratings.close(); };
        return system;
    }

    public void stop() {
        if (scheduler != null) scheduler.shutdownNow();
        onClose.run();
    }

    private static void guarded(String what, Runnable task) {
        try {
            task.run();
        } catch (RuntimeException failure) {
            BunnyLog.warning("[Details] " + what + " failed | " + FailureDiagnostics.describe(failure));
        }
    }
}
