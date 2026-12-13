package org.bunnys.bunnynexus.botapi;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.bunnys.bunnynexus.deals.DealStore;
import org.bunnys.bunnynexus.freebies.FreebieStore;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.time.Instant;
import java.util.*;

import static org.junit.jupiter.api.Assertions.*;

/** Sections 5.4 and 6.2: the endpoints, the exact DTO key sets, validation and the cold start. */
class PublicReadsTest {
    static final ObjectMapper MAPPER = new ObjectMapper();
    final MutableClock clock = new MutableClock(FakePublicData.NOW);
    final FakePublicData data = FakePublicData.standard();
    Health.Status health = new Health.Status(true, true);

    PublicReads reads() {
        return new PublicReads(data, List.of(new CommandList.Entry("/freegames setup", "Set up free-game alerts")), () -> health);
    }

    static ApiRequest get(String path, String... query) {
        Map<String, List<String>> q = new LinkedHashMap<>();
        for (int i = 0; i < query.length; i += 2) q.computeIfAbsent(query[i], k -> new ArrayList<>()).add(query[i + 1]);
        return ApiRequest.get(path, q);
    }

    ApiResponse call(String path, String... query) throws Exception {
        var router = new Router();
        reads().register(router);
        var match = assertInstanceOf(Router.Match.class, router.match("GET", path));
        var plain = get(path, query);
        return match.route().handler().handle(new ApiRequest("GET", path, match.params(), plain.query(), new byte[0], java.util.Optional.empty(), "test", java.time.Instant.EPOCH));
    }

    JsonNode json(String path, String... query) throws Exception { return MAPPER.readTree(call(path, query).bodyText()); }

    static Set<String> keys(JsonNode node) {
        Set<String> out = new TreeSet<>();
        node.fieldNames().forEachRemaining(out::add);
        return out;
    }

    @Test void freeGamesHaveExactlyTheDocumentedKeys() throws Exception {
        JsonNode body = json("/internal/v1/public/free");
        assertEquals(Set.of("updatedAt", "loading", "games"), keys(body));
        for (JsonNode game : body.get("games")) {
            assertEquals(Set.of("id", "title", "store", "section", "platforms", "worth", "endsAt", "endEstimated", "image", "claimUrl", "horror", "detailsId", "genres",
                    "popularity", "postTitle", "description", "regions", "checkoutUrl", "postedAt", "bonus", "keyGiveaway", "poweredBy", "rating", "mobile", "art",
                    "publicId", "access", "mature", "claimSponsored", "repeat"), keys(game));
            assertEquals(Set.of("kind", "service", "until"), keys(game.get("access")));
            assertEquals(Set.of("blocked", "only"), keys(game.get("regions")));
            assertEquals(Set.of("id", "name", "emoji"), keys(game.get("store")));
        }
        assertEquals(6, body.get("games").size());
        JsonNode epic = body.get("games").get(0);
        assertEquals("epic", epic.at("/store/id").asText());
        assertEquals("Epic Games Store", epic.at("/store/name").asText());
        assertTrue(epic.at("/store/emoji").asText().startsWith("https://cdn.discordapp.com/emojis/"), epic.at("/store/emoji").asText());
        assertEquals("major-pc", epic.get("section").asText());
        assertEquals("2026-12-05T16:00:00Z", epic.get("endsAt").asText());
        assertTrue(body.get("games").get(2).get("horror").asBoolean());
        assertTrue(body.get("games").get(2).get("image").isNull());
        assertEquals("mobile", body.get("games").get(3).get("section").asText());
        assertFalse(body.get("loading").asBoolean());
    }

    @Test void listItemsCarryDetailsIdAndAtMostThreeGenres() throws Exception {
        JsonNode celeste = json("/internal/v1/public/free").get("games").get(0);
        assertEquals("epic:celeste", celeste.get("detailsId").asText());
        assertTrue(json("/internal/v1/public/free").get("games").get(1).get("detailsId").isNull(), "null, never missing");
        JsonNode hades = json("/internal/v1/public/deals").get("deals").get(0);
        assertEquals("steam:1145360", hades.get("detailsId").asText());
        assertEquals(2, hades.get("genres").size());
        for (JsonNode d : json("/internal/v1/public/deals").get("deals")) assertTrue(d.get("genres").size() <= 3);
    }

    @Test void aGamePageHasExactlyTheDocumentedKeys() throws Exception {
        var r = call("/internal/v1/public/games/steam:1145360");
        assertEquals(200, r.status());
        assertEquals(ApiResponse.Caching.PUBLIC, r.caching());
        JsonNode g = MAPPER.readTree(r.bodyText());
        assertEquals(Set.of("id", "title", "source", "updatedAt", "shortDescription", "about", "genres", "tags", "developers", "publishers",
                "releaseDate", "releaseText", "platforms", "screenshots", "trailer", "reviews", "mature", "languages", "controller", "links"), keys(g));
        assertEquals(Set.of("thumb", "full"), keys(g.get("screenshots").get(0)));
        assertEquals(Set.of("poster", "mp4", "webm", "hls"), keys(g.get("trailer")));
        assertEquals(Set.of("percent", "count", "summary"), keys(g.get("reviews")));
        assertEquals(Set.of("violence", "sexual", "horror", "level"), keys(g.get("mature")));
        assertEquals(Set.of("shown", "more"), keys(g.get("languages")));
        assertEquals(Set.of("store"), keys(g.get("links")));
        assertFalse(r.bodyText().toLowerCase().contains("metacritic"));
        assertFalse(r.bodyText().contains("\"http://"));
    }

    @Test void aGamePageNeedsAWellFormedKnownId() throws Exception {
        assertBad(call("/internal/v1/public/games/hades"), "detailsId");
        assertBad(call("/internal/v1/public/games/itch:1"), "detailsId");
        assertBad(call("/internal/v1/public/games/steam:" + "1".repeat(81)), "detailsId");
        assertBad(call("/internal/v1/public/games/steam:%2e%2e"), "detailsId");
        assertEquals(404, call("/internal/v1/public/games/steam:1").status());
        assertBad(call("/internal/v1/public/games/steam:1145360", "x", "1"), "x");
    }

    @Test void mediaOffTheAllowlistNeverReachesAGamePage() {
        var h = org.bunnys.bunnynexus.details.DetailsFixtures.hades();
        var tampered = new org.bunnys.bunnynexus.details.GameDetails(h.id(), h.title(), h.source(), h.updatedAt(), h.shortDescription(), h.about(),
                h.genres(), h.tags(), h.developers(), h.publishers(), h.releaseDate(), h.releaseText(), h.platforms(),
                List.of(new org.bunnys.bunnynexus.details.GameDetails.Screenshot("https://evil.example.com/a.jpg", "https://evil.example.com/b.jpg")),
                new org.bunnys.bunnynexus.details.GameDetails.Trailer("http://shared.akamai.steamstatic.com/p.jpg", null, null, null), h.reviews(),
                h.mature(), h.languages(), h.controller(), new org.bunnys.bunnynexus.details.GameDetails.Links("javascript:alert(1)"));
        var dto = PublicReads.game(tampered);
        assertTrue(dto.screenshots().isEmpty());
        assertNull(dto.trailer());
        assertNull(dto.links().store());
    }

    @Test void noInternalFieldEverLeaks() throws Exception {
        String text = call("/internal/v1/public/free").bodyText();
        for (String internal : List.of("reviewMessageId", "decidedBy", "state", "reviewChannelId", "sourceId", "revision", "fanoutDone", "PENDING"))
            assertFalse(text.contains(internal), internal);
    }

    @Test void dealsStatsCommandsAndHealthHaveExactKeys() throws Exception {
        JsonNode deals = json("/internal/v1/public/deals");
        assertEquals(Set.of("updatedAt", "loading", "currency", "deals"), keys(deals));
        for (JsonNode d : deals.get("deals")) {
            assertEquals(Set.of("id", "title", "store", "priceCents", "normalCents", "percentOff", "rating", "endsAt", "url", "detailsId", "genres", "image", "popularity", "publicId"), keys(d));
            assertEquals(Set.of("id", "name"), keys(d.get("store")));
        }
        JsonNode stats = json("/internal/v1/public/stats");
        assertEquals(Set.of("servers", "members", "month"), keys(stats));
        assertEquals(Set.of("games", "worth"), keys(stats.get("month")));
        JsonNode commands = json("/internal/v1/public/commands");
        assertEquals(Set.of("commands"), keys(commands));
        assertEquals(Set.of("usage", "description"), keys(commands.get("commands").get(0)));
        assertEquals(Set.of("discord", "mongo"), keys(json("/internal/v1/health")));
    }

    @Test void storesFilterAndBadValuesNameTheField() throws Exception {
        assertEquals(1, json("/internal/v1/public/free", "store", "epic").get("games").size());
        assertEquals(1, json("/internal/v1/public/deals", "store", "gog").get("deals").size());
        assertBad(call("/internal/v1/public/free", "store", "nope"), "store");
        assertBad(call("/internal/v1/public/free", "store", "psplus"), "store");
        assertBad(call("/internal/v1/public/deals", "store", "Steam"), "store");
        assertBad(call("/internal/v1/public/free", "stroe", "epic"), "stroe");
        assertBad(call("/internal/v1/public/free", "store", "epic", "store", "steam"), "store");
        assertBad(call("/internal/v1/public/stats", "x", "1"), "x");
    }

    @Test void dealLimitIsOneToAHundred() throws Exception {
        for (int i = 0; i < 150; i++) data.deals.add(FakePublicData.deal("steam:" + (1000 + i), "Game " + i, DealStore.STEAM, "https://store.steampowered.com/app/" + i));
        assertEquals(PublicReads.DEFAULT_LIMIT, json("/internal/v1/public/deals").get("deals").size());
        assertEquals(100, json("/internal/v1/public/deals", "limit", "100").get("deals").size());
        assertEquals(1, json("/internal/v1/public/deals", "limit", "1").get("deals").size());
        for (String bad : List.of("0", "101", "-1", "1e2", "", "5000"))
            assertBad(call("/internal/v1/public/deals", "limit", bad), "limit");
    }

    @Test void aColdStartIsLoadingNeverAnError() throws Exception {
        data.free.clear();
        data.freeUpdatedAt = Optional.empty();
        data.deals.clear();
        data.dealsUpdatedAt = Optional.empty();
        var free = call("/internal/v1/public/free");
        assertEquals(200, free.status());
        assertEquals("{\"updatedAt\":null,\"loading\":true,\"games\":[]}", free.bodyText());
        assertEquals("{\"updatedAt\":null,\"loading\":true,\"currency\":\"USD\",\"deals\":[]}", call("/internal/v1/public/deals").bodyText());
    }

    @Test void healthIs503WhenEitherSideIsDown() throws Exception {
        assertEquals(200, call("/internal/v1/health").status());
        health = new Health.Status(true, false);
        var down = call("/internal/v1/health");
        assertEquals(503, down.status());
        assertEquals("{\"discord\":true,\"mongo\":false}", down.bodyText());
        assertEquals(ApiResponse.Caching.NO_STORE, down.caching());
    }

    @Test void healthIsCheckedAtMostEveryFiveSeconds() {
        int[] pings = {0};
        var h = new Health(() -> true, () -> { pings[0]++; return true; }, clock);
        h.get();
        h.get();
        assertEquals(1, pings[0]);
        clock.advance(Health.KEEP);
        assertTrue(h.get().healthy());
        assertEquals(2, pings[0]);
        var broken = new Health(() -> true, () -> { throw new IllegalStateException("mongo down"); }, clock);
        assertFalse(broken.get().mongo());
    }

    @Test void publicReadsAreCacheableErrorsAreNot() throws Exception {
        assertEquals(ApiResponse.Caching.PUBLIC, call("/internal/v1/public/free").caching());
        assertEquals(ApiResponse.Caching.NO_STORE, call("/internal/v1/public/free", "store", "x").caching());
    }

    @Test void theFreeListIsKeptSixtySecondsAndUsesTheTwoHundredLimit() {
        assertEquals(Duration.ofSeconds(60), LivePublicData.FREE_KEPT);
        assertEquals(200, LivePublicData.FREE_LIMIT);
        assertEquals(Set.of(FreebieStore.EPIC), Set.of(PublicReads.freeStore("epic").orElseThrow()));
    }

    private static void assertBad(ApiResponse r, String field) throws Exception {
        assertEquals(400, r.status());
        JsonNode body = MAPPER.readTree(r.bodyText());
        assertEquals("bad_request", body.get("error").asText());
        assertTrue(body.get("message").asText().contains(field), body.get("message").asText());
    }
}
