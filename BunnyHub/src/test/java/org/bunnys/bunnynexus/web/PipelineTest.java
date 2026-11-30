package org.bunnys.bunnynexus.web;

import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import static org.bunnys.bunnynexus.web.TestRequests.*;
import static org.junit.jupiter.api.Assertions.*;

/** Section 4 and 13 ("Pipeline"): host allowlist, shape limits with their status codes, and headers on every status. */
class PipelineTest {
    private final MutableClock clock = new MutableClock(Instant.parse("2026-11-28T12:00:00Z"));
    private final CountDownLatch release = new CountDownLatch(1);
    private final CountDownLatch entered = new CountDownLatch(1);

    private Router router() {
        return new Router()
                .get("/", Router.RouteClass.PAGE, r -> WebResponse.html(200, "<p>home</p>"))
                .get("/deals", Router.RouteClass.PAGE, r -> WebResponse.html(200, "deals " + r.query("ref").orElse("-")))
                .get("/boom", Router.RouteClass.PAGE, r -> { throw new IllegalStateException("secret stack detail"); })
                .get("/slow", Router.RouteClass.PAGE, r -> { Thread.sleep(5_000); return WebResponse.text(200, "late"); })
                .get("/block", Router.RouteClass.PAGE, r -> { entered.countDown(); release.await(5, TimeUnit.SECONDS); return WebResponse.text(200, "done"); })
                .get("/api/v1/x", Router.RouteClass.API, r -> WebResponse.json(200, "{}".getBytes()))
                .get("/assets/a.css", Router.RouteClass.ASSET, r -> WebResponse.of(200, "text/css", "a{}".getBytes()))
                .get("/healthz", Router.RouteClass.HEALTH, r -> WebResponse.text(200, "ok"))
                .get("/cached", Router.RouteClass.PAGE, r -> WebResponse.html(200, "x".repeat(2000)).prepared("\"abc\"", null))
                .add("POST", "/form", Router.RouteClass.PAGE, r -> WebResponse.text(200, "fields " + r.form()));
    }

    private Pipeline pipeline() { return pipeline(Pipeline.MAX_IN_FLIGHT); }

    private Pipeline pipeline(int permits) {
        return new Pipeline(CONFIG, router(), new RateLimiter(clock), new ClientIp(false, List.of()), WebSite.PLAIN_ERRORS,
                o -> {}, permits, Duration.ofMillis(300), clock);
    }

    @Test void unknownHostsGet404WithNoBody() {
        var r = pipeline().handle(withHost("evil.example.com", "/"));
        assertEquals(404, r.status());
        assertEquals(0, r.body().length);
        assertEquals(404, pipeline().handle(withHost("bunnynexus.example.com:8443", "/")).status(), "wrong port");
        assertEquals(200, pipeline().handle(withHost("BunnyNexus.example.com:443", "/")).status(), "default port and case are fine");
    }

    @Test void railwayDomainRedirectsToThePublicUrl() {
        var r = pipeline().handle(withHost("bunnyhub-production.up.railway.app", "/free-games?ref=discord"));
        assertEquals(308, r.status());
        assertEquals("https://bunnynexus.example.com/free-games?ref=discord", r.headerValue("Location"));
        var hostile = pipeline().handle(withHost("x.up.railway.app", "/a?x=%0d%0aSet-Cookie:%20a=b\"<"));
        assertEquals("https://bunnynexus.example.com/a", hostile.headerValue("Location"), "an unsafe query is dropped");
        assertEquals(404, pipeline().handle(withHost("a.b.up.railway.app", "/")).status());
    }

    @Test void aMissingOrDoubledHostIsRefused() {
        var none = RawRequest.of("GET", "/", Map.of());
        assertEquals(400, pipeline().handle(none).status());
        var two = RawRequest.of("GET", "/", Map.of("Host", List.of(HOST, "evil.example.com")));
        assertEquals(400, pipeline().handle(two).status());
    }

    @Test void onlyGetHeadAndPost() {
        var r = pipeline().handle(request("DELETE", "/", new byte[0]));
        assertEquals(405, r.status());
        assertEquals("GET, HEAD, POST", r.headerValue("Allow"));
        assertEquals(200, pipeline().handle(request("HEAD", "/", new byte[0])).status());
        var getOnly = pipeline().handle(post("/", "application/x-www-form-urlencoded", "a=1"));
        assertEquals(405, getOnly.status());
        assertEquals("GET, HEAD", getOnly.headerValue("Allow"));
    }

    @Test void lengthLimits() {
        assertEquals(414, pipeline().handle(get("/" + "a".repeat(Pipeline.MAX_TARGET))).status());
        assertEquals(404, pipeline().handle(get("/" + "a".repeat(Pipeline.MAX_TARGET - 1))).status(), "2,048 characters is still fine");
        assertEquals(431, pipeline().handle(get("/", "X-Big", "b".repeat(Pipeline.MAX_HEADER_BYTES))).status());
        String[] many = new String[40];
        for (int i = 0; i < 40; i += 2) { many[i] = "X-H" + i; many[i + 1] = "v".repeat(500); }
        assertEquals(200, pipeline().handle(get("/", many)).status(), "about 10 KB of headers is under the limit");
    }

    @Test void pathNormalisation() {
        for (String bad : List.of("/a/../b", "/..", "//deals", "/a%2fb", "/a%2Fb", "/a%5cb", "/a%00", "/a\\b", "/%2e%2e/x", "/a b", "/é", "*",
                "http://evil.example.com/"))
            assertEquals(400, pipeline().handle(get(bad)).status(), bad);
        var slash = pipeline().handle(get("/deals/?ref=discord"));
        assertEquals(308, slash.status());
        assertEquals("/deals?ref=discord", slash.headerValue("Location"));
        assertEquals(404, pipeline().handle(get("/Deals")).status(), "case-sensitive");
        assertEquals("deals discord", pipeline().handle(get("/deals?ref=discord&utm=x")).bodyText());
    }

    @Test void postBodies() {
        assertEquals(415, pipeline().handle(post("/form", "application/json", "{}")).status());
        assertEquals(415, pipeline().handle(post("/form", "application/x-www-form-urlencoded; charset=latin1", "a=1")).status());
        assertEquals(200, pipeline().handle(post("/form", "application/x-www-form-urlencoded; charset=UTF-8", "a=1")).status());
        assertEquals(413, pipeline().handle(post("/form", "application/x-www-form-urlencoded", "a=" + "x".repeat(Pipeline.MAX_BODY))).status());
        assertEquals(200, pipeline().handle(post("/form", "application/x-www-form-urlencoded", "a=" + "x".repeat(Pipeline.MAX_BODY - 2))).status());
        var fields = new StringJoiner("&");
        for (int i = 0; i < 65; i++) fields.add("f" + i + "=1");
        assertEquals(400, pipeline().handle(post("/form", "application/x-www-form-urlencoded", fields.toString())).status());
        assertEquals(400, pipeline().handle(request("POST", "/form", new byte[]{'a', '=', (byte) 0xC3, (byte) 0x28},
                "Content-Type", "application/x-www-form-urlencoded")).status(), "raw bytes that are not UTF-8");
        assertEquals(400, pipeline().handle(post("/form", "application/x-www-form-urlencoded", "a=%C3%28")).status(), "encoded bytes that are not UTF-8");
        assertEquals("fields {name=Zoë}", pipeline().handle(post("/form", "application/x-www-form-urlencoded", "name=Zo%C3%AB&name=second")).bodyText());
    }

    @Test void unknownPathsAre404() {
        assertEquals(404, pipeline().handle(get("/nope")).status());
        var api = pipeline().handle(get("/api/v1/nope"));
        assertEquals(404, api.status());
        assertEquals(WebResponse.JSON, api.headerValue("Content-Type"));
    }

    @Test void pagesAreRateLimitedPerClientBeforeRouting() {
        var p = pipeline();
        for (int i = 0; i < 40; i++) assertNotEquals(429, p.handle(get("/nope", "X-Real-IP", "203.0.113.1")).status(), "request " + i);
        var limited = p.handle(get("/", "X-Real-IP", "203.0.113.1"));
        assertEquals(429, limited.status());
        assertEquals("1", limited.headerValue("Retry-After"));
        assertNull(limited.headerValue("RateLimit-Limit"), "RateLimit-* is for the API");
        assertEquals(200, p.handle(get("/", "X-Real-IP", "203.0.113.2")).status(), "another client is fine");
        assertEquals(200, p.handle(get("/api/v1/x", "X-Real-IP", "203.0.113.1")).status(), "the API has its own bucket");
    }

    @Test void apiRateLimitAnswersInJson() {
        var p = pipeline();
        for (int i = 0; i < 20; i++) p.handle(get("/api/v1/x"));
        var limited = p.handle(get("/api/v1/x"));
        assertEquals(429, limited.status());
        assertEquals("{\"error\":\"rate_limited\",\"retryAfter\":1}", limited.bodyText());
        assertEquals("1", limited.headerValue("Retry-After"));
        assertEquals("20", limited.headerValue("RateLimit-Limit"));
        assertEquals("0", limited.headerValue("RateLimit-Remaining"));
        assertNotNull(limited.headerValue("RateLimit-Reset"));
    }

    @Test void assetsCountATenthOfAPage() {
        var p = pipeline();
        for (int i = 0; i < 300; i++) assertEquals(200, p.handle(get("/assets/a.css")).status(), "asset " + i);
    }

    @Test void handlerFailuresBecome500WithTheRequestIdOnly() {
        var r = pipeline().handle(get("/boom", "X-Railway-Request-Id", "rid-1234567890"));
        assertEquals(500, r.status());
        assertTrue(r.bodyText().contains("rid-1234567890"));
        assertFalse(r.bodyText().contains("secret"), "no exception text reaches the client");
        assertEquals("no-store", r.headerValue("Cache-Control"));
    }

    @Test void slowHandlersAreCutOffWith503() {
        var r = pipeline().handle(get("/slow"));
        assertEquals(503, r.status());
        assertEquals("5", r.headerValue("Retry-After"));
    }

    @Test void requestsBeyondTheInFlightCapGet503AtOnce() throws Exception {
        var p = pipeline(1);
        var first = Thread.ofVirtual().start(() -> p.handle(get("/block")));
        assertTrue(entered.await(5, TimeUnit.SECONDS));
        var busy = p.handle(get("/"));
        assertEquals(503, busy.status());
        assertEquals("5", busy.headerValue("Retry-After"));
        release.countDown();
        first.join(5_000);
        assertEquals(200, p.handle(get("/")).status(), "the permit is returned");
    }

    @Test void requestIdComesFromRailwayWhenSafe() {
        assertEquals("abcdef-123456", pipeline().handle(get("/", "X-Railway-Request-Id", "abcdef-123456")).headerValue("X-Request-Id"));
        String generated = pipeline().handle(get("/", "X-Railway-Request-Id", "<script>")).headerValue("X-Request-Id");
        assertTrue(generated.matches("[0-9a-f]{16}"), generated);
    }

    @Test void apiResponsesGetTheApiPolicyAndOpenCors() {
        var api = pipeline().handle(get("/api/v1/x"));
        assertEquals(SecurityHeaders.API_CSP, api.headerValue("Content-Security-Policy"));
        assertEquals("*", api.headerValue("Access-Control-Allow-Origin"));
        assertNull(api.headerValue("Access-Control-Allow-Credentials"));
        var page = pipeline().handle(get("/"));
        assertEquals(SecurityHeaders.PUBLIC_CSP, page.headerValue("Content-Security-Policy"));
        assertNull(page.headerValue("Access-Control-Allow-Origin"));
    }

    @Test void etagsAnswer304AndGzipOnlyWhenAsked() {
        var plain = pipeline().handle(get("/cached"));
        assertEquals("\"abc\"", plain.headerValue("ETag"));
        assertNull(plain.headerValue("Content-Encoding"));
        assertEquals("Accept-Encoding", plain.headerValue("Vary"));
        var zipped = pipeline().handle(get("/cached", "Accept-Encoding", "br, gzip"));
        assertEquals("gzip", zipped.headerValue("Content-Encoding"));
        assertEquals("\"abc-gz\"", zipped.headerValue("ETag"));
        assertTrue(zipped.body().length < 2000);
        assertNull(pipeline().handle(get("/cached", "Accept-Encoding", "gzip;q=0")).headerValue("Content-Encoding"));
        var notModified = pipeline().handle(get("/cached", "If-None-Match", "\"other\", \"abc\""));
        assertEquals(304, notModified.status());
        assertEquals(0, notModified.body().length);
        assertNull(pipeline().handle(get("/", "Accept-Encoding", "gzip")).headerValue("Content-Encoding"), "under 1 KB stays plain");
    }

    /** Section 13: the security headers on every status code, including 404, 429 and 500. */
    @Test void securityHeadersOnEveryStatus() {
        var p = pipeline();
        Map<Integer, WebResponse> seen = new TreeMap<>();
        seen.put(200, p.handle(get("/")));
        seen.put(304, p.handle(get("/cached", "If-None-Match", "\"abc\"")));
        seen.put(308, p.handle(get("/deals/")));
        seen.put(400, p.handle(get("/a/../b")));
        seen.put(404, p.handle(withHost("evil.example.com", "/")));
        seen.put(405, p.handle(request("PUT", "/", new byte[0])));
        seen.put(413, p.handle(post("/form", "application/x-www-form-urlencoded", "x".repeat(Pipeline.MAX_BODY + 1))));
        seen.put(414, p.handle(get("/" + "a".repeat(3000))));
        seen.put(415, p.handle(post("/form", "text/plain", "x")));
        seen.put(431, p.handle(get("/", "X-Big", "b".repeat(20_000))));
        seen.put(500, p.handle(get("/boom")));
        seen.put(503, p.handle(get("/slow")));
        var limiting = pipeline();
        WebResponse last = null;
        for (int i = 0; i < 41; i++) last = limiting.handle(get("/", "X-Real-IP", "198.51.100.1"));
        seen.put(429, last);
        var railway = p.handle(withHost("a.up.railway.app", "/"));
        assertEquals(308, railway.status());
        assertEquals(Set.of(200, 304, 308, 400, 404, 405, 413, 414, 415, 429, 431, 500, 503), seen.keySet());
        for (var e : seen.entrySet()) {
            assertEquals(e.getKey(), e.getValue().status(), "status " + e.getKey());
            assertSecure(e.getValue(), "status " + e.getKey());
        }
        assertSecure(railway, "railway redirect");
    }

    static void assertSecure(WebResponse r, String what) {
        for (var h : SecurityHeaders.COMMON) assertEquals(h.getValue(), r.headerValue(h.getKey()), what + ": " + h.getKey());
        assertNotNull(r.headerValue("Content-Security-Policy"), what + ": CSP");
        assertNotNull(r.headerValue("X-Request-Id"), what + ": request id");
        assertNotNull(r.headerValue("Cache-Control"), what + ": cache control");
    }

    @Test void queryParsingIgnoresJunk() {
        var q = Pipeline.parseQuery("a=1&a=2&b&%zz=3&c=%E2%9C%93");
        assertEquals(List.of("1", "2"), q.get("a"));
        assertEquals(List.of(""), q.get("b"));
        assertEquals(List.of("✓"), q.get("c"));
        assertFalse(q.containsKey("%zz"));
    }
}
