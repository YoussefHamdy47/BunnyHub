package org.bunnys.bunnynexus.botapi;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;

/** Contract v9: console game pages, and the links to them from every Console page card. */
class ConsoleGamePagesTest {
    static ApiResponse get(FakePublicData data, String path) {
        var clock = new MutableClock(FakePublicData.NOW);
        Router router = BotApi.routes(data, List.of(), () -> new Health.Status(true, true));
        var p = new Pipeline(router, new Signatures(TestRequests.KEYS, clock, clock.instant().minusSeconds(60)), new RateLimiter(clock), o -> {},
                Pipeline.MAX_IN_FLIGHT, Pipeline.READ_BUDGET, false, clock);
        return p.handle(TestRequests.signed(clock).target(path).build());
    }

    static JsonNode page(String publicId) throws Exception {
        var r = get(FakePublicData.standard(), "/internal/v1/public/console/games/" + publicId);
        assertEquals(200, r.status(), r.bodyText());
        return new ObjectMapper().readTree(r.bodyText());
    }

    @Test void aListedGameHasItsWaysWithTheirDatesAndTheStoresDetails() throws Exception {
        var p = page(FakePublicData.XBOX_LEAVING);
        assertEquals("listed", p.get("status").asText());
        assertTrue(p.get("goneAt").isNull());
        assertEquals("xbox", p.get("platform").asText());
        assertEquals("sniper-ghost-warrior-contracts-2", p.get("slug").asText());
        var ways = p.get("ways");
        assertEquals("subscription", ways.get(0).get("kind").asText());
        assertEquals("game-pass", ways.get(0).get("service").get("id").asText());
        assertEquals("2026-12-15", ways.get(0).get("day").asText(), "leaving on");
        assertTrue(ways.get(0).get("priceCents").isNull());
        assertEquals("deal", ways.get(1).get("kind").asText());
        assertEquals(1199, ways.get(1).get("priceCents").asLong());
        assertEquals(70, ways.get(1).get("percentOff").asInt());
        assertEquals("2026-12-10T08:00:00Z", ways.get(1).get("until").asText());
        assertEquals("M", p.get("esrb").asText());
        assertEquals("mature", p.get("mature").get("level").asText());
        var details = p.get("details");
        assertFalse(details.get("about").isEmpty(), "a mature game keeps its description");
        assertTrue(details.get("trailer").get("hls").asText().startsWith("https://cdn-dynmedia-1.microsoft.com/"));
        assertFalse(details.get("screenshots").isEmpty());
        assertTrue(p.get("rating").get("count").asLong() > 0);
    }

    @Test void trademarkSignsAreDroppedFromTheAddress() {
        assertEquals("middle-earth-shadow-of-mordor", PublicReads.slug("Middle-earth™: Shadow of Mordor™ ®"));
    }

    @Test void aPageWithoutDataSaysNothingRatherThanGuessing() throws Exception {
        var bare = page(FakePublicData.PS_PLUS_GAME);
        assertEquals("free", bare.get("ways").get(0).get("kind").asText());
        assertEquals("ps-plus-essential", bare.get("ways").get(0).get("service").get("id").asText());
        assertEquals("2027-01-05", bare.get("ways").get(0).get("day").asText(), "claim until");
        assertTrue(bare.get("rating").isNull());
        assertTrue(bare.get("mature").isNull(), "Teen: no notice");
        assertTrue(bare.get("details").get("trailer").isNull());
        assertTrue(bare.get("details").get("screenshots").isEmpty());

        var none = page(FakePublicData.PS_DEAL);
        assertTrue(none.get("details").isNull(), "details not read yet");
        assertTrue(none.get("esrb").isNull());
        assertTrue(none.get("mature").isNull());
    }

    @Test void anAdultsOnlyGameNeverShowsTheStoresDescription() throws Exception {
        var p = page(FakePublicData.ADULT);
        assertEquals("adult", p.get("mature").get("level").asText());
        assertEquals("adult", p.get("details").get("mature").get("level").asText());
        assertEquals("", p.get("details").get("shortDescription").asText(""));
        assertTrue(p.get("details").get("about").isEmpty());
        assertFalse(p.get("details").get("screenshots").isEmpty(), "store pictures stay; the site decides how to show them, as in v6");
    }

    @Test void aGoneGameKeepsItsPageWithTheLastWaysAndWhenItWent() throws Exception {
        var p = page(FakePublicData.GONE);
        assertEquals("gone", p.get("status").asText());
        assertEquals("2026-11-30T09:00:00Z", p.get("goneAt").asText());
        assertEquals("game-pass", p.get("ways").get(0).get("service").get("id").asText());
    }

    @Test void unknownOrMalformedIdsAreAPlain404AndUnreadableStorageIs503() {
        var data = FakePublicData.standard();
        for (String id : List.of("aaaaaaaaaa", "XBOXLEAVE2", "xboxleave", "xboxleave21", FakePublicData.CELESTE))
            assertEquals(404, get(data, "/internal/v1/public/console/games/" + id).status(), id);
        var down = new FakePublicData() {
            @Override public Optional<org.bunnys.bunnynexus.consolegames.ConsoleGameStore.Game> consoleGame(String publicId) { throw new IllegalStateException("down"); }
        };
        assertEquals(503, get(down, "/internal/v1/public/console/games/" + FakePublicData.XBOX_LEAVING).status());
        assertEquals(400, get(data, "/internal/v1/public/console/games/" + FakePublicData.XBOX_LEAVING + "?x=1").status());
    }

    @Test void everyConsoleCardWithAPageLinksIt() throws Exception {
        var console = new ObjectMapper().readTree(get(FakePublicData.standard(), "/internal/v1/public/console").bodyText());
        var essential = console.get("playstation").get("psPlus").get(0).get("games").get(0);
        assertEquals(FakePublicData.PS_PLUS_GAME, essential.get("publicId").asText());
        assertTrue(console.get("playstation").get("psPlus").get(1).get("games").get(0).get("publicId").isNull(), "no matching store product: no page");
        var leaving = console.get("xbox").get("gamePass").get("leaving");
        assertEquals(FakePublicData.XBOX_LEAVING, leaving.get(0).get("publicId").asText());
        assertTrue(leaving.get(1).get("publicId").isNull());
        assertEquals(FakePublicData.PS_DEAL, console.get("playstation").get("deals").get(0).get("publicId").asText());
        var deals = new ObjectMapper().readTree(get(FakePublicData.standard(), "/internal/v1/public/deals?limit=50").bodyText()).get("deals");
        for (JsonNode d : deals)
            if (!d.get("id").asText().startsWith("playstation:")) assertTrue(d.get("publicId").isNull(), d.get("id").asText());
    }
}
