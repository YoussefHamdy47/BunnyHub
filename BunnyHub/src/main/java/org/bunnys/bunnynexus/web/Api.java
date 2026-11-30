package org.bunnys.bunnynexus.web;

import org.bunnys.bunnynexus.deals.DealStore;
import org.bunnys.bunnynexus.freebies.FreebieStore;

import java.net.URI;
import java.time.Instant;
import java.util.List;
import java.util.Optional;

/**
 * The read-only API on the public host (section 5.2): {@code /api/v1/free}, {@code /deals} and {@code /stats}.
 * Answers are built only from the DTO records below, which list every field the API may ever show; nothing is
 * serialised from a domain record. Same caching as pages. Unknown query parameters are ignored; a bad value gets
 * 400 with the field's name.
 */
final class Api {
    static final int DEFAULT_LIMIT = 50, MAX_LIMIT = 100;

    // ---- the only shapes the API can produce ----
    record StoreDto(String id, String name) {}
    record FreeGameDto(String id, String title, StoreDto store, String platforms, String worth, String endsAt, boolean endEstimated,
                       String image, String claimUrl, String pageUrl) {}
    record FreeDto(String updatedAt, List<FreeGameDto> games) {}
    record DealDto(String id, String title, StoreDto store, long priceCents, long normalCents, int percentOff, String rating,
                   String endsAt, String url) {}
    record DealsDto(String updatedAt, String currency, List<DealDto> deals) {}
    record MonthDto(int games, String worth) {}
    record StatsDto(int servers, MonthDto month) {}

    private final SiteData data;
    private final PageCache cache;

    Api(SiteData data, PageCache cache) { this.data = data; this.cache = cache; }

    void register(Router router) {
        router.get("/api/v1/free", Router.RouteClass.API, this::free);
        router.get("/api/v1/deals", Router.RouteClass.API, this::deals);
        router.get("/api/v1/stats", Router.RouteClass.API, r -> cached("/api/v1/stats", "", () -> ok(stats())));
    }

    WebResponse free(WebRequest r) {
        Optional<String> raw = r.query("store");
        Optional<FreebieStore> store = raw.flatMap(FreebieStore::byId).filter(s -> !s.news());
        if (raw.isPresent() && store.isEmpty()) return bad("store");
        return cached("/api/v1/free", raw.orElse(""), () -> ok(free(store)));
    }

    WebResponse deals(WebRequest r) {
        Optional<String> rawStore = r.query("store");
        Optional<DealStore> store = rawStore.flatMap(DealStore::byChoice).filter(s -> s.choice.equals(rawStore.get()));
        if (rawStore.isPresent() && store.isEmpty()) return bad("store");
        int limit = DEFAULT_LIMIT;
        Optional<String> rawLimit = r.query("limit");
        if (rawLimit.isPresent()) {
            if (!rawLimit.get().matches("[0-9]{1,3}")) return bad("limit");
            limit = Integer.parseInt(rawLimit.get());
            if (limit < 1 || limit > MAX_LIMIT) return bad("limit");
        }
        int chosen = limit;
        return cached("/api/v1/deals", rawStore.orElse("") + "|" + chosen, () -> ok(deals(store, chosen)));
    }

    FreeDto free(Optional<FreebieStore> store) {
        var games = data.free().stream().filter(f -> store.isEmpty() || f.store() == store.get())
                .map(f -> new FreeGameDto(f.id(), f.title(), new StoreDto(f.store().id(), f.store().label()), f.platforms(),
                        f.worth().orElse(null), time(f.endsAt()), f.endEstimated(), link(f.image()), link(Optional.of(f.claim())), link(f.page())))
                .filter(g -> g.claimUrl() != null).toList();
        return new FreeDto(time(data.freeUpdatedAt()), games);
    }

    DealsDto deals(Optional<DealStore> store, int limit) {
        var deals = data.deals(store).stream().limit(limit)
                .map(d -> new DealDto(d.id(), d.title(), new StoreDto(d.store().choice, d.store().label), d.priceCents(), d.normalCents(),
                        d.percentOff(), d.rating(), time(d.endsAt()), link(Optional.of(d.url()))))
                .filter(d -> d.url() != null).toList();
        return new DealsDto(time(data.dealsUpdatedAt()), "USD", deals);
    }

    StatsDto stats() {
        var s = data.stats();
        return new StatsDto(s.servers(), new MonthDto(s.monthGames(), s.monthWorth()));
    }

    private WebResponse cached(String route, String variant, java.util.function.Supplier<WebResponse> render) {
        return cache.get(new PageCache.Key(route, variant, data.version()), render);
    }

    private static WebResponse ok(Object dto) { return WebResponse.json(200, Json.bytes(dto)); }

    private static WebResponse bad(String field) {
        return WebResponse.json(400, Json.bytes(new Json.BadRequest("bad_request", field))).caching(WebResponse.Caching.NO_STORE);
    }

    private static String time(Optional<Instant> at) { return at.map(Instant::toString).orElse(null); }

    /** Section 6.1: every URL in a DTO is absolute https, or it is left out. */
    private static String link(Optional<URI> uri) {
        return uri.flatMap(Html::url).filter(u -> u.value().startsWith("https://")).map(Html.SafeUrl::value).orElse(null);
    }
}
