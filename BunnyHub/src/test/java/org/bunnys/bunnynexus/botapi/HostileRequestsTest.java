package org.bunnys.bunnynexus.botapi;

import org.bunnys.bunnynexus.deals.DealStore;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.time.Duration;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;

import static org.bunnys.bunnynexus.botapi.TestRequests.*;
import static org.junit.jupiter.api.Assertions.*;

/**
 * Section 17, phase 1b, step 2: every rejection path, against the real phase 1 routes, and proof that no rejected
 * request reaches the data (MongoDB) or Discord.
 */
class HostileRequestsTest {
    private final MutableClock clock = new MutableClock(FakePublicData.NOW);
    private final AtomicInteger dataCalls = new AtomicInteger(), healthCalls = new AtomicInteger();
    private final List<Pipeline> opened = new ArrayList<>();

    /** The standard fake data, counting every read: a read is what would cost MongoDB or Discord work. */
    private final class CountingData implements PublicData {
        final FakePublicData inner = FakePublicData.standard();
        @Override public List<PublicFreebie> free() { dataCalls.incrementAndGet(); return inner.free(); }
        @Override public Optional<Instant> freeUpdatedAt() { dataCalls.incrementAndGet(); return inner.freeUpdatedAt(); }
        @Override public List<PublicDeal> deals(Optional<DealStore> store) { dataCalls.incrementAndGet(); return inner.deals(store); }
        @Override public Optional<Instant> dealsUpdatedAt() { dataCalls.incrementAndGet(); return inner.dealsUpdatedAt(); }
        @Override public Stats stats() { dataCalls.incrementAndGet(); return inner.stats(); }
        @Override public Optional<org.bunnys.bunnynexus.details.GameDetails> details(String id) { dataCalls.incrementAndGet(); return inner.details(id); }
    }

    record Alerts(List<String> sections) {}

    private Pipeline pipeline() {
        Router router = BotApi.routes(new CountingData(), List.of(), () -> { healthCalls.incrementAndGet(); return new Health.Status(true, true); });
        // A write-shaped route, to prove body rules: echoes the parsed body, or names the bad field.
        router.add("PUT", "/internal/v1/test/alerts", Router.Kind.WRITE, RateLimiter.Limit.USER_WRITE, r -> {
            try {
                return ApiResponse.json(200, Json.bytes(Json.read(r.body(), Alerts.class)));
            } catch (Json.BadJson bad) {
                return ApiErrors.badRequest(bad.field + " is not a known field or has the wrong type.");
            }
        });
        var p = new Pipeline(router, new Signatures(Map.of(1, KEY_1, 2, KEY_2), clock, clock.instant().minusSeconds(60)), new RateLimiter(clock), o -> {},
                Pipeline.MAX_IN_FLIGHT, Pipeline.READ_BUDGET, false, clock);
        opened.add(p);
        return p;
    }

    @AfterEach void close() { opened.forEach(Pipeline::close); }

    private TestRequests.Builder free() { return signed(clock).target("/internal/v1/public/free?store=epic"); }

    private void assertRefused(Pipeline p, RawRequest raw, int status, String why) {
        var r = p.handle(raw);
        assertEquals(status, r.status(), why);
        if (status == 401) assertEquals(0, r.body().length, why + ": a bare 401");
        assertEquals(0, p.inFlight(), why + ": no permit kept");
    }

    private RawRequest without(TestRequests.Builder b, String header) {
        var h = new LinkedHashMap<>(b.headers(b.signature()));
        h.remove(header);
        return b.raw(h);
    }

    private RawRequest with(TestRequests.Builder b, String header, String value) {
        var h = new LinkedHashMap<>(b.headers(b.signature()));
        h.put(header, List.of(value));
        return b.raw(h);
    }

    @Test void missingRepeatedAndOversizedHeaders() {
        var p = pipeline();
        for (String h : List.of("X-Bunny-Key", "X-Bunny-Time", "X-Bunny-Nonce", "X-Bunny-Signature"))
            assertRefused(p, without(free(), h), 401, "missing " + h);
        for (String h : List.of("X-Bunny-Key", "X-Bunny-Time", "X-Bunny-Nonce", "X-Bunny-Signature", "X-Bunny-Session")) {
            var b = free().session("s".repeat(43));
            var headers = new LinkedHashMap<>(b.headers(b.signature()));
            headers.put(h.toLowerCase(Locale.ROOT), headers.get(h));
            assertRefused(p, b.raw(headers), 401, "repeated " + h + " (any name case)");
        }
        assertRefused(p, with(free(), "X-Bunny-Session", "x".repeat(Pipeline.MAX_HEADER_BYTES)), 431, "one oversized header");
        var many = free();
        for (int i = 0; i < Pipeline.MAX_HEADERS; i++) many.header("X-Pad-" + i, "1");
        assertRefused(p, many.build(), 431, "65 or more headers");
        assertRefused(p, with(free(), "X-Bunny-Time", "1".repeat(13)), 401, "an oversized time");
        assertRefused(p, with(free(), "X-Bunny-Nonce", "A".repeat(23)), 401, "an oversized nonce");
        assertRefused(p, with(free(), "X-Bunny-Signature", "A".repeat(100)), 401, "an oversized signature");
        assertNoWork();
    }

    @Test void wrongKeyIds() {
        var p = pipeline();
        for (String id : List.of("3", "0", "01", " 1x", "a", "-1", "1,2", ""))
            assertRefused(p, with(free(), "X-Bunny-Key", id), 401, "key id '" + id + "'");
        assertRefused(p, free().key(2, KEY_1).build(), 401, "key 2's id with key 1's secret");
        assertNoWork();
    }

    @Test void timesJustInsideAndJustOutsideThirtySeconds() {
        var p = pipeline();
        long now = clock.instant().getEpochSecond();
        assertEquals(200, p.handle(free().time(now - 30).build()).status(), "30 s old passes");
        assertEquals(200, p.handle(free().time(now + 30).build()).status(), "30 s ahead passes");
        dataCalls.set(0);
        assertRefused(p, free().time(now - 31).build(), 401, "31 s old");
        assertRefused(p, free().time(now + 31).build(), 401, "31 s ahead");
        assertRefused(p, with(free(), "X-Bunny-Time", "-5"), 401, "a negative time");
        assertRefused(p, with(free(), "X-Bunny-Time", "1.7e9"), 401, "not an integer");
        assertNoWork();
    }

    @Test void aReusedNonceIsRefusedEvenWithAFreshSignature() {
        var p = pipeline();
        var first = free();
        var headers = first.headers(first.signature());
        assertEquals(200, p.handle(first.raw(headers)).status());
        dataCalls.set(0);
        assertRefused(p, first.raw(headers), 401, "the same request again");
        clock.advance(Duration.ofSeconds(5));
        assertRefused(p, free().nonce(first.nonce).build(), 401, "a new time and signature with the old nonce");
        assertNoWork();
    }

    @Test void changedTargetsFailTheSignatureInsteadOfRoutingElsewhere() {
        var p = pipeline();
        var signedFor = signed(clock).target("/internal/v1/public/deals?store=steam&limit=5");
        List<Consumer<TestRequests.Builder>> changes = List.of(
                b -> b.target("/internal/v1/public/deals?limit=5&store=steam"),
                b -> b.target("/internal/v1/public/Deals?store=steam&limit=5"),
                b -> b.target("/INTERNAL/v1/public/deals?store=steam&limit=5"),
                b -> b.target("/internal/v1/public/deals/?store=steam&limit=5"),
                b -> b.target("/internal/v1/public/deals?store=steam&limit=50"),
                b -> b.target("/internal/v1/public/deals?store=steam&limit=5&x=1"),
                b -> b.target("/internal/v1/public/deals?store=%73team&limit=5"),
                b -> b.target("/internal/v1/public/free?store=steam&limit=5"),
                b -> b.method("DELETE"));
        for (var change : changes) {
            var b = signed(clock).target(signedFor.target);
            assertRefused(p, b.tampered(change), 401, "changed to " + b.method + " " + b.target);
        }
        assertNoWork();
        var slash = pipeline().handle(signed(clock).target("/internal/v1/public/deals/").build());
        assertEquals(404, slash.status(), "even signed, a trailing slash is not the route");
    }

    @Test void aBodyChangedByOneByteOrAChangedSessionFails() {
        var p = pipeline();
        var base = signed(clock).method("PUT").target("/internal/v1/test/alerts").body("{\"sections\":[\"console\"]}").session("s".repeat(43));
        assertEquals(200, p.handle(base.build()).status());
        assertRefused(p, signed(clock).method("PUT").target("/internal/v1/test/alerts").body("{\"sections\":[\"console\"]}")
                .tampered(b -> b.body("{\"sections\":[\"consolf\"]}")), 401, "one byte of the body");
        assertRefused(p, signed(clock).method("PUT").target("/internal/v1/test/alerts").body("{\"sections\":[\"console\"]}")
                .tampered(b -> b.body("{\"sections\":[\"console\"]} ")), 401, "one byte added");
        assertRefused(p, signed(clock).tampered(b -> b.session("s".repeat(43))), 401, "a session added");
        assertRefused(p, signed(clock).session("s".repeat(43)).tampered(b -> b.session(null)), 401, "the session removed");
        assertRefused(p, signed(clock).session("s".repeat(43)).tampered(b -> b.session("s".repeat(42) + "t")), 401, "the session changed");
        assertNoWork();
    }

    @Test void onlyJsonBodiesWithinSixteenKilobytes() {
        var p = pipeline();
        for (String type : List.of("text/plain", "application/x-www-form-urlencoded", "multipart/form-data; boundary=x",
                "application/jsonx", "application/json; charset=latin1", "application/json, text/plain")) {
            var b = signed(clock).method("PUT").target("/internal/v1/test/alerts").body("{\"sections\":[]}");
            assertRefused(p, with(b, "Content-Type", type), 415, type);
        }
        var noType = signed(clock).method("PUT").target("/internal/v1/test/alerts").body("{\"sections\":[]}");
        var h = new LinkedHashMap<>(noType.headers(noType.signature()));
        h.remove("Content-Type");
        assertRefused(p, noType.raw(h), 415, "a body without a content type");

        String pad = "x".repeat(Pipeline.MAX_BODY - "{\"sections\":[\"\"]}".length());
        String exactly = "{\"sections\":[\"" + pad + "\"]}";
        assertEquals(Pipeline.MAX_BODY, exactly.length());
        assertEquals(200, p.handle(signed(clock).method("PUT").target("/internal/v1/test/alerts").body(exactly).build()).status(), "16 KB passes");
        String over = "{\"sections\":[\"" + pad + "x\"]}";
        assertRefused(p, signed(clock).method("PUT").target("/internal/v1/test/alerts").body(over).build(), 413, "16 KB + 1");
    }

    @Test void unknownJsonFieldsAreRefusedByName() {
        var r = pipeline().handle(signed(clock).method("PUT").target("/internal/v1/test/alerts").body("{\"sectoins\":[]}").build());
        assertEquals(400, r.status());
        assertTrue(r.bodyText().contains("sectoins"), r.bodyText());
        var hostile = pipeline().handle(signed(clock).method("PUT").target("/internal/v1/test/alerts").body("{\"<script>\":1}").build());
        assertEquals(400, hostile.status());
        assertFalse(hostile.bodyText().contains("<script>"), "a key name is never echoed raw: " + hostile.bodyText());
    }

    @Test void methodsThatAreNotAllowed() {
        var p = pipeline();
        for (String m : List.of("PATCH", "HEAD", "OPTIONS", "TRACE", "CONNECT", "get", "PROPFIND"))
            assertRefused(p, signed(clock).method(m).target("/internal/v1/public/free").build(), 405, m);
        assertRefused(p, signed(clock).method("POST").target("/internal/v1/public/free").build(), 405, "POST on a read");
        assertNoWork();
    }

    @Test void brokenBodiesAndBadPathsCostNothing() {
        var p = pipeline();
        var b = signed(clock).method("PUT").target("/internal/v1/test/alerts").body("{}");
        InputStream broken = new InputStream() {
            @Override public int read() throws IOException { throw new IOException("connection reset"); }
            @Override public int read(byte[] buf, int off, int len) throws IOException { throw new IOException("connection reset"); }
        };
        assertRefused(p, new RawRequest("PUT", b.target, b.headers(b.signature()), broken), 400, "a dropped connection mid-body");
        for (String target : List.of("/internal/v1/public/../health", "/internal//v1/health", "/internal/v1/public/free%2f",
                "/internal/v1/%2e%2e/health", "/internal/v1/health\\", "internal/v1/health", "/internal/v1/health#x", "/internal/v1/public/free?%ZZ"))
            assertRefused(p, signed(clock).target(target).build(), 400, target);
        assertRefused(p, new RawRequest("GET", "/internal/v1/health", Map.of(), new ByteArrayInputStream(new byte[0])), 401, "no headers at all");
        assertNoWork();
    }

    private void assertNoWork() {
        assertEquals(0, dataCalls.get(), "a rejected request read data");
        assertEquals(0, healthCalls.get(), "a rejected request pinged MongoDB or Discord");
    }
}
