package org.bunnys.bunnynexus.web;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.bunnys.bunnynexus.deals.DealStore;
import org.bunnys.bunnynexus.freebies.FreebieOffer;
import org.bunnys.bunnynexus.freebies.FreebieStore;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.time.Instant;
import java.util.*;

import static org.bunnys.bunnynexus.web.TestRequests.*;
import static org.junit.jupiter.api.Assertions.*;

/** Section 5.2 and 13 ("API DTOs"): only the listed fields, only live approved offers. */
class ApiTest {
    private static final ObjectMapper JSON = new ObjectMapper();
    private final MutableClock clock = new MutableClock(SiteMappingTest.NOW);
    private final FakeSiteData data = new FakeSiteData(clock);
    private Pipeline pipeline;

    @BeforeEach void setUp() throws Exception {
        // Straight from the bot's records, with internal fields filled in, through the production mapping.
        var offers = List.of(
                SiteMappingTest.live("epic:approved", FreebieStore.EPIC, FreebieOffer.State.APPROVED),
                SiteMappingTest.live("steam:pending", FreebieStore.STEAM, FreebieOffer.State.PENDING),
                SiteMappingTest.live("steam:completed", FreebieStore.STEAM, FreebieOffer.State.COMPLETED),
                SiteMappingTest.live("gog:rejected", FreebieStore.GOG, FreebieOffer.State.REJECTED));
        data.free = new ArrayList<>(SiteMapping.freebies(offers, SiteMappingTest.NOW));
        for (int i = 0; i < 120; i++)
            data.deals.add(FakeSiteData.deal("steam:" + i, "Deal " + i, i % 2 == 0 ? DealStore.STEAM : DealStore.GOG, "https://store.example.com/" + i));
        Assets assets = Assets.load();
        Layout layout = new Layout(CONFIG, assets);
        var parts = new WebSite.Parts(CONFIG, assets, layout, data, new PageCache(), List.of(), (k, s) -> {}, () -> true);
        pipeline = new Pipeline(CONFIG, WebSite.routes(parts), new RateLimiter(clock), new ClientIp(false, List.of()), new SiteErrors(layout),
                o -> {}, 8, Duration.ofSeconds(2), clock);
    }

    private JsonNode call(String target, int status) throws Exception {
        var r = pipeline.handle(get(target, "X-Real-IP", "198.51.100." + (target.hashCode() & 127)));
        assertEquals(status, r.status(), target + ": " + r.bodyText());
        assertEquals(WebResponse.JSON, r.headerValue("Content-Type"));
        assertEquals("nosniff", r.headerValue("X-Content-Type-Options"));
        assertEquals(SecurityHeaders.API_CSP, r.headerValue("Content-Security-Policy"));
        assertEquals("*", r.headerValue("Access-Control-Allow-Origin"));
        return JSON.readTree(r.body());
    }

    private static Set<String> keys(JsonNode node) {
        Set<String> out = new TreeSet<>();
        node.fieldNames().forEachRemaining(out::add);
        return out;
    }

    @Test void freeListsOnlyApprovedGamesWithTheAllowedFields() throws Exception {
        JsonNode body = call("/api/v1/free", 200);
        assertEquals(Set.of("updatedAt", "games"), keys(body));
        List<String> ids = new ArrayList<>();
        for (JsonNode g : body.get("games")) {
            ids.add(g.get("id").asText());
            assertEquals(Set.of("id", "title", "store", "platforms", "worth", "endsAt", "endEstimated", "image", "claimUrl", "pageUrl"), keys(g));
            assertEquals(Set.of("id", "name"), keys(g.get("store")));
            assertTrue(g.get("claimUrl").asText().startsWith("https://"));
        }
        assertEquals(List.of("epic:approved", "steam:completed"), ids, "PENDING and REJECTED never appear");
        String raw = body.toString();
        for (String internal : List.of("reviewMessageId", "decidedBy", "state", "reviewChannelId", "revision", "fanoutDone", "sourceId",
                "111111111111111111", "333333333333333333", "PENDING", "APPROVED", "description"))
            assertFalse(raw.contains(internal), internal + " leaked");
        assertEquals("Epic Games Store", body.get("games").get(0).get("store").get("name").asText());
        assertEquals("2026-11-30T12:00:00Z", body.get("games").get(0).get("endsAt").asText());
        assertEquals("2026-11-28T11:57:00Z", body.get("updatedAt").asText());
    }

    @Test void freeFiltersByStore() throws Exception {
        JsonNode body = call("/api/v1/free?store=steam&unknown=ignored", 200);
        assertEquals(1, body.get("games").size());
        assertEquals(0, call("/api/v1/free?store=gog", 200).get("games").size());
    }

    @Test void badValuesNameTheField() throws Exception {
        assertEquals("{\"error\":\"bad_request\",\"field\":\"store\"}", call("/api/v1/free?store=nope", 400).toString());
        assertEquals("store", call("/api/v1/free?store=psplus", 400).get("field").asText(), "console news is not a store here");
        assertEquals("store", call("/api/v1/deals?store=Steam", 400).get("field").asText());
        for (String limit : List.of("0", "101", "-1", "abc", "1e2", "", "5000"))
            assertEquals("limit", call("/api/v1/deals?limit=" + limit, 400).get("field").asText(), limit);
    }

    @Test void dealsHonourLimitAndShape() throws Exception {
        JsonNode body = call("/api/v1/deals", 200);
        assertEquals(Set.of("updatedAt", "currency", "deals"), keys(body));
        assertEquals("USD", body.get("currency").asText());
        assertEquals(50, body.get("deals").size(), "default limit");
        JsonNode first = body.get("deals").get(0);
        assertEquals(Set.of("id", "title", "store", "priceCents", "normalCents", "percentOff", "rating", "endsAt", "url"), keys(first));
        assertTrue(first.get("endsAt").isNull());
        assertEquals(1499, first.get("priceCents").asLong());
        assertEquals(100, call("/api/v1/deals?limit=100", 200).get("deals").size());
        JsonNode gog = call("/api/v1/deals?store=gog&limit=3", 200);
        assertEquals(3, gog.get("deals").size());
        for (JsonNode d : gog.get("deals")) assertEquals("gog", d.get("store").get("id").asText());
    }

    @Test void stats() throws Exception {
        assertEquals("{\"servers\":1234,\"month\":{\"games\":18,\"worth\":\"$312\"}}", call("/api/v1/stats", 200).toString());
    }

    @Test void apiAnswersAreCachedLikePages() {
        var first = pipeline.handle(get("/api/v1/free"));
        assertEquals("public, max-age=60, stale-while-revalidate=300", first.headerValue("Cache-Control"));
        assertEquals(304, pipeline.handle(get("/api/v1/free", "If-None-Match", first.headerValue("ETag"))).status());
        assertEquals("no-store", pipeline.handle(get("/api/v1/free?store=x")).headerValue("Cache-Control"), "errors are not cached");
    }

    @Test void unknownApiPathsAnswerInJson() throws Exception {
        assertEquals("not_found", call("/api/v1/nope", 404).get("error").asText());
        assertEquals("not_found", call("/api/v2/free", 404).get("error").asText());
    }
}
