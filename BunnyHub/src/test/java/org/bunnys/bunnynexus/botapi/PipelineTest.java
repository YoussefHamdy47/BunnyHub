package org.bunnys.bunnynexus.botapi;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.time.Duration;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static org.bunnys.bunnynexus.botapi.TestRequests.*;
import static org.junit.jupiter.api.Assertions.*;

/** Sections 5.1 to 5.3 and 10.2: shape limits, the bare 401, error shapes, the in-flight cap, budgets and ETags. */
class PipelineTest {
    private final MutableClock clock = new MutableClock(Instant.parse("2026-11-30T12:00:00Z"));
    private final CountDownLatch release = new CountDownLatch(1);
    private final CountDownLatch entered = new CountDownLatch(1);
    private final List<Pipeline.Outcome> outcomes = Collections.synchronizedList(new ArrayList<>());
    private final List<Pipeline> opened = new ArrayList<>();

    private Router router() {
        return new Router()
                .get("/x", Router.Kind.PUBLIC, RateLimiter.Limit.PUBLIC_READ, r -> ApiResponse.json(200, "{\"a\":1}".getBytes()).caching(ApiResponse.Caching.PUBLIC))
                .get("/private", Router.Kind.SESSION, RateLimiter.Limit.USER_READ, r -> ApiResponse.json(200, ("{\"s\":\"" + r.session().orElse("-") + "\"}").getBytes()))
                .get("/boom", Router.Kind.PUBLIC, RateLimiter.Limit.PUBLIC_READ, r -> { throw new IllegalStateException("secret stack detail"); })
                .get("/slow", Router.Kind.PUBLIC, RateLimiter.Limit.PUBLIC_READ, r -> { Thread.sleep(5_000); return ApiErrors.notFound(); })
                .get("/block", Router.Kind.PUBLIC, RateLimiter.Limit.PUBLIC_READ, r -> { entered.countDown(); release.await(5, TimeUnit.SECONDS); return ApiErrors.notFound(); })
                .add("PUT", "/echo", Router.Kind.WRITE, RateLimiter.Limit.USER_WRITE, r -> ApiResponse.json(200, r.body()));
    }

    private Pipeline pipeline() { return pipeline(Pipeline.MAX_IN_FLIGHT); }

    private Pipeline pipeline(int permits) {
        var p = new Pipeline(router(), new Signatures(KEYS, clock, clock.instant().minusSeconds(60)), new RateLimiter(clock), outcomes::add, permits, Duration.ofMillis(300), false, clock);
        opened.add(p);
        return p;
    }

    @AfterEach void close() { opened.forEach(Pipeline::close); }

    private static void assertError(ApiResponse r, int status, String code) {
        assertEquals(status, r.status());
        assertEquals(ApiResponse.JSON, r.headerValue("Content-Type"));
        assertTrue(r.bodyText().matches("\\{\"error\":\"" + code + "\",\"message\":\"[^\"]+\"(,\"retryAfter\":\\d+)?}"), r.bodyText());
        assertEquals("no-store", r.headerValue("Cache-Control"));
        assertEquals("nosniff", r.headerValue("X-Content-Type-Options"));
    }

    @Test void aSignedRequestIsServed() {
        var r = pipeline().handle(signed(clock).target("/x").build());
        assertEquals(200, r.status());
        assertEquals("{\"a\":1}", r.bodyText());
        assertEquals("nosniff", r.headerValue("X-Content-Type-Options"));
        assertNotNull(r.headerValue("X-Request-Id"));
    }

    @Test void unsignedOrTamperedRequestsGetABare401() {
        var pipeline = pipeline();
        for (RawRequest raw : List.of(unsigned("/x"), signed(clock).target("/x").tampered(b -> b.target("/x?y=1")),
                signed(clock).target("/nope").tampered(b -> b.time(b.time - 1)))) {
            var r = pipeline.handle(raw);
            assertEquals(401, r.status());
            assertEquals(0, r.body().length, "no body, no hint");
            assertEquals("no-store", r.headerValue("Cache-Control"));
        }
        assertTrue(outcomes.stream().filter(o -> o.status() == 401).allMatch(o -> o.refused() != null));
    }

    @Test void routesAreOnlyRevealedToSignedCallers() {
        assertEquals(401, pipeline().handle(unsigned("/nope")).status());
        assertError(pipeline().handle(signed(clock).target("/nope").build()), 404, "not_found");
        var wrongMethod = pipeline().handle(signed(clock).method("DELETE").target("/x").build());
        assertError(wrongMethod, 405, "method_not_allowed");
        assertEquals("GET", wrongMethod.headerValue("Allow"));
    }

    @Test void theSessionReachesTheHandler() {
        var r = pipeline().handle(signed(clock).target("/private").session("abc").build());
        assertEquals("{\"s\":\"abc\"}", r.bodyText());
    }

    @Test void shapeLimits() {
        var p = pipeline();
        assertError(p.handle(signed(clock).method("PATCH").target("/x").build()), 405, "method_not_allowed");
        assertError(p.handle(signed(clock).method("HEAD").target("/x").build()), 405, "method_not_allowed");
        assertError(p.handle(signed(clock).target("/x?q=" + "a".repeat(Pipeline.MAX_TARGET)).build()), 414, "bad_request");
        var many = signed(clock).target("/x");
        for (int i = 0; i < Pipeline.MAX_HEADERS; i++) many.header("X-Filler-" + i, "1");
        assertError(p.handle(many.build()), 431, "bad_request");
        assertError(p.handle(signed(clock).method("PUT").target("/echo").body("{\"a\":\"" + "x".repeat(Pipeline.MAX_BODY) + "\"}").build()), 413, "bad_request");
        var form = signed(clock).method("PUT").target("/echo").body("a=1");
        var formHeaders = form.headers(form.signature());
        formHeaders.put("Content-Type", List.of("application/x-www-form-urlencoded"));
        assertError(p.handle(form.raw(formHeaders)), 415, "bad_request");
        assertError(p.handle(signed(clock).target("/a/../x").build()), 400, "bad_request");
        assertError(p.handle(signed(clock).target("/x?%zz=1").build()), 400, "bad_request");
    }

    @Test void aJsonBodyWithinLimitsIsPassedThrough() {
        var r = pipeline().handle(signed(clock).method("PUT").target("/echo").body("{\"ok\":true}").build());
        assertEquals(200, r.status());
        assertEquals("{\"ok\":true}", r.bodyText());
        assertTrue(Pipeline.jsonType("application/json; charset=UTF-8"));
        assertFalse(Pipeline.jsonType("application/json; charset=latin1"));
    }

    @Test void failuresBecome500WithoutDetail() {
        var r = pipeline().handle(signed(clock).target("/boom").build());
        assertError(r, 500, "server_error");
        assertFalse(r.bodyText().contains("secret"));
    }

    @Test void aSlowHandlerGets503AfterItsBudget() {
        var r = pipeline().handle(signed(clock).target("/slow").build());
        assertError(r, 503, "busy");
        assertEquals(String.valueOf(ApiErrors.BUSY_RETRY_SECONDS), r.headerValue("Retry-After"));
    }

    @Test void requestsBeyondTheInFlightCapGet503AtOnce() throws Exception {
        var p = pipeline(1);
        ExecutorService pool = Executors.newSingleThreadExecutor();
        try {
            var first = pool.submit(() -> p.handle(signed(clock).target("/block").build()));
            assertTrue(entered.await(5, TimeUnit.SECONDS));
            var second = p.handle(signed(clock).target("/x").build());
            assertError(second, 503, "busy");
            assertEquals("5", second.headerValue("Retry-After"));
            release.countDown();
            assertEquals(404, first.get(5, TimeUnit.SECONDS).status());
        } finally {
            pool.shutdownNow();
        }
        assertEquals(32, Pipeline.MAX_IN_FLIGHT, "section 2.3");
    }

    @Test void request33Gets503AtOnceAndThePermitsAllComeBack() throws Exception {
        var p = pipeline();
        CountDownLatch all = new CountDownLatch(Pipeline.MAX_IN_FLIGHT), go = new CountDownLatch(1);
        var router = new Router().get("/hold", Router.Kind.PUBLIC, RateLimiter.Limit.DISCORD_REST, r -> { all.countDown(); go.await(10, TimeUnit.SECONDS); return ApiErrors.notFound(); })
                .get("/x", Router.Kind.PUBLIC, RateLimiter.Limit.USER_READ, r -> ApiResponse.json(200, "{}".getBytes()));
        var capped = new Pipeline(router, new Signatures(KEYS, clock, clock.instant().minusSeconds(60)), new RateLimiter(clock) {
            // The holders exceed one bucket's burst; this test is about the cap, not the limits.
            @Override public Decision take(Limit limit, String key) { return new Decision(true, 1, 0); }
        }, o -> {}, Pipeline.MAX_IN_FLIGHT, Duration.ofSeconds(10), false, clock);
        opened.add(capped);
        ExecutorService pool = Executors.newFixedThreadPool(Pipeline.MAX_IN_FLIGHT);
        try {
            List<java.util.concurrent.Future<ApiResponse>> held = new ArrayList<>();
            for (int i = 0; i < Pipeline.MAX_IN_FLIGHT; i++) held.add(pool.submit(() -> capped.handle(signed(clock).target("/hold").build())));
            assertTrue(all.await(10, TimeUnit.SECONDS), "32 requests in flight");
            assertEquals(32, capped.inFlight());
            long started = System.nanoTime();
            var r33 = capped.handle(signed(clock).target("/x").build());
            long ms = (System.nanoTime() - started) / 1_000_000;
            assertError(r33, 503, "busy");
            assertTrue(ms < 200, "refused at once, not queued: " + ms + " ms");
            assertEquals(401, capped.handle(unsigned("/x")).status(), "unsigned calls are refused without needing a permit");
            go.countDown();
            for (var f : held) assertEquals(404, f.get(10, TimeUnit.SECONDS).status());
            assertEquals(0, capped.inFlight(), "every permit returned");
            assertEquals(200, capped.handle(signed(clock).target("/x").build()).status());
        } finally {
            go.countDown();
            pool.shutdownNow();
        }
        assertEquals(0, p.inFlight());
    }

    @Test void aClientThatGoesAwayDuringTheWriteKeepsNoPermit() {
        var p = pipeline();
        assertThrows(IllegalStateException.class, () -> p.handle(signed(clock).target("/x").build(), r -> { throw new IllegalStateException("client gone"); }));
        assertEquals(0, p.inFlight());
        p.handle(signed(clock).target("/x").build(), r -> assertEquals(0, p.inFlight(), "the response is written after the permit is returned"));
    }

    @Test void theRateLimitGives429WithRetryAfter() {
        var p = pipeline();
        for (int i = 0; i < RateLimiter.Limit.PUBLIC_READ.burst; i++) assertEquals(200, p.handle(signed(clock).target("/x").build()).status());
        var r = p.handle(signed(clock).target("/x").build());
        assertError(r, 429, "rate_limited");
        assertEquals("1", r.headerValue("Retry-After"), "120/min refills a token every half second");
        assertTrue(r.bodyText().endsWith(",\"retryAfter\":1}"));
        assertEquals(401, p.handle(unsigned("/x")).status(), "unsigned calls never reach or drain the buckets");
    }

    @Test void publicReadsCarryAnETagAndAnswer304() {
        var p = pipeline();
        var first = p.handle(signed(clock).target("/x").build());
        String etag = first.headerValue("ETag");
        assertTrue(etag.matches("\"[A-Za-z0-9_-]{22}\""), etag);
        assertEquals("no-cache", first.headerValue("Cache-Control"));
        var again = p.handle(signed(clock).target("/x").header("If-None-Match", etag).build());
        assertEquals(304, again.status());
        assertEquals(0, again.body().length);
        var other = p.handle(signed(clock).target("/private").header("If-None-Match", "*").build());
        assertEquals(200, other.status(), "only public reads are conditional");
        assertNull(other.headerValue("ETag"));
        assertEquals("no-store", other.headerValue("Cache-Control"));
    }

    @Test void theWebsitesRequestIdIsKeptWhenItLooksRight() {
        assertEquals("web-req-12345", pipeline().handle(signed(clock).target("/x").header("X-Request-Id", "web-req-12345").build()).headerValue("X-Request-Id"));
        assertNotEquals("bad id\r", pipeline().handle(signed(clock).target("/x").header("X-Request-Id", "bad id").build()).headerValue("X-Request-Id"));
    }

    @Test void outcomesNameTheRouteKind() {
        var p = pipeline();
        p.handle(signed(clock).target("/x").build());
        p.handle(signed(clock).method("PUT").target("/echo").body("{}").build());
        p.handle(unsigned("/x"));
        assertEquals(Router.Kind.PUBLIC, outcomes.get(0).kind());
        assertEquals(Router.Kind.WRITE, outcomes.get(1).kind());
        assertNull(outcomes.get(2).kind());
        assertEquals(Signatures.Failure.MISSING_HEADER, outcomes.get(2).refused());
    }

    @Test void theBodyIsReadOnceAndSigned() {
        var b = signed(clock).method("PUT").target("/echo").body("{\"a\":1}");
        var headers = b.headers(b.signature());
        var swapped = new RawRequest("PUT", "/echo", headers, new ByteArrayInputStream("{\"a\":2}".getBytes()));
        assertEquals(401, pipeline().handle(swapped).status());
    }
}
