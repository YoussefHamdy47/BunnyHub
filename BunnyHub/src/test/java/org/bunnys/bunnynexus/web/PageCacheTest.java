package org.bunnys.bunnynexus.web;

import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

import static org.bunnys.bunnynexus.web.TestRequests.*;
import static org.junit.jupiter.api.Assertions.*;

/** Section 4.4 and 13 ("PageCache"). */
class PageCacheTest {
    private final AtomicInteger renders = new AtomicInteger();
    private final AtomicLong version = new AtomicLong(1);
    private final PageCache cache = new PageCache();

    private WebResponse render() {
        renders.incrementAndGet();
        return WebResponse.html(200, "<p>" + "v" + version.get() + "</p>" + " ".repeat(2_000));
    }

    private Pipeline pipeline() {
        var router = new Router()
                .get("/page", Router.RouteClass.PAGE, r -> cache.get(new PageCache.Key("/page", "", version.get()), this::render))
                .get("/dash", Router.RouteClass.PAGE, r -> WebResponse.html(200, "secret-csrf ".repeat(200)).caching(WebResponse.Caching.NO_STORE));
        var clock = new MutableClock(Instant.parse("2026-11-28T12:00:00Z"));
        return new Pipeline(CONFIG, router, new RateLimiter(clock), new ClientIp(false, List.of()), WebSite.PLAIN_ERRORS, o -> {},
                8, Duration.ofSeconds(2), clock);
    }

    @Test void rendersOncePerVersion() {
        var p = pipeline();
        var first = p.handle(get("/page"));
        p.handle(get("/page"));
        assertEquals(1, renders.get());
        version.incrementAndGet();
        var second = p.handle(get("/page"));
        assertEquals(2, renders.get(), "a new data version re-renders");
        assertNotEquals(first.headerValue("ETag"), second.headerValue("ETag"));
        assertTrue(second.bodyText().contains("v2"));
    }

    @Test void etagGives304() {
        var p = pipeline();
        String etag = p.handle(get("/page")).headerValue("ETag");
        assertTrue(etag.matches("\"[A-Za-z0-9_-]{22}\""), "16 bytes of SHA-256, base64url: " + etag);
        var r = p.handle(get("/page", "If-None-Match", etag));
        assertEquals(304, r.status());
        assertEquals(0, r.body().length);
        assertEquals("public, max-age=60, stale-while-revalidate=300", r.headerValue("Cache-Control"));
        version.incrementAndGet();
        assertEquals(200, p.handle(get("/page", "If-None-Match", etag)).status(), "an old ETag after new data gets the new page");
    }

    @Test void gzipOnlyWhenAskedAndNeverOnTheDashboard() throws Exception {
        var p = pipeline();
        assertNull(p.handle(get("/page")).headerValue("Content-Encoding"));
        var zipped = p.handle(get("/page", "Accept-Encoding", "gzip, deflate"));
        assertEquals("gzip", zipped.headerValue("Content-Encoding"));
        try (var in = new java.util.zip.GZIPInputStream(new java.io.ByteArrayInputStream(zipped.body()))) {
            assertTrue(new String(in.readAllBytes()).startsWith("<p>v1</p>"));
        }
        var dash = p.handle(get("/dash", "Accept-Encoding", "gzip"));
        assertNull(dash.headerValue("Content-Encoding"), "no-store pages are never compressed (BREACH)");
        assertNull(dash.headerValue("ETag"));
        assertEquals("no-store", dash.headerValue("Cache-Control"));
        assertNull(dash.headerValue("Vary"));
    }

    @Test void onlySuccessesAreCachedAndTheCacheIsBounded() {
        cache.get(new PageCache.Key("/x", "", 1), () -> WebResponse.text(503, "busy"));
        assertEquals(0, cache.size());
        for (int i = 0; i < 500; i++) cache.get(new PageCache.Key("/x", "", i), () -> WebResponse.text(200, "ok"));
        assertTrue(cache.size() <= PageCache.MAX_ENTRIES, "held " + cache.size());
    }
}
