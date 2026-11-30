package org.bunnys.bunnynexus.web;

import org.bunnys.bunnynexus.deals.DealStore;
import org.bunnys.bunnynexus.freebies.FreebieInvite;
import org.bunnys.bunnynexus.freebies.FreebieStore;

import java.net.URI;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.bunnys.bunnynexus.web.Html.*;

/**
 * The public pages (section 5.1). Each page is rendered once per {@link SiteData#version()} through the
 * {@link PageCache}; every value from outside the source code goes through {@link Html#text} or {@link Html#url}.
 */
final class Pages {
    /** Ids in {@code /go/free/{id}} and {@code /go/deal/{id}}: what the bot's own ids look like ({@code epic:abc}, {@code steam:123}). */
    static final Pattern ID = Pattern.compile("[A-Za-z0-9:_.-]{1,100}");
    static final int TITLE_MAX = 200;
    static final int HOME_STRIP = 6;
    private static final Pattern EMOJI = Pattern.compile("<a?:\\w+:(\\d{1,20})>");
    private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("EEE d MMM, HH:mm 'UTC'", Locale.ENGLISH).withZone(ZoneOffset.UTC);

    /** Counts a {@code /go/*} click (section 11): kind is "free" or "deal", store is the store id. */
    interface Clicks { void click(String kind, String store); }

    private final WebConfig config;
    private final Layout layout;
    private final SiteData data;
    private final PageCache cache;
    private final List<CommandList.Entry> commands;
    private final Clicks clicks;

    Pages(WebConfig config, Layout layout, SiteData data, PageCache cache, List<CommandList.Entry> commands, Clicks clicks) {
        this.config = config;
        this.layout = layout;
        this.data = data;
        this.cache = cache;
        this.commands = List.copyOf(commands);
        this.clicks = clicks;
    }

    /** Free-game stores with a page: real launchers, not console news. */
    static boolean freeStore(String id) { return FreebieStore.byId(id).filter(s -> !s.news()).isPresent(); }

    static boolean dealStore(String choice) { return DealStore.byChoice(choice).filter(s -> s.choice.equals(choice)).isPresent(); }

    void register(Router router) {
        router.param("freeStore", Pages::freeStore)
                .param("dealStore", Pages::dealStore)
                .param("id", id -> ID.matcher(id).matches());
        router.get("/", Router.RouteClass.PAGE, r -> cached("/", "", this::home));
        router.get("/free-games", Router.RouteClass.PAGE, r -> cached("/free-games", "", () -> freeGames(Optional.empty())));
        router.get("/free-games/{freeStore}", Router.RouteClass.PAGE, r -> {
            String store = r.param("freeStore").orElseThrow();
            return cached("/free-games/{store}", store, () -> freeGames(FreebieStore.byId(store)));
        });
        router.get("/deals", Router.RouteClass.PAGE, r -> cached("/deals", "", () -> deals(Optional.empty())));
        router.get("/deals/{dealStore}", Router.RouteClass.PAGE, r -> {
            String store = r.param("dealStore").orElseThrow();
            return cached("/deals/{store}", store, () -> deals(DealStore.byChoice(store)));
        });
        router.get("/commands", Router.RouteClass.PAGE, r -> cached("/commands", "", this::commands));
        router.get("/privacy", Router.RouteClass.PAGE, r -> cached("/privacy", "", this::privacy));
        router.get("/terms", Router.RouteClass.PAGE, r -> cached("/terms", "", this::terms));
        router.get("/robots.txt", Router.RouteClass.PAGE, r -> cached("/robots.txt", "", this::robots));
        router.get("/sitemap.xml", Router.RouteClass.PAGE, r -> cached("/sitemap.xml", "", this::sitemap));
        router.get("/go/free/{id}", Router.RouteClass.PAGE, r -> goFree(r.param("id").orElseThrow()));
        router.get("/go/deal/{id}", Router.RouteClass.PAGE, r -> goDeal(r.param("id").orElseThrow()));
        router.get("/invite", Router.RouteClass.PAGE, r -> invite());
        router.get("/support", Router.RouteClass.PAGE, r -> external(FreebieInvite.serverUrl()));
        router.get("/vote", Router.RouteClass.PAGE, r -> external(FreebieInvite.VOTE));
    }

    private WebResponse cached(String route, String variant, java.util.function.Supplier<WebResponse> render) {
        return cache.get(new PageCache.Key(route, variant, data.version()), render);
    }

    private WebResponse page(Layout.Meta meta, Node... main) { return WebResponse.html(200, layout.page(meta, main)); }

    // ---- home ----

    WebResponse home() {
        var stats = data.stats();
        var free = data.free();
        List<SiteData.PublicFreebie> strip = free.stream()
                .sorted(Comparator.comparing((SiteData.PublicFreebie f) -> f.image().isEmpty()).thenComparing(f -> -worthCents(f.worth())))
                .limit(HOME_STRIP).toList();
        var main = new ArrayList<Node>();
        main.add(el("h1").text("Free games and good deals, posted to your Discord server"));
        main.add(el("p").cls("lead").text("BunnyNexus watches Epic, Steam, GOG, consoles and more, and posts every free game the moment it "
                + "goes live, plus the best discounts on games players love. Pick the stores, the channel and who gets pinged."));
        main.add(el("div").cls("actions").add(
                el("a").cls("button").attr("href", url("/invite").orElseThrow()).text("Add BunnyNexus to Discord"),
                el("a").cls("button secondary").attr("href", url("/support").orElseThrow()).text("Join the support server")));
        var list = el("ul").cls("stats");
        if (stats.servers() > 0) list.add(el("li").add(el("strong").text(number(stats.servers())), text("servers use it")));
        if (stats.monthGames() > 0) {
            list.add(el("li").add(el("strong").text(number(stats.monthGames())), text("free games in the last 30 days")));
            list.add(el("li").add(el("strong").text(stats.monthWorth()), text("worth of games, free")));
        }
        main.add(list);
        main.add(el("h2").text("Free right now"));
        if (strip.isEmpty()) main.add(emptyFree(Optional.empty()));
        else main.add(el("ul").cls("cards").add(strip.stream().map(this::freeCard).toList()));
        main.add(el("p").add(Layout.link("/free-games", "See all free games"), DOT, Layout.link("/deals", "See today's deals")));
        return page(new Layout.Meta(Layout.SITE_NAME, "Free games and good game deals, posted to your Discord server by BunnyNexus.", "/",
                strip.stream().flatMap(f -> f.image().stream()).findFirst().flatMap(Html::url), ""), main.toArray(Node[]::new));
    }

    // ---- free games ----

    WebResponse freeGames(Optional<FreebieStore> store) {
        List<SiteData.PublicFreebie> all = data.free();
        List<SiteData.PublicFreebie> shown = store.map(s -> all.stream().filter(f -> f.store() == s).toList()).orElse(all);
        String name = store.map(FreebieStore::label).orElse("");
        String title = store.map(s -> "Free " + s.label() + " games").orElse("Free games right now");
        var main = new ArrayList<Node>();
        main.add(el("h1").text(title));
        main.add(el("p").cls("lead").text(store.isPresent()
                ? "Games you can keep for free on " + name + " right now, checked and approved before they are listed."
                : "Every game you can claim for free right now, checked and approved before it is listed. Claim it before it ends and it is yours to keep."));
        main.add(updated(data.freeUpdatedAt()));
        main.add(storeFilters(all, store));
        if (shown.isEmpty()) {
            main.add(emptyFree(store));
        } else if (store.isPresent()) {
            main.add(el("ul").cls("cards").add(shown.stream().map(this::freeCard).toList()));
        } else {
            Map<FreebieStore, List<SiteData.PublicFreebie>> byStore = new LinkedHashMap<>();
            for (var f : shown) byStore.computeIfAbsent(f.store(), k -> new ArrayList<>()).add(f);
            byStore.forEach((s, games) -> main.add(el("section").cls("store-group").add(
                    el("h2").add(storeIcon(s.badge()), Layout.link("/free-games/" + s.id(), s.label())),
                    el("ul").cls("cards").add(games.stream().map(this::freeCard).toList()))));
        }
        main.add(el("p").cls("muted small").text("Get these in your server automatically: add BunnyNexus and run /free-games setup."));
        String path = store.map(s -> "/free-games/" + s.id()).orElse("/free-games");
        String description = shown.isEmpty() ? title + "." : title + ": " + shown.size() + (shown.size() == 1 ? " game" : " games") + " free to keep right now.";
        return page(new Layout.Meta(title, description, path, shown.stream().flatMap(f -> f.image().stream()).findFirst().flatMap(Html::url),
                "/free-games"), main.toArray(Node[]::new));
    }

    private Node emptyFree(Optional<FreebieStore> store) {
        if (data.freeUpdatedAt().isEmpty()) return el("p").cls("notice").text("Loading, check back in a minute.");
        return el("p").cls("notice").text(store.map(s -> "No free " + s.label() + " games right now. New ones appear here as soon as they go live.")
                .orElse("No free games right now. New ones appear here as soon as they go live."));
    }

    private Element storeFilters(List<SiteData.PublicFreebie> all, Optional<FreebieStore> current) {
        var stores = new TreeSet<FreebieStore>();
        all.forEach(f -> stores.add(f.store()));
        current.ifPresent(stores::add);
        var list = el("ul").cls("filters");
        list.add(filter("/free-games", "All", current.isEmpty()));
        for (FreebieStore s : stores) list.add(filter("/free-games/" + s.id(), s.label(), current.equals(Optional.of(s))));
        return el("nav").attr("aria-label", "Stores").add(list);
    }

    private static Element filter(String path, String label, boolean selected) {
        var a = el("a").attr("href", url(path).orElseThrow()).text(label);
        if (selected) a.attr("aria-current", "page");
        return el("li").add(a);
    }

    private Element freeCard(SiteData.PublicFreebie f) {
        var card = el("li").cls("card");
        f.image().flatMap(Html::url).ifPresent(img -> card.add(el("img").cls("art").attr("src", img).attr("alt", shorten(f.title(), TITLE_MAX))
                .attr("loading", "lazy").attr("width", "460").attr("height", "215")));
        var body = el("div").cls("body");
        body.add(el("h3").add(text(f.title(), TITLE_MAX)));
        body.add(el("div").cls("store").add(storeIcon(f.store().badge()), text(f.store().label())));
        var price = el("div").cls("price").text("Free");
        f.worth().ifPresent(w -> price.add(el("s").add(text(w, 20))));
        body.add(price);
        body.add(el("div").cls("muted small").add(ends(f.endsAt(), f.endEstimated())));
        Optional<SafeUrl> claim = ID.matcher(f.id()).matches() ? url("/go/free/" + f.id()) : url(f.claim());
        var actions = el("div").cls("actions");
        claim.ifPresent(c -> actions.add(el("a").cls("button").attr("href", c).attr("rel", "nofollow").text("Claim")));
        f.page().flatMap(Html::url).ifPresent(p -> actions.add(el("a").cls("button secondary").attr("href", p)
                .attr("rel", "nofollow noopener").text("Details")));
        body.add(actions);
        return card.add(body);
    }

    // ---- deals ----

    WebResponse deals(Optional<DealStore> store) {
        List<SiteData.PublicDeal> deals = data.deals(store);
        String title = store.map(s -> s.label + " deals").orElse("Game deals");
        var main = new ArrayList<Node>();
        main.add(el("h1").text(title));
        main.add(el("p").cls("lead").text("Big discounts on games players rate highly, ranked the same way as /deals in Discord. "
                + "Prices are the stores' own US prices."));
        main.add(updated(data.dealsUpdatedAt()));
        var list = el("ul").cls("filters");
        list.add(filter("/deals", "All", store.isEmpty()));
        for (DealStore s : DealStore.values()) list.add(filter("/deals/" + s.choice, s.label, store.equals(Optional.of(s))));
        main.add(el("nav").attr("aria-label", "Stores").add(list));
        if (deals.isEmpty()) {
            main.add(el("p").cls("notice").text(data.dealsUpdatedAt().isEmpty()
                    ? "Deals are being refreshed. Check back in a few minutes."
                    : "No deals here right now. Check the other stores."));
        } else {
            main.add(el("ul").cls("cards").add(deals.stream().map(this::dealCard).toList()));
        }
        String path = store.map(s -> "/deals/" + s.choice).orElse("/deals");
        return page(new Layout.Meta(title, title + ": big discounts on well-rated games, refreshed every day.", path, Optional.empty(), "/deals"),
                main.toArray(Node[]::new));
    }

    private Element dealCard(SiteData.PublicDeal d) {
        var body = el("div").cls("body");
        body.add(el("h3").add(text(d.title(), TITLE_MAX)));
        body.add(el("div").cls("store").add(d.store().emoji.map(Pages::storeIcon).orElse(of()), text(d.store().label)));
        body.add(el("div").cls("price").add(text(money(d.priceCents())), el("del").text(money(d.normalCents())),
                text(" −" + d.percentOff() + "%")));
        body.add(el("div").cls("muted small").text(d.rating()));
        body.add(el("div").cls("muted small").add(d.endsAt().isPresent() ? ends(d.endsAt(), false) : text("End date not given by the store")));
        if (d.lowest()) body.add(el("div").cls("small").add(el("strong").text("Lowest price we've seen")));
        Optional<SafeUrl> link = ID.matcher(d.id()).matches() ? url("/go/deal/" + d.id()) : url(d.url());
        var actions = el("div").cls("actions");
        link.ifPresent(l -> actions.add(el("a").cls("button").attr("href", l).attr("rel", "nofollow").text("View on " + d.store().label)));
        body.add(actions);
        return el("li").cls("card").add(body);
    }

    // ---- commands, legal ----

    WebResponse commands() {
        var list = el("ul").cls("commands");
        for (var c : commands) list.add(el("li").add(el("code").text(c.usage()), text(" — "), text(c.description(), 300)));
        return page(new Layout.Meta("Commands", "Every BunnyNexus slash command and what it does.", "/commands", Optional.empty(), "/commands"),
                el("h1").text("Commands"),
                el("p").cls("lead").text("Type / in any channel where BunnyNexus is to see these. Server setup needs the Manage Server permission."),
                commands.isEmpty() ? el("p").cls("notice").text("The command list is loading.") : list);
    }

    WebResponse privacy() {
        return page(new Layout.Meta("Privacy policy", "What BunnyNexus and its website store, and how to remove it.", "/privacy", Optional.empty(), ""),
                el("div").cls("prose").add(
                        el("h1").text("Privacy policy"),
                        el("p").text("This page explains what the BunnyNexus Discord bot and this website keep, why, and how to have it removed."),
                        el("h2").text("What the bot stores"),
                        el("ul").add(
                                li("Server settings: the server, channel and role IDs you choose for free-game alerts, role pickers, channel pings and the deals board."),
                                li("Per-user settings: free-game DM alerts, bump reminders, timers and study data, and how often you have seen a promotion."),
                                li("The IDs of the bot's own messages, so it can update or remove them.")),
                        el("h2").text("What this website adds"),
                        el("ul").add(
                                li("Page and click counts per hour, with no personal data: which pages were viewed and which store links were clicked."),
                                li("Your IP address, only in memory and only for a few minutes, to stop floods of requests. It is never written to disk or a database.")),
                        el("p").text("The website sets no cookies and has no login or tracking scripts."),
                        el("h2").text("What we never get"),
                        el("p").text("Your email address, your messages, server member lists, or your Discord password."),
                        el("h2").text("Removing your data"),
                        el("ul").add(
                                li("A server: remove the bot and its settings for that server are deleted."),
                                el("li").add(text("Your own settings: ask in the "), Layout.link("/support", "support server"),
                                        text(" and we will delete them."))),
                        el("p").cls("muted small").text("Questions? Ask in the support server.")));
    }

    WebResponse terms() {
        return page(new Layout.Meta("Terms of service", "The terms for using BunnyNexus and its website.", "/terms", Optional.empty(), ""),
                el("div").cls("prose").add(
                        el("h1").text("Terms of service"),
                        el("ul").add(
                                li("BunnyNexus and this website are provided as is, without warranty."),
                                li("Game prices and availability come from the stores and can change at any time. Always check the store before you buy or claim."),
                                li("Don't abuse the website, its API or the bot, for example by flooding them with requests."),
                                li("We may remove access for anyone who abuses the service.")),
                        el("p").add(text("Contact: the "), Layout.link("/support", "support server"), text("."))));
    }

    private static Element li(String text) { return el("li").text(text); }

    // ---- robots, sitemap ----

    WebResponse robots() {
        String body = "User-agent: *\nAllow: /\nDisallow: /go/\nDisallow: /api/\nSitemap: " + config.link("/sitemap.xml") + "\n";
        return WebResponse.text(200, body);
    }

    WebResponse sitemap() {
        List<String> paths = new ArrayList<>(List.of("/", "/free-games"));
        for (FreebieStore s : FreebieStore.values()) if (!s.news()) paths.add("/free-games/" + s.id());
        paths.add("/deals");
        for (DealStore s : DealStore.values()) paths.add("/deals/" + s.choice);
        paths.addAll(List.of("/commands", "/privacy", "/terms"));
        StringBuilder xml = new StringBuilder("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n<urlset xmlns=\"http://www.sitemaps.org/schemas/sitemap/0.9\">\n");
        for (String p : paths) xml.append("  <url><loc>").append(Html.escape(config.link(p))).append("</loc></url>\n");
        xml.append("</urlset>\n");
        return WebResponse.of(200, WebResponse.XML, xml.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8));
    }

    // ---- redirects ----

    /** Counts the click, then sends the visitor to the stored claim link. The target never comes from the request. */
    WebResponse goFree(String id) {
        for (var f : data.free())
            if (f.id().equals(id) && Pipeline.redirectable(f.claim())) {
                clicks.click("free", f.store().id());
                return WebResponse.redirect(302, f.claim().toASCIIString());
            }
        return notFound();
    }

    WebResponse goDeal(String id) {
        for (var d : data.deals(Optional.empty()))
            if (d.id().equals(id) && Pipeline.redirectable(d.url())) {
                clicks.click("deal", d.store().choice);
                return WebResponse.redirect(302, d.url().toASCIIString());
            }
        return notFound();
    }

    WebResponse invite() {
        return data.inviteUrl().map(URI::create).filter(Pipeline::redirectable)
                .map(u -> WebResponse.redirect(302, u.toASCIIString()).caching(WebResponse.Caching.NO_STORE))
                .orElseGet(() -> WebResponse.html(503, layout.page(new Layout.Meta("Starting up", "BunnyNexus is starting.", "/", Optional.empty(), ""),
                        el("h1").text("Starting up"), el("p").text("The bot is still connecting to Discord. Try again in a minute.")))
                        .caching(WebResponse.Caching.NO_STORE).header("Retry-After", "30"));
    }

    private static WebResponse external(String target) {
        URI uri = URI.create(target);
        if (!Pipeline.redirectable(uri)) return WebResponse.empty(404);
        return WebResponse.redirect(302, uri.toASCIIString());
    }

    private WebResponse notFound() {
        return WebResponse.html(404, layout.page(new Layout.Meta("Not found", "That game or deal has ended.", "/", Optional.empty(), ""),
                el("h1").text("Not found"),
                el("p").text("That game or deal has ended or never existed."),
                el("p").add(Layout.link("/free-games", "See the free games"), DOT, Layout.link("/deals", "See the deals"))))
                .caching(WebResponse.Caching.NO_STORE);
    }

    // ---- small parts ----

    private Node updated(Optional<Instant> at) {
        if (at.isEmpty()) return of();
        long minutes = Duration.between(at.get(), data.now()).toMinutes();
        String text = minutes < 1 ? "Updated just now" : minutes < 120 ? "Updated " + minutes + " min ago"
                : "Updated " + (minutes / 60) + " h ago";
        return el("p").cls("muted small").text(text);
    }

    private Node ends(Optional<Instant> end, boolean estimated) {
        if (end.isEmpty()) return text("No end date given");
        if (estimated) return text("End date not confirmed");
        Duration left = Duration.between(data.now(), end.get());
        String label;
        if (left.isNegative() || left.isZero()) label = "Ended";
        else if (left.toMinutes() < 60) label = "Ends in " + Math.max(1, left.toMinutes()) + " min";
        else if (left.toHours() < 48) label = "Ends in " + left.toHours() + " h";
        else label = "Ends in " + left.toDays() + " days";
        return of(text(label + " · "), el("time").attr("datetime", end.get().toString()).text(DAY.format(end.get())));
    }

    /** The bot's store emoji as an image from Discord's CDN (section 7.8); nothing for plain Unicode emoji. */
    static Node storeIcon(String emoji) {
        Matcher m = EMOJI.matcher(emoji == null ? "" : emoji);
        if (!m.matches()) return of();
        return url("https://cdn.discordapp.com/emojis/" + m.group(1) + ".webp?size=48")
                .<Node>map(u -> el("img").attr("src", u).attr("alt", "").attr("width", "18").attr("height", "18"))
                .orElse(of());
    }

    static String money(long cents) { return String.format(Locale.ROOT, "$%d.%02d", cents / 100, cents % 100); }

    private static String number(long n) { return String.format(Locale.ROOT, "%,d", n); }

    /** "$19.99" → 1999, for sorting only. */
    static long worthCents(Optional<String> worth) {
        if (worth.isEmpty()) return 0;
        Matcher m = Pattern.compile("\\$?([0-9]{1,5})(?:\\.([0-9]{2}))?").matcher(worth.get().strip());
        return m.matches() ? Long.parseLong(m.group(1)) * 100 + (m.group(2) == null ? 0 : Long.parseLong(m.group(2))) : 0;
    }
}
