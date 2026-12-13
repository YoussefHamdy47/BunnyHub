package org.bunnys.bunnynexus.consolegames;

import com.mongodb.client.MongoDatabase;
import okhttp3.Dns;
import org.bunnys.bunnynexus.consoles.ConsoleNewsSystem;
import org.bunnys.bunnynexus.consoles.ConsolePage;
import org.bunnys.bunnynexus.deals.Deal;
import org.bunnys.bunnynexus.deals.DealStore;
import org.bunnys.bunnynexus.deals.DealSystem;
import org.bunnys.bunnynexus.freebies.ConditionalFetch;
import org.bunnys.bunnynexus.freebies.FreebieHttp;
import org.bunnys.bunnynexus.freebies.GamerPowerFeed;
import org.bunnys.utils.BunnyLog;
import org.bunnys.utils.FailureDiagnostics;

import java.io.IOException;
import java.net.InetAddress;
import java.net.URI;
import java.net.UnknownHostException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

/**
 * Keeps the console game pages (contract v9) in step with the Console page. Every {@link #EVERY}: the games the
 * Console page lists (Game Pass, Free Play Days, PS Plus, the console deals it shows) are stored with their ways to
 * play, games it no longer lists are marked gone, and at most {@link #BUDGET} games whose details are missing or a day
 * old are read from their own store: the Microsoft Store catalog in batches of {@link #XBOX_BATCH}, and the PlayStation
 * Store product page. Nothing else is read, and nothing is read on a website request. Started by the Bot API only.
 */
public final class ConsoleGamesSystem {
    static final Duration EVERY = Duration.ofMinutes(30), FIRST = Duration.ofMinutes(2), TIMEOUT = Duration.ofSeconds(20);
    static final int BUDGET = 40, XBOX_BATCH = 10;
    static final String XBOX_CATALOG = "displaycatalog.mp.microsoft.com", PLAYSTATION_STORE = "store.playstation.com";

    /** The two store reads, faked in tests. */
    public interface Stores {
        byte[] xbox(List<String> productIds) throws IOException;
        byte[] playstation(String productId) throws IOException;
    }

    private final ConsoleGameStore store;
    private final Stores stores;
    private final Clock clock;
    private volatile Map<String, String> publicIds = Map.of(), psPlus = Map.of();
    private ScheduledExecutorService scheduler;
    private Runnable onClose = () -> {};
    private static volatile ConsoleGamesSystem instance;

    ConsoleGamesSystem(ConsoleGameStore store, Stores stores, Clock clock) {
        this.store = store;
        this.stores = stores;
        this.clock = clock;
    }

    public static Optional<ConsoleGamesSystem> current() { return Optional.ofNullable(instance); }

    /** The page ID of a game the Console page lists now, by its key ({@code xbox:<id>}, {@code playstation:<id>}). */
    public Optional<String> publicId(String key) { return Optional.ofNullable(publicIds.get(key)); }

    /** The page ID of a PS Plus game, by its name as the PlayStation Blog gives it; empty when no store product matched it. */
    public Optional<String> psPlusPublicId(String name) { return Optional.ofNullable(psPlus.get(ConsoleGameIndex.normalize(name))); }

    /** A page, live or gone; read from MongoDB (callers keep it a minute). */
    public Optional<ConsoleGameStore.Game> page(String publicId) { return store.byPublicId(publicId); }

    // ------------------------------------------------------------------ refresh

    /**
     * One refresh. {@code page} empty: the console news has not started, so nothing changes. A platform whose deals
     * were not read ({@code empty}), or any stale source on the Console page, keeps its games from being marked gone.
     * Returns how many games' details were read.
     */
    synchronized int refresh(Optional<ConsolePage> page, Optional<List<Deal>> psDeals, Optional<List<Deal>> xboxDeals) {
        if (page.isEmpty()) return 0;
        Instant now = clock.instant();
        var listed = ConsoleGameIndex.build(page.get(), psDeals.orElse(List.of()), xboxDeals.orElse(List.of()));
        Set<ConsoleGameIndex.Platform> complete = EnumSet.noneOf(ConsoleGameIndex.Platform.class);
        boolean sourcesFresh = page.get().sources().stream().noneMatch(s -> s.stale());
        if (sourcesFresh && psDeals.isPresent()) complete.add(ConsoleGameIndex.Platform.PLAYSTATION);
        if (sourcesFresh && xboxDeals.isPresent()) complete.add(ConsoleGameIndex.Platform.XBOX);
        var ids = store.sync(listed, complete, now);
        publicIds = Map.copyOf(ids);
        Map<String, String> names = new HashMap<>();
        listed.values().stream().filter(e -> e.platform() == ConsoleGameIndex.Platform.PLAYSTATION)
                .filter(e -> e.ways().stream().anyMatch(w -> w.service().map(s -> s.id().startsWith("ps-plus-")).orElse(false)))
                .forEach(e -> Optional.ofNullable(ids.get(e.key())).ifPresent(id -> names.putIfAbsent(ConsoleGameIndex.normalize(e.title()), id)));
        psPlus = Map.copyOf(names);
        return fetch(store.due(now, BUDGET), now);
    }

    private int fetch(List<String> due, Instant now) {
        List<String> xbox = new ArrayList<>(), ps = new ArrayList<>();
        for (String key : due) {
            if (key.startsWith("xbox:")) xbox.add(key.substring(5));
            else if (key.startsWith("playstation:")) ps.add(key.substring(12));
        }
        for (int i = 0; i < xbox.size(); i += XBOX_BATCH) {
            var batch = xbox.subList(i, Math.min(xbox.size(), i + XBOX_BATCH));
            byte[] body;
            try {
                body = stores.xbox(batch);
            } catch (IOException | RuntimeException failure) {
                batch.forEach(id -> store.failed("xbox:" + id, now));
                BunnyLog.warning("[ConsoleGames] Microsoft Store read failed for " + batch.size() + " game(s); the old details stay | " + FailureDiagnostics.describe(failure));
                continue;
            }
            for (String id : batch) {
                var got = ConsoleGameDetails.xbox(body, id, now);
                if (got.isPresent()) store.saveDetails("xbox:" + id, got.get(), now);
                else store.failed("xbox:" + id, now);
            }
        }
        for (String id : ps) {
            try {
                var got = ConsoleGameDetails.playstation(stores.playstation(id), id, now);
                if (got.isPresent()) store.saveDetails("playstation:" + id, got.get(), now);
                else store.failed("playstation:" + id, now);
            } catch (IOException | RuntimeException failure) {
                store.failed("playstation:" + id, now);
                BunnyLog.warning("[ConsoleGames] PlayStation Store read failed; the old details stay | " + FailureDiagnostics.describe(failure));
            }
        }
        return due.size();
    }

    // ------------------------------------------------------------------ lifecycle

    static List<InetAddress> lookup(String host) throws UnknownHostException {
        if (!XBOX_CATALOG.equals(host) && !PLAYSTATION_STORE.equals(host)) throw new UnknownHostException("Unapproved console store host");
        var addresses = Dns.SYSTEM.lookup(host).stream().filter(GamerPowerFeed::isPublic).toList();
        if (addresses.isEmpty()) throw new UnknownHostException("No public console store address");
        return addresses;
    }

    /** The console deals the Console page shows, in its order; empty when the deals are stale or not started. */
    static Optional<List<Deal>> shown(DealStore platform, Instant now) {
        return DealSystem.current().map(DealSystem::snapshot).filter(s -> !s.stale(now)).map(s -> s.forStore(Optional.of(platform)).stream()
                .filter(d -> "https".equalsIgnoreCase(d.link().getScheme())).limit(CONSOLE_DEALS).toList());
    }

    /** As {@code PublicReads.CONSOLE_DEALS}. */
    public static final int CONSOLE_DEALS = 12;

    public static ConsoleGamesSystem start(MongoDatabase db, String userAgent, Clock clock) {
        var store = new ConsoleGameStore(db.getCollection(ConsoleGameStore.COLLECTION));
        var calls = new FreebieHttp.Calls();
        var fetch = new ConditionalFetch(FreebieHttp.client(ConsoleGamesSystem::lookup, TIMEOUT), calls, userAgent, ConsoleGameDetails.MAX_BYTES);
        var system = new ConsoleGamesSystem(store, new Stores() {
            @Override public byte[] xbox(List<String> ids) throws IOException {
                return fetch.get(URI.create("https://" + XBOX_CATALOG + "/v7.0/products?bigIds=" + String.join(",", ids) + "&market=US&languages=en-us"));
            }
            @Override public byte[] playstation(String id) throws IOException {
                if (!ConsoleGameIndex.PS_ID.matcher(id).matches()) throw new IOException("not a PlayStation product");
                return fetch.get(URI.create("https://" + PLAYSTATION_STORE + "/en-us/product/" + id));
            }
        }, clock);
        system.scheduler = Executors.newSingleThreadScheduledExecutor(Thread.ofPlatform().name("BunnyConsoleGames").daemon().factory());
        system.scheduler.execute(() -> guarded("indexes", store::ensureIndexes));
        system.scheduler.scheduleWithFixedDelay(() -> guarded("refresh", () -> {
            Instant now = clock.instant();
            int read = system.refresh(ConsoleNewsSystem.page(now), shown(DealStore.PLAYSTATION, now), shown(DealStore.XBOX, now));
            if (read > 0) BunnyLog.report("[ConsoleGames] " + system.publicIds.size() + " console games listed; read details for " + read + ".");
        }), FIRST.toSeconds(), EVERY.toSeconds(), TimeUnit.SECONDS);
        system.onClose = calls::close;
        instance = system;
        return system;
    }

    public void stop() {
        if (instance == this) instance = null;
        if (scheduler != null) scheduler.shutdownNow();
        onClose.run();
    }

    private static void guarded(String what, Runnable task) {
        try {
            task.run();
        } catch (RuntimeException failure) {
            BunnyLog.warning("[ConsoleGames] " + what + " failed | " + FailureDiagnostics.describe(failure));
        }
    }
}
