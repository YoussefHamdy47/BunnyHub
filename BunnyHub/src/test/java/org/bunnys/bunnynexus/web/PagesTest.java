package org.bunnys.bunnynexus.web;

import org.bunnys.bunnynexus.deals.DealStore;
import org.bunnys.bunnynexus.freebies.FreebieStore;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import static org.bunnys.bunnynexus.web.TestRequests.*;
import static org.junit.jupiter.api.Assertions.*;

/** The public pages (section 5.1) through the whole pipeline, with fixed data and hostile titles. */
class PagesTest {
    static final String HOSTILE = "\"><img src=x onerror=alert(1)><script>alert(1)</script>";

    private final MutableClock clock = new MutableClock(Instant.parse("2026-11-28T12:00:00Z"));
    private final FakeSiteData data = new FakeSiteData(clock);
    private final List<String> clicks = new ArrayList<>();
    private Pipeline pipeline;

    @BeforeEach void setUp() throws Exception {
        Instant soon = clock.instant().plus(Duration.ofDays(3));
        data.free.add(FakeSiteData.game("epic:abc", "Celeste", FreebieStore.EPIC, "https://cdn.epic.example/celeste.jpg",
                "https://store.epicgames.com/p/celeste", soon));
        data.free.add(FakeSiteData.game("steam:42", HOSTILE, FreebieStore.STEAM, null, "https://store.steampowered.com/app/42",
                clock.instant().plus(Duration.ofHours(5))));
        data.deals.add(FakeSiteData.deal("steam:1174180", "Red Dead Redemption 2", DealStore.STEAM, "https://store.steampowered.com/app/1174180"));
        data.deals.add(FakeSiteData.deal("gog:1", HOSTILE, DealStore.GOG, "https://www.gog.com/game/x"));
        Assets assets = Assets.load();
        Layout layout = new Layout(CONFIG, assets);
        var parts = new WebSite.Parts(CONFIG, assets, layout, data, new PageCache(),
                List.of(new CommandList.Entry("/deals", "Good deals <b>now</b>"), new CommandList.Entry("/free-games setup", "Set up alerts")),
                (kind, store) -> clicks.add(kind + ":" + store), () -> true);
        pipeline = new Pipeline(CONFIG, WebSite.routes(parts), new RateLimiter(clock), new ClientIp(false, List.of()), new SiteErrors(layout),
                o -> {}, 8, Duration.ofSeconds(2), clock);
    }

    private WebResponse page(String path) {
        var r = pipeline.handle(get(path, "X-Real-IP", "203.0.113." + (path.hashCode() & 127)));
        assertSafe(r, path);
        return r;
    }

    static void assertSafe(WebResponse r, String what) {
        String body = r.bodyText();
        assertFalse(body.contains("<script>alert"), what);
        assertFalse(body.contains("<img src=x"), what);
        // Inside a real tag: escaped text never contains '<', so this only sees markup the server wrote.
        assertFalse(body.matches("(?s).*<[^>]*\\son[a-z]+=.*"), what + ": event handler attribute");
        PipelineTest.assertSecure(r, what);
    }

    @Test void homeShowsWhatTheBotDoesAndWhatIsFree() {
        var r = page("/");
        assertEquals(200, r.status());
        String body = r.bodyText();
        assertTrue(body.contains("Celeste"));
        assertTrue(body.contains("1,234"), "server count");
        assertTrue(body.contains("$312"));
        assertTrue(body.contains("href=\"/invite\""));
        assertTrue(body.contains("&quot;&gt;&lt;img src=x onerror=alert(1)&gt;"), "the hostile title is shown escaped");
        assertEquals("public, max-age=60, stale-while-revalidate=300", r.headerValue("Cache-Control"));
        assertEquals(WebResponse.HTML, r.headerValue("Content-Type"));
    }

    @Test void freeGamesAreGroupedByStoreWithClaimLinksThroughGo() {
        String body = page("/free-games").bodyText();
        assertTrue(body.indexOf("Epic Games Store") < body.indexOf(">Steam<"), "store order");
        assertTrue(body.contains("href=\"/go/free/epic:abc\""));
        assertTrue(body.contains("Ends in 3 days"));
        assertTrue(body.contains("Ends in 5 h"));
        assertTrue(body.contains("<time datetime=\"2026-12-01T12:00:00Z\">"));
        assertTrue(body.contains("Updated 3 min ago"));
        assertTrue(body.contains("content=\"https://cdn.epic.example/celeste.jpg\""), "og:image is the top game's art");
        assertTrue(body.contains("https://cdn.discordapp.com/emojis/824679104220626954.webp"), "the bot's Epic emoji");
        assertTrue(body.contains("alt=\"Celeste\""));
    }

    @Test void oneStorePage() {
        String body = page("/free-games/steam").bodyText();
        assertFalse(body.contains("Celeste"));
        assertTrue(body.contains("Free Steam games"));
        assertTrue(page("/free-games/gog").bodyText().contains("No free GOG games right now"));
        assertEquals(404, page("/free-games/psplus").status(), "console news has no store page");
        assertEquals(404, page("/free-games/nope").status());
        assertEquals(404, page("/free-games/Steam").status());
    }

    @Test void coldStartSaysLoadingWith200() {
        data.free.clear();
        data.freeUpdatedAt = Optional.empty();
        data.version++;
        var r = page("/free-games");
        assertEquals(200, r.status());
        assertTrue(r.bodyText().contains("Loading, check back in a minute"));
    }

    @Test void deals() {
        String body = page("/deals").bodyText();
        assertTrue(body.contains("Red Dead Redemption 2"));
        assertTrue(body.contains("$14.99"));
        assertTrue(body.contains("−75%"));
        assertTrue(body.contains("href=\"/go/deal/steam:1174180\""));
        assertFalse(page("/deals/gog").bodyText().contains("Red Dead"));
        assertEquals(404, page("/deals/Steam").status());
        data.deals.clear();
        data.dealsUpdatedAt = Optional.empty();
        data.version++;
        assertTrue(page("/deals").bodyText().contains("Deals are being refreshed"));
    }

    @Test void goRedirectsOnlyToStoredLinksAndCountsTheClick() {
        var r = page("/go/free/epic:abc?url=https://evil.example.com");
        assertEquals(302, r.status());
        assertEquals("https://store.epicgames.com/p/celeste", r.headerValue("Location"));
        assertEquals("no-store", r.headerValue("Cache-Control"));
        assertEquals("https://store.steampowered.com/app/1174180", page("/go/deal/steam:1174180").headerValue("Location"));
        assertEquals(List.of("free:epic", "deal:steam"), clicks);
        assertEquals(404, page("/go/free/epic:unknown").status());
        assertEquals(404, page("/go/deal/https:evil").status());
        assertEquals(400, page("/go/free/..%2fx").status());
        assertEquals(2, clicks.size(), "unknown ids count nothing");
    }

    @Test void inviteSupportAndVote() {
        assertEquals("https://discord.com/oauth2/authorize?client_id=1&scope=bot", page("/invite").headerValue("Location"));
        assertEquals("https://top.gg/bot/795361755223556116/vote", page("/vote").headerValue("Location"));
        assertTrue(page("/support").headerValue("Location").startsWith("https://discord.gg/"));
        data.invite = Optional.empty();
        var starting = page("/invite");
        assertEquals(503, starting.status());
        data.invite = Optional.of("javascript:alert(1)");
        assertEquals(503, page("/invite").status(), "only an https invite is followed");
    }

    @Test void commandsAndLegalPages() {
        String commands = page("/commands").bodyText();
        assertTrue(commands.contains("<code>/free-games setup</code>"));
        assertTrue(commands.contains("Good deals &lt;b&gt;now&lt;/b&gt;"));
        assertTrue(page("/privacy").bodyText().contains("never written to disk"));
        assertTrue(page("/terms").bodyText().contains("as is"));
    }

    @Test void robotsAndSitemap() {
        var robots = page("/robots.txt");
        assertEquals("text/plain; charset=utf-8", robots.headerValue("Content-Type"));
        assertTrue(robots.bodyText().contains("Disallow: /go/\nDisallow: /api/\n"));
        assertTrue(robots.bodyText().contains("Sitemap: https://bunnynexus.example.com/sitemap.xml"));
        String sitemap = page("/sitemap.xml").bodyText();
        for (String p : List.of("/", "/free-games", "/free-games/steam", "/deals", "/deals/nintendo", "/commands", "/privacy", "/terms"))
            assertTrue(sitemap.contains("<loc>https://bunnynexus.example.com" + p + "</loc>"), p);
        assertFalse(sitemap.contains("psplus"));
        assertFalse(sitemap.contains("/go/"));
    }

    @Test void linksNeverComeFromTheHostHeader() {
        var r = pipeline.handle(withHost("bunnynexus.example.com", "/free-games"));
        assertFalse(r.bodyText().contains("http://bunnynexus"), "absolute links use PUBLIC_URL");
    }
}
