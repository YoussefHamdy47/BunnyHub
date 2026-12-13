package org.bunnys.bunnynexus.botapi;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.bunnys.bunnynexus.details.GameDetailsSystem;
import org.bunnys.bunnynexus.freebies.FreebieOffer;
import org.bunnys.bunnynexus.freebies.FreebieStore;
import org.bunnys.bunnynexus.freebies.PublicIds;
import org.bunnys.bunnynexus.freebies.PublicOffer;
import org.junit.jupiter.api.Test;

import java.net.URI;
import java.time.Duration;
import java.time.Instant;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.bunnys.bunnynexus.botapi.PublicMappingTest.NOW;
import static org.junit.jupiter.api.Assertions.*;

/** Contract v6: free-game pages, access labels, mature levels, page IDs and store links. */
class GamePagesTest {
    private static FreebieOffer text(FreebieStore store, String title, String description, String instructions) {
        return new FreebieOffer("gamerpower:7", "7", store, "PC", title, description, instructions, Optional.of("$9.99"), Optional.empty(),
                URI.create("https://store.example.com/7"), URI.create("https://www.gamerpower.com/7"), Optional.of(NOW.plus(Duration.ofDays(2))),
                NOW.minus(Duration.ofDays(1)), FreebieOffer.State.APPROVED, Optional.empty(), Optional.empty(), Optional.of("333333333333333333"),
                false, false, 3);
    }

    private static String access(FreebieStore store, String title, String description, String instructions) {
        var a = PublicMapping.access(text(store, title, description, instructions));
        return a.kind() + a.service().map(s -> ":" + s.id()).orElse("");
    }

    @Test void subscriptionOnlyWhenTheTextSaysOneIsNeeded() {
        assertEquals("free", access(FreebieStore.EPIC, "Celeste", "A climbing game.", "Claim it on Epic."));
        assertEquals("subscription:psplus", access(FreebieStore.PLAYSTATION, "Sky Arena", "Free for PS Plus members this month.", ""));
        assertEquals("subscription:psplus", access(FreebieStore.PLAYSTATION, "Sky Arena", "", "Requires an active PlayStation Plus membership."));
        assertEquals("subscription:gamepass", access(FreebieStore.XBOX, "Perk pack", "An Xbox Game Pass subscription is required.", ""));
        assertEquals("subscription:nso", access(FreebieStore.SWITCH, "Retro pack", "Nintendo Switch Online members can claim it.", ""));
        assertEquals("subscription:prime", access(FreebieStore.OTHER, "Loot", "You need Amazon Prime.", ""));
        // Named but not said to be needed: never "Free", never a guessed subscription.
        assertEquals("unknown", access(FreebieStore.EPIC, "Celeste", "Also on Game Pass.", ""));
        assertEquals("unknown", access(FreebieStore.OTHER, "Prime Gaming: Loot", "", ""));
        // A console offer with nothing said is unknown, not free.
        assertEquals("unknown", access(FreebieStore.PLAYSTATION, "Neon Drift", "A racing game.", "Add it to your library."));
        assertEquals("unknown", access(FreebieStore.XBOX, "Neon Drift", null, null));
        // The need must be in the same sentence as the service.
        assertEquals("unknown", access(FreebieStore.EPIC, "Celeste", "Members love it. Also on Game Pass.", ""));
        assertEquals("free", access(FreebieStore.ANDROID, "Pocket Racer", "Needs Android 10.", ""));
    }

    @Test void kindIsBonusKeyOrGame() {
        var bonus = text(FreebieStore.EPIC, "Pack", "", FreebieOffer.BONUS_STEPS);
        var mapped = PublicMapping.freebies(List.of(bonus), NOW).getFirst();
        assertEquals("bonus", PublicMapping.kind(mapped));
        var key = PublicMapping.freebies(List.of(text(FreebieStore.STEAM, "Celeste Key Giveaway", "", "")), NOW).getFirst();
        assertEquals("key", PublicMapping.kind(key));
        var game = PublicMapping.freebies(List.of(text(FreebieStore.OTHER, "Celeste", "", "")), NOW).getFirst();
        assertEquals("game", PublicMapping.kind(game));
    }

    private static PublicOffer published(FreebieOffer o, String publicId, Optional<Instant> goneAt) {
        return new PublicOffer(o, o.title(), "The store's description.", Optional.empty(), List.of(), List.of(), Optional.empty(), List.of(), NOW,
                Optional.of(publicId), goneAt, Optional.empty());
    }

    private static FreebieOffer ending(Instant ends, boolean gone, boolean estimated) {
        var o = text(FreebieStore.EPIC, "Celeste", "", "");
        return new FreebieOffer(o.id(), o.sourceId(), o.store(), o.platforms(), o.title(), o.description(), o.instructions(), o.worth(), o.image(),
                o.claimUrl(), o.pageUrl(), Optional.ofNullable(ends), o.discoveredAt(), o.state(), o.reviewMessageId(), o.reviewChannelId(),
                o.decidedBy(), false, gone, 3, estimated);
    }

    @Test void endedAtIsTheEarliestKnownEndAndNoneForOldEarlyEnds() {
        Instant passed = NOW.minus(Duration.ofHours(5)), goneAt = NOW.minus(Duration.ofHours(8));
        assertEquals(Optional.of(passed), PublicMapping.endedAt(ending(passed, false, false), Optional.empty(), NOW), "ended by date");
        assertEquals(Optional.of(goneAt), PublicMapping.endedAt(ending(passed, true, false), Optional.of(goneAt), NOW), "went before its date");
        assertEquals(Optional.of(passed), PublicMapping.endedAt(ending(passed, true, false), Optional.of(NOW.minusSeconds(60)), NOW), "date first");
        assertEquals(Optional.of(goneAt), PublicMapping.endedAt(ending(NOW.plus(Duration.ofDays(1)), true, false), Optional.of(goneAt), NOW));
        assertEquals(Optional.empty(), PublicMapping.endedAt(ending(passed, true, false), Optional.empty(), NOW), "old early end: no date");
        assertEquals(Optional.empty(), PublicMapping.endedAt(ending(null, true, false), Optional.empty(), NOW));
        assertEquals(Optional.of(goneAt), PublicMapping.endedAt(ending(passed, true, true), Optional.of(goneAt), NOW), "an estimate is never an end date");
    }

    @Test void anEndedPageKeepsItsGameButTheListDropsIt() {
        var o = ending(NOW.minus(Duration.ofHours(1)), false, false);
        var page = PublicMapping.page(published(o, "k7xq2mfa4b", Optional.empty()), NOW, PublicMapping.NO_DETAILS, StoreLinks.off()).orElseThrow();
        assertTrue(page.ended());
        assertEquals(Optional.of(NOW.minus(Duration.ofHours(1))), page.endedAt());
        assertEquals(Optional.of("k7xq2mfa4b"), page.game().page().publicId());
        assertTrue(PublicMapping.offers(List.of(published(o, "k7xq2mfa4b", Optional.empty())), NOW, PublicMapping.NO_DETAILS, StoreLinks.off()).isEmpty());
        var dto = PublicReads.game(page.game(), true);
        assertNull(dto.claimUrl(), "an ended game has no Claim");
        assertNull(dto.checkoutUrl());
    }

    @Test void pagesAreOnlyForApprovedFreeGames() {
        for (FreebieOffer.State state : FreebieOffer.State.values()) {
            var o = text(FreebieStore.EPIC, "Celeste", "", "");
            o = new FreebieOffer(o.id(), o.sourceId(), o.store(), o.platforms(), o.title(), o.description(), o.instructions(), o.worth(), o.image(),
                    o.claimUrl(), o.pageUrl(), o.endsAt(), o.discoveredAt(), state, o.reviewMessageId(), o.reviewChannelId(), o.decidedBy(), false, false, 3);
            assertEquals(PublicMapping.approved(state), PublicMapping.page(published(o, "k7xq2mfa4b", Optional.empty()), NOW, PublicMapping.NO_DETAILS,
                    StoreLinks.off()).isPresent(), state.name());
        }
        var news = text(FreebieStore.PS_PLUS, "December", "", "");
        assertTrue(PublicMapping.page(published(news, "k7xq2mfa4b", Optional.empty()), NOW, PublicMapping.NO_DETAILS, StoreLinks.off()).isEmpty());
    }

    @Test void adultGamesNeverShowTheStoreDescription() {
        PublicMapping.Refs refs = id -> Optional.of(new GameDetailsSystem.Ref("steam:7", List.of(), List.of(), Optional.empty(), Optional.of("adult")));
        var adult = PublicMapping.offers(List.of(published(text(FreebieStore.STEAM, "Night Club", "", ""), "k7xq2mfa4b", Optional.empty())),
                NOW, refs, StoreLinks.off()).getFirst();
        assertEquals("", adult.extra().description());
        assertEquals(Optional.of("adult"), adult.page().mature());
        PublicMapping.Refs mature = id -> Optional.of(new GameDetailsSystem.Ref("steam:7", List.of(), List.of(), Optional.empty(), Optional.of("mature")));
        var m = PublicMapping.offers(List.of(published(text(FreebieStore.STEAM, "Dark Halls", "", ""), "k7xq2mfa4b", Optional.empty())),
                NOW, mature, StoreLinks.off()).getFirst();
        assertEquals("The store's description.", m.extra().description());
        assertEquals(Optional.of("mature"), m.page().mature());
        PublicMapping.Refs none = id -> Optional.of(new GameDetailsSystem.Ref("steam:7", List.of(), List.of(), Optional.empty(), Optional.of("none")));
        assertEquals(Optional.empty(), PublicMapping.offers(List.of(published(text(FreebieStore.STEAM, "Calm", "", ""), "k7xq2mfa4b", Optional.empty())),
                NOW, none, StoreLinks.off()).getFirst().page().mature(), "no descriptors: no label");
        assertEquals(Optional.empty(), PublicMapping.freebies(List.of(text(FreebieStore.STEAM, "Unknown", "", "")), NOW).getFirst().page().mature(),
                "not known: no label");
    }

    @Test void publicIdsAreTenBase32CharactersAndStable() {
        var seen = new HashSet<String>();
        for (int i = 0; i < 2000; i++) {
            String id = PublicIds.candidate("gamerpower:" + i, 0);
            assertTrue(PublicIds.FORMAT.matcher(id).matches(), id);
            seen.add(id);
        }
        assertEquals(2000, seen.size());
        assertEquals(PublicIds.candidate("epic:celeste", 0), PublicIds.candidate("epic:celeste", 0));
        assertNotEquals(PublicIds.candidate("epic:celeste", 0), PublicIds.candidate("epic:celeste", 1), "a clash moves on to a new value");
    }

    @Test void slugsArePlainAndShort() {
        assertEquals("celeste", PublicReads.slug("Celeste"));
        assertEquals("pokemon-tcg-pocket-edition", PublicReads.slug("Pokémon TCG: Pocket — Edition!"));
        assertEquals("game", PublicReads.slug("ゲーム"));
        String longName = PublicReads.slug("A very long name ".repeat(10));
        assertTrue(longName.length() <= 60 && !longName.endsWith("-"), longName);
    }

    @Test void affiliateLinksAreOffUntilSetAndNeedHttpsWithTheUrl() {
        URI target = URI.create("https://store.epicgames.com/p/celeste");
        assertEquals(new StoreLinks.Link(target, false), StoreLinks.off().claim(FreebieStore.EPIC, target));
        var links = StoreLinks.of(Map.of(
                "STORE_AFFILIATE_EPIC", "https://aff.example.com/go?to={url}&tag=bn",
                "STORE_AFFILIATE_STEAM", "http://aff.example.com/go?to={url}",
                "STORE_AFFILIATE_GOG", "https://aff.example.com/fixed",
                "STORE_AFFILIATE_DRM_FREE", "https://aff.example.com/d?u={url}")::get);
        var epic = links.claim(FreebieStore.EPIC, target);
        assertTrue(epic.sponsored());
        assertEquals("https://aff.example.com/go?to=https%3A%2F%2Fstore.epicgames.com%2Fp%2Fceleste&tag=bn", epic.url().toString());
        assertFalse(links.claim(FreebieStore.STEAM, target).sponsored(), "not https: plain link");
        assertFalse(links.claim(FreebieStore.GOG, target).sponsored(), "no {url}: plain link");
        assertTrue(links.claim(FreebieStore.DRM_FREE, target).sponsored());
        assertEquals("STORE_AFFILIATE_DRM_FREE", StoreLinks.setting(FreebieStore.DRM_FREE));
        var dto = PublicReads.game(PublicMapping.offers(List.of(published(text(FreebieStore.EPIC, "Celeste", "", ""), "k7xq2mfa4b", Optional.empty())),
                NOW, PublicMapping.NO_DETAILS, links).getFirst(), false);
        assertTrue(dto.claimSponsored());
        assertTrue(dto.claimUrl().startsWith("https://aff.example.com/"));
    }

    // ---- the route ----

    private static ApiResponse get(FakePublicData data, String path) {
        var clock = new MutableClock(FakePublicData.NOW);
        Router router = BotApi.routes(data, List.of(), () -> new Health.Status(true, true));
        var p = new Pipeline(router, new Signatures(TestRequests.KEYS, clock, clock.instant().minusSeconds(60)), new RateLimiter(clock), o -> {},
                Pipeline.MAX_IN_FLIGHT, Pipeline.READ_BUDGET, false, clock);
        return p.handle(TestRequests.signed(clock).target(path).build());
    }

    @Test void theRouteGivesAPlain404ForUnknownOrMalformedIds() throws Exception {
        var data = FakePublicData.standard();
        for (String id : List.of("aaaaaaaaaa", "K7XQ2MFA4B", "k7xq2mfa4", "k7xq2mfa4b1", "k7xq2mfa4!"))
            assertEquals(404, get(data, "/internal/v1/public/free/" + id).status(), id);
        var notFound = new ObjectMapper().readTree(get(data, "/internal/v1/public/free/aaaaaaaaaa").bodyText());
        assertEquals("not_found", notFound.get("error").asText());
    }

    @Test void theRouteSays503WhenStorageCantBeRead() {
        var data = new FakePublicData() {
            @Override public Optional<PublicData.FreePage> freePage(String publicId) { throw new IllegalStateException("down"); }
        };
        assertEquals(503, get(data, "/internal/v1/public/free/k7xq2mfa4b").status());
    }

    @Test void aPageListsTheSameGameInOtherStores() throws Exception {
        JsonNode page = new ObjectMapper().readTree(get(FakePublicData.standard(), "/internal/v1/public/free/" + FakePublicData.CELESTE).bodyText());
        assertEquals("live", page.get("status").asText());
        assertEquals("celeste", page.get("slug").asText());
        assertEquals(1, page.get("others").size());
        assertEquals("steam", page.get("others").get(0).get("store").get("id").asText());
        assertEquals("cstm4eam2b", page.get("others").get(0).get("publicId").asText());
        JsonNode ended = new ObjectMapper().readTree(get(FakePublicData.standard(), "/internal/v1/public/free/" + FakePublicData.OLD_QUEST).bodyText());
        assertEquals("ended", ended.get("status").asText());
        assertTrue(ended.get("game").get("claimUrl").isNull());
        assertEquals("2026-12-02T09:30:00Z", ended.get("endedAt").asText());
    }
}
