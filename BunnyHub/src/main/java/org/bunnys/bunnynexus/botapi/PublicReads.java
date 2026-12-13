package org.bunnys.bunnynexus.botapi;

import org.bunnys.bunnynexus.consoles.ConsoleCurrent;
import org.bunnys.bunnynexus.deals.DealStore;
import org.bunnys.bunnynexus.details.DetailsText;
import org.bunnys.bunnynexus.details.GameDetails;
import org.bunnys.bunnynexus.details.MediaHosts;
import org.bunnys.bunnynexus.freebies.FreebieSection;
import org.bunnys.bunnynexus.freebies.FreebieStore;
import org.bunnys.bunnynexus.freebies.PublicIds;
import org.bunnys.bunnynexus.ratings.SteamRatings;

import java.net.URI;
import java.time.Instant;
import java.util.*;
import java.util.function.Supplier;

/**
 * The public reads and {@code /health} (docs/WEBSITE_DESIGN.md sections 5.4 and 6.2). Answers are built only from the
 * DTO records below, which list every field the API may ever show; nothing is serialised from a domain record.
 * Unknown or repeated query parameters and bad values get 400 with the field's name.
 */
final class PublicReads {
    static final String PREFIX = "/internal/v1";
    static final int DEFAULT_LIMIT = 50, MAX_LIMIT = 100;

    // ---- the only shapes these endpoints can produce ----
    record FreeStoreDto(String id, String name, String emoji) {}
    record FreeGameDto(String id, String title, FreeStoreDto store, String section, String platforms, String worth, String endsAt,
                       boolean endEstimated, String image, String claimUrl, boolean horror, String detailsId, List<String> genres,
                       Long popularity, String postTitle, String description, RegionsDto regions, String checkoutUrl, String postedAt, boolean bonus,
                       boolean keyGiveaway, String poweredBy, RatingDto rating, List<MobileDto> mobile, List<String> art,
                       String publicId, AccessDto access, MatureLevelDto mature, boolean claimSponsored, RepeatDto repeat) {}
    // contract v7: free before: the latest earlier giveaway's store and end, in any store (no page link: that page may be gone).
    record RepeatDto(ServiceDto store, String endedAt) {}
    // contract v6
    record ServiceDto(String id, String name) {}
    record AccessDto(String kind, ServiceDto service, String until) {}
    record MatureLevelDto(String level) {}
    // GET /public/free/{publicId} (contract v6)
    record FreePageDto(FreeGameDto game, String status, String endedAt, String kind, String slug, GameDto details, List<FreeGameDto> others) {}
    /** ISO country codes: {@code blocked} can't claim, {@code only} are the only ones that can. Both empty: nothing known. */
    record RegionsDto(List<String> blocked, List<String> only) {}
    record RatingDto(int percent, long reviews, String label) {}
    record MobileDto(String store, String label, String emoji, String url, String endsAt, RegionsDto regions) {}
    // GET /public/console (contract v2)
    record PsGameDto(String name, List<String> platforms, String image, String description, String url) {}
    record PsPlusDto(String month, String from, String until, String url, String image, List<PsGameDto> games) {}
    record GamePassDto(String id, String title, String image, String genre, String url, String addedAt) {}
    /**
     * Contract v8 added {@code sources}, {@code playstation}, {@code xbox} and {@code switch}; {@code psPlus} and
     * {@code gamePass} (v2) are deprecated and kept for older sites.
     */
    record ConsoleDto(String updatedAt, boolean loading, PsPlusDto psPlus, List<GamePassDto> gamePass, List<SourceDto> sources,
                      PlayStationDto playstation, XboxDto xbox, @com.fasterxml.jackson.annotation.JsonProperty("switch") SwitchDto nintendoSwitch,
                      List<SwitchNewsDto> switchNews) {}
    // Contract v8: the Console page.
    record SourceDto(String id, String label, String updatedAt, boolean stale) {}
    /** Contract v9 added {@code publicId} to every console card: its game page, when it has one. */
    record TierGameDto(String name, List<String> platforms, String image, String description, String url, AccessDto access, String publicId) {}
    record TierDto(String tier, String month, String from, String until, String url, List<TierGameDto> games) {}
    record ItemDto(String id, String title, List<String> platforms, String endsAt, String image, String url, AccessDto access) {}
    record PlayStationDto(List<TierDto> psPlus, List<ItemDto> items, List<DealDto> deals) {}
    record LeavingDto(String id, String title, String image, String cover, String genre, String url, String leavingOn, AccessDto access, String publicId) {}
    record ComingDto(String id, String title, String image, String cover, String genre, String url, String comingOn, AccessDto access, String publicId) {}
    record AddedDto(String id, String title, String image, String cover, String genre, String url, String addedAt, AccessDto access, String publicId) {}
    record ShelvesDto(List<LeavingDto> leaving, List<ComingDto> coming, List<AddedDto> added) {}
    record FreePlayGameDto(String title, String url, String image, String endsAt, boolean endsAtExact, AccessDto access, String publicId) {}
    record FreePlayDaysDto(String from, String until, String url, String backupUrl, List<FreePlayGameDto> games) {}
    record XboxDto(ShelvesDto gamePass, FreePlayDaysDto freePlayDays, List<ItemDto> items, List<DealDto> deals) {}
    record SwitchDto(List<ItemDto> items) {}
    /**
     * Contract v9: Switch news the owner approved. Our own title and label, built from facts, and a link to the Nintendo
     * Life article it came from; never Nintendo Life's own headline or text. {@code until}: the end of the day it ends.
     */
    record SwitchNewsDto(String id, String title, String url, String type, String label, String until) {}
    record FreeDto(String updatedAt, boolean loading, List<FreeGameDto> games) {}
    record DealStoreDto(String id, String name) {}
    record DealDto(String id, String title, DealStoreDto store, long priceCents, long normalCents, int percentOff, String rating,
                   String endsAt, String url, String detailsId, List<String> genres, String image, Long popularity, String publicId) {}
    // GET /public/console/games/{publicId} (contract v9)
    /**
     * {@code kind}: {@code free} (to keep with the service, claim by {@code day}), {@code subscription} (with the service,
     * leaving on {@code day} when known), {@code coming} (to the service on {@code day}), {@code trial} (free to try until
     * {@code until}, with the plan it needs as the service), {@code deal} (the price until {@code until} when known).
     */
    record ConsoleWayDto(String kind, ServiceDto service, String day, String until, Long priceCents, Long normalCents, Integer percentOff) {}
    record StoreRatingDto(double stars, long count) {}
    record ConsoleGameDto(String publicId, String slug, String platform, String productId, String title, String image, String storeUrl, String status,
                          String goneAt, List<ConsoleWayDto> ways, StoreRatingDto rating, String esrb, MatureLevelDto mature, GameDto details) {}
    // GET /public/games/{detailsId} (section 6.6)
    record ScreenshotDto(String thumb, String full) {}
    record TrailerDto(String poster, String mp4, String webm, String hls) {}
    record ReviewsDto(int percent, long count, String summary) {}
    record MatureDto(boolean violence, boolean sexual, boolean horror, String level) {}
    record LanguagesDto(List<String> shown, int more) {}
    record LinksDto(String store) {}
    record GameDto(String id, String title, String source, String updatedAt, String shortDescription, List<String> about, List<String> genres,
                   List<String> tags, List<String> developers, List<String> publishers, String releaseDate, String releaseText,
                   List<String> platforms, List<ScreenshotDto> screenshots, TrailerDto trailer, ReviewsDto reviews, MatureDto mature,
                   LanguagesDto languages, String controller, LinksDto links) {}
    record DealsDto(String updatedAt, boolean loading, String currency, List<DealDto> deals) {}
    record MonthDto(int games, String worth) {}
    record StatsDto(int servers, long members, MonthDto month) {}
    record CommandDto(String usage, String description) {}
    record CommandsDto(List<CommandDto> commands) {}
    record HealthDto(boolean discord, boolean mongo) {}

    private final PublicData data;
    private final List<CommandList.Entry> commands;
    private final Supplier<Health.Status> health;

    PublicReads(PublicData data, List<CommandList.Entry> commands, Supplier<Health.Status> health) {
        this.data = data;
        this.commands = List.copyOf(commands);
        this.health = health;
    }

    void register(Router router) {
        router.get(PREFIX + "/public/free", Router.Kind.PUBLIC, RateLimiter.Limit.PUBLIC_READ, this::free);
        router.param("publicId", id -> PublicIds.FORMAT.matcher(id).matches());
        router.get(PREFIX + "/public/free/{publicId}", Router.Kind.PUBLIC, RateLimiter.Limit.PUBLIC_READ, this::freePage);
        router.get(PREFIX + "/public/deals", Router.Kind.PUBLIC, RateLimiter.Limit.PUBLIC_READ, this::deals);
        router.get(PREFIX + "/public/stats", Router.Kind.PUBLIC, RateLimiter.Limit.PUBLIC_READ, r -> only(r, Set.of(), () -> ok(stats())));
        router.get(PREFIX + "/public/commands", Router.Kind.PUBLIC, RateLimiter.Limit.PUBLIC_READ, r -> only(r, Set.of(), () -> ok(commands())));
        router.get(PREFIX + "/public/console", Router.Kind.PUBLIC, RateLimiter.Limit.PUBLIC_READ, r -> only(r, Set.of(), () -> ok(console())));
        router.get(PREFIX + "/public/console/games/{publicId}", Router.Kind.PUBLIC, RateLimiter.Limit.PUBLIC_READ, this::consoleGame);
        router.param("detailsId", id -> !id.isEmpty());
        router.get(PREFIX + "/public/games/{detailsId}", Router.Kind.PUBLIC, RateLimiter.Limit.PUBLIC_READ, this::game);
        router.get(PREFIX + "/health", Router.Kind.PUBLIC, RateLimiter.Limit.PUBLIC_READ, r -> only(r, Set.of(), this::health));
    }

    /** Free-game stores with a list: real launchers, not console news. */
    static Optional<FreebieStore> freeStore(String id) { return FreebieStore.byId(id).filter(s -> !s.news()); }

    static Optional<DealStore> dealStore(String choice) { return DealStore.byChoice(choice).filter(s -> s.choice.equals(choice)); }

    ApiResponse free(ApiRequest r) {
        return only(r, Set.of("store"), () -> {
            Optional<String> raw = r.query("store");
            Optional<FreebieStore> store = raw.flatMap(PublicReads::freeStore);
            if (raw.isPresent() && store.isEmpty()) return ApiErrors.badRequest("store must be a free-game store id, such as epic or steam.");
            return ok(free(store));
        });
    }

    ApiResponse deals(ApiRequest r) {
        return only(r, Set.of("store", "limit"), () -> {
            Optional<String> rawStore = r.query("store");
            Optional<DealStore> store = rawStore.flatMap(PublicReads::dealStore);
            if (rawStore.isPresent() && store.isEmpty()) return ApiErrors.badRequest("store must be a deals store id, such as steam or gog.");
            int limit = DEFAULT_LIMIT;
            Optional<String> rawLimit = r.query("limit");
            if (rawLimit.isPresent()) {
                if (!rawLimit.get().matches("[0-9]{1,3}")) return ApiErrors.badRequest("limit must be a number from 1 to " + MAX_LIMIT + ".");
                limit = Integer.parseInt(rawLimit.get());
                if (limit < 1 || limit > MAX_LIMIT) return ApiErrors.badRequest("limit must be a number from 1 to " + MAX_LIMIT + ".");
            }
            return ok(deals(store, limit));
        });
    }

    FreeDto free(Optional<FreebieStore> store) {
        var games = data.free().stream().filter(f -> store.isEmpty() || f.store() == store.get())
                .map(f -> game(f, false)).filter(g -> g.claimUrl() != null).toList();
        Optional<Instant> updated = data.freeUpdatedAt();
        return new FreeDto(time(updated), updated.isEmpty(), games);
    }

    /** One free game. An ended one has no claim or checkout link. */
    static FreeGameDto game(PublicData.PublicFreebie f, boolean ended) {
        var page = f.page();
        var access = page.access();
        return new FreeGameDto(f.id(), f.title(), new FreeStoreDto(f.store().id(), f.store().label(),
                f.store().iconUrl().flatMap(PublicReads::link).orElse(null)), section(f.store().section()), f.platforms(),
                f.worth().orElse(null), time(f.endsAt()), f.endEstimated(), f.image().flatMap(PublicReads::link).orElse(null),
                ended ? null : link(f.claim()).orElse(null), f.horror(), f.detailsId().orElse(null), f.genres(),
                f.extra().popularity().orElse(null), f.extra().postTitle().isEmpty() ? f.title() : f.extra().postTitle(),
                f.extra().description(), new RegionsDto(f.extra().blocked(), f.extra().only()),
                ended ? null : f.extra().checkout().flatMap(PublicReads::link).orElse(null), time(f.extra().postedAt()), f.extra().bonus(),
                f.extra().keyGiveaway(), f.extra().poweredBy(),
                f.extra().rating().map(x -> new RatingDto(x.percent(), x.reviews(), x.label())).orElse(null),
                f.extra().mobile().stream().map(m -> new MobileDto(m.store().id(), m.label(), m.store().iconUrl().flatMap(PublicReads::link).orElse(null),
                        m.page().toString(), m.endsAt().toString(), new RegionsDto(m.blocked(), m.only()))).toList(),
                media(f.extra().art()), page.publicId().orElse(null),
                new AccessDto(access.kind(), access.service().map(s -> new ServiceDto(s.id(), s.name())).orElse(null), time(access.until())),
                page.mature().map(MatureLevelDto::new).orElse(null), !ended && page.claimSponsored(),
                page.repeat().map(x -> new RepeatDto(new ServiceDto(x.store().id(), x.store().label()), time(x.endedAt()))).orElse(null));
    }

    ApiResponse freePage(ApiRequest r) {
        return only(r, Set.of(), () -> {
            String id = r.param("publicId").orElse("");
            Optional<PublicData.FreePage> page;
            try {
                page = data.freePage(id);
            } catch (RuntimeException unread) {
                return ApiErrors.unavailable();
            }
            return page.<ApiResponse>map(p -> ok(freePage(p))).orElseGet(ApiErrors::notFound);
        });
    }

    /**
     * Contract v6. {@code others}: the same game free now in other stores, each with its own page. Details as on
     * {@code /public/games}, so an adult-only game's descriptions are left out there too.
     */
    FreePageDto freePage(PublicData.FreePage p) {
        var g = p.game();
        String name = SteamRatings.normalize(g.title());
        var others = name.isEmpty() ? List.<FreeGameDto>of() : data.free().stream()
                .filter(o -> !o.id().equals(g.id()) && o.store() != g.store() && o.page().publicId().isPresent()
                        && SteamRatings.normalize(o.title()).equals(name))
                .map(o -> game(o, false)).filter(o -> o.claimUrl() != null).toList();
        GameDto details = g.detailsId().flatMap(data::details).map(PublicReads::game).orElse(null);
        return new FreePageDto(game(g, p.ended()), p.ended() ? "ended" : "live", time(p.endedAt()), p.kind(), slug(g.title()), details, others);
    }

    /** The name part of a page address: lowercase letters and digits joined by hyphens, at most 60; "game" when none is left. ™ ® © ℠ are dropped, not spelled out. */
    static String slug(String title) {
        String plain = java.text.Normalizer.normalize(title == null ? "" : title.replaceAll("[\u2122\u00AE\u00A9\u2120]", ""), java.text.Normalizer.Form.NFKD).replaceAll("\\p{M}+", "")
                .toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]+", "-").replaceAll("^-+|-+$", "");
        if (plain.length() > 60) plain = plain.substring(0, 60).replaceAll("-[^-]*$", "").replaceAll("-+$", "");
        return plain.isEmpty() ? "game" : plain;
    }

    DealsDto deals(Optional<DealStore> store, int limit) {
        var deals = data.deals(store).stream()
                .map(d -> new DealDto(d.id(), d.title(), new DealStoreDto(d.store().choice, d.store().label), d.priceCents(), d.normalCents(),
                        d.percentOff(), d.rating(), time(d.endsAt()), link(d.url()).orElse(null), d.detailsId().orElse(null), d.genres(),
                        d.image().flatMap(MediaHosts::allowed).orElse(null), d.popularity().orElse(null), data.consoleGameId(d.id()).orElse(null)))
                .filter(d -> d.url() != null).limit(limit).toList();
        Optional<Instant> updated = data.dealsUpdatedAt();
        return new DealsDto(time(updated), updated.isEmpty(), "USD", deals);
    }

    ApiResponse game(ApiRequest r) {
        return only(r, Set.of(), () -> {
            String id = r.param("detailsId").orElse("");
            if (!GameDetails.ID.matcher(id).matches())
                return ApiErrors.badRequest("detailsId must look like steam:1145360 (a known store, a colon, then letters, digits or . _ : -).");
            return data.details(id).<ApiResponse>map(d -> ok(game(d))).orElseGet(ApiErrors::notFound);
        });
    }

    /** Section 6.6. Every URL is checked again here: https, and media on the allowlist. */
    static GameDto game(GameDetails d) {
        String level = d.mature().level().orElse(null);
        boolean adult = "adult".equals(level);
        var shots = d.screenshots().stream().filter(s -> MediaHosts.allowed(s.thumb()).isPresent() && MediaHosts.allowed(s.full()).isPresent())
                .map(s -> new ScreenshotDto(s.thumb(), s.full())).toList();
        TrailerDto trailer = d.trailer() == null ? null : new TrailerDto(media(d.trailer().poster()), media(d.trailer().mp4()),
                media(d.trailer().webm()), media(d.trailer().hls()));
        if (trailer != null && trailer.poster() == null && trailer.mp4() == null && trailer.webm() == null && trailer.hls() == null) trailer = null;
        ReviewsDto reviews = d.reviews() == null ? null : new ReviewsDto(d.reviews().percent(), d.reviews().count(), d.reviews().summary());
        // Adult-only games: never the store's sexual-content descriptions (contract v6).
        return new GameDto(d.id(), d.title(), d.source(), d.updatedAt().toString(), adult ? "" : d.shortDescription(), adult ? List.of() : d.about(), d.genres(), d.tags(),
                d.developers(), d.publishers(), d.releaseDate(), d.releaseText(), d.platforms(), shots, trailer, reviews,
                new MatureDto(d.mature().violence(), d.mature().sexual(), d.mature().horror(), level),
                new LanguagesDto(d.languages().shown(), d.languages().more()), d.controller(),
                new LinksDto(d.links().store() == null ? null : link(d.links().store()).orElse(null)));
    }

    private static List<String> media(List<String> urls) { return urls.stream().map(MediaHosts::allowed).flatMap(Optional::stream).limit(4).toList(); }

    /** Contract v2. Pictures only from the media allowlist, links only https. */
    ConsoleDto console() {
        var now = data.console();
        PsPlusDto ps = now.flatMap(ConsoleCurrent::psPlus).map(p -> new PsPlusDto(p.month(), p.from().map(Object::toString).orElse(null),
                p.until().map(Object::toString).orElse(null), link(p.link()).orElse(null), p.image().flatMap(MediaHosts::allowed).orElse(null),
                p.games().stream().map(g -> new PsGameDto(DetailsText.line(g.name(), 200), g.platforms(), g.image().flatMap(MediaHosts::allowed).orElse(null),
                        g.blurb().map(b -> DetailsText.line(b, 300)).filter(b -> !b.isEmpty()).orElse(null), link(g.link()).orElse(null))).toList())).orElse(null);
        List<GamePassDto> gp = now.map(ConsoleCurrent::gamePass).orElse(List.of()).stream().map(g -> new GamePassDto(g.id(), DetailsText.line(g.title(), 200),
                g.image().flatMap(MediaHosts::allowed).orElse(null), g.genre().map(x -> DetailsText.line(x, 60)).filter(x -> !x.isEmpty()).orElse(null),
                link(g.link()).orElse(null), g.addedAt().toString())).filter(g -> g.url() != null).toList();
        var page = data.consolePage().orElse(org.bunnys.bunnynexus.consoles.ConsolePage.EMPTY);
        return new ConsoleDto(time(data.consoleUpdatedAt()), now.isEmpty(), ps, gp,
                page.sources().stream().map(st -> new SourceDto(st.id(), DetailsText.line(st.label(), 80), time(st.lastSuccess()), st.stale())).toList(),
                new PlayStationDto(page.psPlus().stream().map(this::tier).toList(), items(page, "PlayStation"), consoleDeals(DealStore.PLAYSTATION)),
                new XboxDto(shelves(page), page.freePlayDays().map(this::freePlayDays).orElse(null), items(page, "Xbox"), consoleDeals(DealStore.XBOX)),
                // Switch shows only owner-reviewed items, and there are none yet.
                new SwitchDto(List.of()),
                data.switchNews().stream().map(PublicReads::switchNews).filter(n -> n.url() != null).toList());
    }

    static SwitchNewsDto switchNews(org.bunnys.bunnynexus.nintendo.SwitchNewsStore.Item i) {
        String until = i.until().map(d -> d.plusDays(1).atStartOfDay(java.time.ZoneOffset.UTC).toInstant().toString()).orElse(null);
        return new SwitchNewsDto(i.id(), DetailsText.line(i.shownTitle(), 150), link(i.link()).orElse(null), i.type().id,
                DetailsText.line(i.shownLabel(), 60), until);
    }

    static final int CONSOLE_DEALS = 12;
    private static final AccessDto GAME_PASS = new AccessDto("subscription", new ServiceDto("game-pass", "Game Pass"), null);

    private TierDto tier(org.bunnys.bunnynexus.consoles.ConsolePage.PsTier t) {
        var access = new AccessDto("subscription", new ServiceDto("ps-plus-" + t.tier().id, t.tier().service), null);
        return new TierDto(t.tier().id, DetailsText.line(t.month(), 40), t.from().map(Object::toString).orElse(null), t.until().map(Object::toString).orElse(null),
                link(t.link()).orElse(null), t.games().stream().map(g -> new TierGameDto(DetailsText.line(g.name(), 200), g.platforms(),
                        g.image().flatMap(MediaHosts::allowed).orElse(null), g.blurb().map(b -> DetailsText.line(b, 300)).filter(b -> !b.isEmpty()).orElse(null),
                        link(g.link()).orElse(null), access, data.psPlusGameId(g.name()).orElse(null))).toList());
    }

    /** Items listed for {@code platform} (an item on several platforms shows under each). */
    private static List<ItemDto> items(org.bunnys.bunnynexus.consoles.ConsolePage page, String platform) {
        return page.items().stream().filter(i -> i.platforms().contains(platform)).map(i -> new ItemDto(i.id(), DetailsText.line(i.title(), 200), i.platforms(),
                time(i.ends()), i.image().flatMap(MediaHosts::allowed).orElse(null), link(i.link()).orElse(null),
                new AccessDto("unknown", null, time(i.ends())))).filter(i -> i.url() != null).toList();
    }

    private ShelvesDto shelves(org.bunnys.bunnynexus.consoles.ConsolePage page) {
        return new ShelvesDto(
                page.leaving().stream().map(s -> new LeavingDto(s.game().id(), DetailsText.line(s.game().title(), 200), image(s), cover(s), genre(s), s.game().link(),
                        s.date().map(Object::toString).orElse(null), GAME_PASS, xboxPage(s.game().id()))).toList(),
                page.coming().stream().map(s -> new ComingDto(s.game().id(), DetailsText.line(s.game().title(), 200), image(s), cover(s), genre(s), s.game().link(),
                        s.date().map(Object::toString).orElse(null), GAME_PASS, xboxPage(s.game().id()))).toList(),
                page.added().stream().map(s -> new AddedDto(s.game().id(), DetailsText.line(s.game().title(), 200), image(s), cover(s), genre(s), s.game().link(),
                        time(s.addedAt()), GAME_PASS, xboxPage(s.game().id()))).toList());
    }

    private String xboxPage(String productId) { return data.consoleGameId("xbox:" + productId).orElse(null); }

    private static String image(org.bunnys.bunnynexus.consoles.ConsolePage.Shelved s) { return s.game().image().flatMap(MediaHosts::allowed).orElse(null); }

    /** Portrait box art for small tiles; null when the store has none. */
    private static String cover(org.bunnys.bunnynexus.consoles.ConsolePage.Shelved s) { return s.game().cover().flatMap(MediaHosts::allowed).orElse(null); }

    private static String genre(org.bunnys.bunnynexus.consoles.ConsolePage.Shelved s) {
        return s.game().genre().map(x -> DetailsText.line(x, 60)).filter(x -> !x.isEmpty()).orElse(null);
    }

    /**
     * Games that need a Game Pass plan are a trial with that plan as the service ("With Game Pass Essential"); games
     * anyone can play are a trial with no service ("Free to try until …").
     */
    private FreePlayDaysDto freePlayDays(org.bunnys.bunnynexus.consoles.FreePlayDays.Week w) {
        String url = w.xboxWire().or(w::pureXbox).flatMap(PublicReads::link).orElse(null);
        String backup = w.xboxWire().isPresent() ? w.pureXbox().flatMap(PublicReads::link).orElse(null) : null;
        return new FreePlayDaysDto(w.from().toString(), w.until().toString(), url, backup, w.games().stream().map(g -> new FreePlayGameDto(
                // The game's own store page when the post links one, else the post.
                DetailsText.line(g.title(), 200), g.productId().map(id -> "https://www.xbox.com/en-US/games/store/x/" + id).orElse(url),
                g.image().flatMap(MediaHosts::allowed).orElse(null), g.until().toString(), g.exact(), new AccessDto("trial",
                g.gamePass().map(plan -> new ServiceDto("game-pass-" + plan.toLowerCase(Locale.ROOT), "Game Pass " + plan)).orElse(null),
                g.until().toString()), g.productId().map(this::xboxPage).orElse(null))).toList());
    }

    // ---- contract v9: console game pages ----

    ApiResponse consoleGame(ApiRequest r) {
        return only(r, Set.of(), () -> {
            String id = r.param("publicId").orElse("");
            Optional<org.bunnys.bunnynexus.consolegames.ConsoleGameStore.Game> game;
            try {
                game = data.consoleGame(id);
            } catch (RuntimeException unread) {
                return ApiErrors.unavailable();
            }
            return game.<ApiResponse>map(g -> ok(consoleGame(g))).orElseGet(ApiErrors::notFound);
        });
    }

    /**
     * One console game, listed or gone. The rating level comes from the store's ESRB rating ({@code AO} adult, {@code M}
     * mature); adult-only games never show the store's description, as in contract v6.
     */
    static ConsoleGameDto consoleGame(org.bunnys.bunnynexus.consolegames.ConsoleGameStore.Game g) {
        Optional<String> level = org.bunnys.bunnynexus.consolegames.ConsoleGameDetails.level(g.esrb());
        boolean adult = level.filter("adult"::equals).isPresent();
        GameDto details = g.details().map(PublicReads::game).map(d -> new GameDto(d.id(), d.title(), d.source(), d.updatedAt(),
                adult ? "" : d.shortDescription(), adult ? List.of() : d.about(), d.genres(), d.tags(), d.developers(), d.publishers(), d.releaseDate(),
                d.releaseText(), d.platforms(), d.screenshots(), d.trailer(), d.reviews(),
                new MatureDto(d.mature().violence(), d.mature().sexual(), d.mature().horror(), level.orElse(null)), d.languages(), d.controller(), d.links()))
                .orElse(null);
        String title = DetailsText.line(g.title(), 200);
        return new ConsoleGameDto(g.publicId(), slug(title), g.platform().id, g.productId(), title,
                // The store's own wide art (sharp, and not one of the screenshots), else the card's picture.
                g.details().flatMap(x -> x.art().stream().map(MediaHosts::allowed).flatMap(Optional::stream).findFirst()).or(() -> g.image().flatMap(MediaHosts::allowed)).orElse(null),
                g.storeUrl().flatMap(PublicReads::link).orElse(null), g.gone() ? "gone" : "listed", time(g.goneAt()),
                g.ways().stream().map(PublicReads::way).toList(), g.rating().map(x -> new StoreRatingDto(x.stars(), x.count())).orElse(null),
                g.esrb().orElse(null), level.filter(l -> l.equals("mature") || l.equals("adult")).map(MatureLevelDto::new).orElse(null), details);
    }

    static ConsoleWayDto way(org.bunnys.bunnynexus.consolegames.ConsoleWay w) {
        boolean deal = w.kind() == org.bunnys.bunnynexus.consolegames.ConsoleWay.Kind.DEAL;
        return new ConsoleWayDto(w.kind().id, w.service().map(s -> new ServiceDto(s.id(), s.label())).orElse(null), w.day().map(Object::toString).orElse(null),
                time(w.until()), deal ? w.saleCents() : null, deal ? w.normalCents() : null, deal ? w.percentOff() : null);
    }


    /**
     * The platform's best deals, as {@code /public/deals} lists them. Prices that need a membership are left out
     * when the store is read, so no console deal carries {@code access} yet.
     */
    private List<DealDto> consoleDeals(DealStore store) { return deals(Optional.of(store), CONSOLE_DEALS).deals(); }

    private static String media(String url) { return url == null ? null : MediaHosts.allowed(url).orElse(null); }

    StatsDto stats() {
        var s = data.stats();
        return new StatsDto(s.servers(), s.members(), new MonthDto(s.monthGames(), s.monthWorth()));
    }

    CommandsDto commands() {
        return new CommandsDto(commands.stream().map(c -> new CommandDto(c.usage(), c.description())).toList());
    }

    ApiResponse health() {
        Health.Status status = health.get();
        return ApiResponse.json(status.healthy() ? 200 : 503, Json.bytes(new HealthDto(status.discord(), status.mongo())));
    }

    /** {@code major-pc}, {@code other-pc}, {@code console}, {@code mobile}. */
    static String section(FreebieSection section) { return section.name().toLowerCase(Locale.ROOT).replace('_', '-'); }

    private static ApiResponse only(ApiRequest r, Set<String> allowed, Supplier<ApiResponse> answer) {
        Optional<String> unexpected = r.unexpectedQuery(allowed);
        if (unexpected.isPresent())
            return ApiErrors.badRequest(allowed.contains(unexpected.get()) ? unexpected.get() + " may be given once."
                    : "Unknown query parameter " + printable(unexpected.get()) + ".");
        return answer.get();
    }

    /** A query name echoed in an error: letters, digits and a few signs only, at most 40. */
    private static String printable(String name) {
        String kept = name.replaceAll("[^A-Za-z0-9_.-]", "?");
        return kept.length() > 40 ? kept.substring(0, 40) + "…" : kept;
    }

    private static ApiResponse ok(Object dto) { return ApiResponse.json(200, Json.bytes(dto)).caching(ApiResponse.Caching.PUBLIC); }

    static String time(Optional<Instant> at) { return at.map(Instant::toString).orElse(null); }

    /** Section 6.2: every URL in a DTO is absolute https, or it is left out. */
    private static Optional<String> link(URI uri) { return PublicMapping.https(uri).map(URI::toString); }

    private static Optional<String> link(String url) {
        try {
            return link(new URI(url));
        } catch (java.net.URISyntaxException e) {
            return Optional.empty();
        }
    }
}
