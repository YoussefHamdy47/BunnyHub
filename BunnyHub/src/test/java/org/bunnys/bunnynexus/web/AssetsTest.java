package org.bunnys.bunnynexus.web;

import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;

import static org.bunnys.bunnynexus.web.TestRequests.*;
import static org.junit.jupiter.api.Assertions.*;

/** Section 4.4: fingerprinted, in-memory static files; and the page frame's OpenGraph tags (section 7.8). */
class AssetsTest {
    private static Pipeline pipeline(Assets assets) {
        var clock = new MutableClock(Instant.parse("2026-11-28T12:00:00Z"));
        return new Pipeline(CONFIG, WebSite.routes(assets, () -> true), new RateLimiter(clock), new ClientIp(false, List.of()),
                WebSite.PLAIN_ERRORS, o -> {}, 8, Duration.ofSeconds(2), clock);
    }

    @Test void assetsAreFingerprintedAndImmutable() throws Exception {
        Assets assets = Assets.load();
        String css = assets.path("site.css");
        assertTrue(css.matches("/assets/site\\.[0-9a-f]{6}\\.css"), css);
        var r = pipeline(assets).handle(get(css, "Accept-Encoding", "gzip"));
        assertEquals(200, r.status());
        assertEquals("public, max-age=31536000, immutable", r.headerValue("Cache-Control"));
        assertEquals("text/css; charset=utf-8", r.headerValue("Content-Type"));
        assertEquals("gzip", r.headerValue("Content-Encoding"));
        assertEquals(404, pipeline(assets).handle(get("/assets/site.css")).status(), "only the fingerprinted name exists");
        assertEquals(404, pipeline(assets).handle(get("/assets/cloudflare-ips.txt")).status());
        assertEquals("image/x-icon", pipeline(assets).handle(get("/favicon.ico")).headerValue("Content-Type"));
    }

    @Test void theWholeCssStaysUnder30Kb() throws Exception {
        Assets assets = Assets.load();
        assertTrue(assets.serve(assets.path("site.css").substring("/assets/".length())).body().length < 30 * 1024);
    }

    @Test void healthAnswersPlainly() throws Exception {
        assertEquals("ok", pipeline(Assets.load()).handle(get("/healthz")).bodyText());
        var down = new Pipeline(CONFIG, WebSite.routes(Assets.load(), () -> false), new RateLimiter(java.time.Clock.systemUTC()),
                new ClientIp(false, List.of()), WebSite.PLAIN_ERRORS, o -> {}, 8, Duration.ofSeconds(2), java.time.Clock.systemUTC())
                .handle(get("/healthz"));
        assertEquals(503, down.status());
        assertEquals("unavailable", down.bodyText(), "no details");
        assertEquals("no-store", down.headerValue("Cache-Control"));
    }

    @Test void layoutHasOpenGraphAndNoInlineCode() throws Exception {
        Assets assets = Assets.load();
        String html = new Layout(CONFIG, assets).page(new Layout.Meta("Free games", "Every <free> game", "/free-games",
                Optional.empty(), "/free-games"), Html.el("h1").text("<script>x</script>"));
        for (String tag : List.of("og:title", "og:description", "og:image", "og:url", "theme-color"))
            assertTrue(html.contains("\"" + tag + "\""), tag);
        assertTrue(html.contains("content=\"https://bunnynexus.example.com/free-games\""), "absolute og:url from PUBLIC_URL");
        assertTrue(html.contains("content=\"https://bunnynexus.example.com/assets/og."), "default card image");
        assertTrue(html.contains("Every &lt;free&gt; game"));
        assertFalse(html.contains("<script>x"));
        assertFalse(html.matches("(?s).*<script>[^<].*"), "no inline script");
        assertFalse(html.matches("(?s).* on[a-z]+=.*"), "no event handlers");
        assertTrue(html.contains("aria-current=\"page\""));
    }

    @Test void aLocalHttpSiteRendersToo() throws Exception {
        var local = new WebConfig(true, 8080, java.net.URI.create("http://127.0.0.1:8080"), false, false);
        String html = new Layout(local, Assets.load()).page(new Layout.Meta("Deals", "d", "/deals", Optional.empty(), "/deals"));
        assertTrue(html.contains("href=\"http://127.0.0.1:8080/deals\""));
        assertThrows(IllegalArgumentException.class, () -> Html.own(local, "//evil.example.com"));
    }

    @Test void errorPagesUseTheLayoutAndShowOnlyTheRequestId() throws Exception {
        var errors = new SiteErrors(new Layout(CONFIG, Assets.load()));
        var page = errors.page(500, "Something went wrong on our side.", "rid-<x>");
        assertTrue(page.bodyText().contains("rid-&lt;x&gt;"));
        assertEquals(WebResponse.HTML, page.contentType());
        assertEquals("{\"error\":\"not_found\"}", errors.api(404, "not_found", "r").bodyText());
        assertEquals("{\"error\":\"rate_limited\",\"retryAfter\":12}", errors.limited(true, 12).bodyText());
        assertSame(errors.limited(false, 3).contentType(), WebResponse.HTML);
    }
}
