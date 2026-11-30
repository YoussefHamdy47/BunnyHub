package org.bunnys.bunnynexus.web;

import org.bunnys.bunnynexus.freebies.FreebieStore;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.bunnys.bunnynexus.web.TestRequests.*;
import static org.junit.jupiter.api.Assertions.*;

/** Section 11: the hourly summary line and the aggregate WebStats counts. */
class WebStatsTest {
    private final MutableClock clock = new MutableClock(Instant.parse("2026-11-28T12:34:00Z"));
    private final FakeSiteData data = new FakeSiteData(clock);
    private final WebStats stats = new WebStats(clock);
    private final WebMetrics metrics = new WebMetrics();
    private Pipeline pipeline;

    @BeforeEach void setUp() throws Exception {
        data.free.add(FakeSiteData.game("epic:abc", "Celeste", FreebieStore.EPIC, null, "https://store.epicgames.com/p/celeste",
                clock.instant().plus(Duration.ofDays(2))));
        Assets assets = Assets.load();
        Layout layout = new Layout(CONFIG, assets);
        var parts = new WebSite.Parts(CONFIG, assets, layout, data, new PageCache(), List.of(), stats, () -> true);
        pipeline = new Pipeline(CONFIG, WebSite.routes(parts), new RateLimiter(clock), new ClientIp(false, List.of()), new SiteErrors(layout),
                metrics.andThen(stats), 8, Duration.ofSeconds(2), clock);
    }

    private void visit(String target, String... headers) { pipeline.handle(get(target, headers)); }

    @Test void countsPageViewsRefsAndClicksOnly() {
        visit("/free-games?ref=discord");
        visit("/free-games?ref=DISCORD");
        visit("/free-games?ref=topgg");
        visit("/free-games?ref=evil-campaign-1234");
        visit("/free-games/epic");
        visit("/go/free/epic:abc");
        visit("/go/free/epic:abc");
        visit("/api/v1/free");
        visit("/healthz");
        visit("/robots.txt");
        visit("/nope");
        visit("/invite");
        var rows = stats.drain();
        assertEquals(List.of(
                new WebStats.Row("2026-11-28T12|/free-games", Instant.parse("2026-11-28T12:00:00Z"), 4, Map.of("discord", 2L, "topgg", 1L), 0),
                new WebStats.Row("2026-11-28T12|/free-games/epic", Instant.parse("2026-11-28T12:00:00Z"), 1, Map.of(), 0),
                new WebStats.Row("2026-11-28T12|/go/free/epic", Instant.parse("2026-11-28T12:00:00Z"), 0, Map.of(), 2)), rows);
        assertTrue(stats.drain().isEmpty(), "drained");
    }

    @Test void a304IsStillAView() {
        String etag = pipeline.handle(get("/deals")).headerValue("ETag");
        visit("/deals", "If-None-Match", etag);
        assertEquals(2, stats.drain().getFirst().views());
    }

    @Test void hoursAreSeparateDocuments() {
        visit("/");
        clock.advance(Duration.ofHours(1));
        visit("/");
        assertEquals(List.of("2026-11-28T12|/", "2026-11-28T13|/"), stats.drain().stream().map(WebStats.Row::id).toList());
    }

    @Test void aFailedWriteKeepsTheCountsForTheNextFlush() {
        visit("/?ref=discord");
        assertThrows(IllegalStateException.class, () -> stats.flush(rows -> { throw new IllegalStateException("mongo down"); }));
        visit("/");
        List<WebStats.Row> written = new ArrayList<>();
        stats.flush(written::addAll);
        assertEquals(1, written.size());
        assertEquals(2, written.getFirst().views());
        assertEquals(Map.of("discord", 1L), written.getFirst().refs());
    }

    @Test void keysStayBounded() {
        for (int i = 0; i < 5_000; i++) {
            stats.click("free", "store" + i);
        }
        assertEquals(WebStats.MAX_KEYS, stats.drain().size());
    }

    @Test void hourlySummaryLine() {
        visit("/");
        String etag = pipeline.handle(get("/deals")).headerValue("ETag");
        visit("/deals", "If-None-Match", etag);
        visit("/api/v1/stats");
        for (int i = 0; i < 45; i++) visit("/commands", "X-Real-IP", "203.0.113.9");
        String line = metrics.drainLine();
        assertTrue(line.matches("\\[Web] 1h: 49 requests \\(pages 48 · api 1\\) · 304s 2% · 429s 5 · 5xx 0 · p95 \\d+ ms"), line);
        assertEquals("[Web] 1h: 0 requests (pages 0 · api 0) · 304s 0% · 429s 0 · 5xx 0 · p95 -", metrics.drainLine(), "reset each hour");
    }

    @Test void p95ComesFromTheHistogram() {
        for (int i = 0; i < 95; i++) metrics.accept(new Pipeline.Outcome(Router.RouteClass.PAGE, "/", "/", Map.of(), 200, 4_000_000, false));
        for (int i = 0; i < 5; i++) metrics.accept(new Pipeline.Outcome(Router.RouteClass.PAGE, "/", "/", Map.of(), 200, 900_000_000, false));
        assertTrue(metrics.drainLine().endsWith("p95 5 ms"));
        metrics.accept(new Pipeline.Outcome(Router.RouteClass.API, "/", "/", Map.of(), 503, 60_000_000_000L, false));
        assertTrue(metrics.drainLine().endsWith("5xx 1 · p95 over 10000 ms"));
    }
}
