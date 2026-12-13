package org.bunnys.bunnynexus.botapi;

import org.bunnys.bunnynexus.deals.Deal;
import org.bunnys.bunnynexus.deals.DealSnapshot;
import org.bunnys.bunnynexus.deals.DealStore;
import org.bunnys.bunnynexus.freebies.FreebieOffer;
import org.bunnys.bunnynexus.freebies.FreebieStore;
import org.junit.jupiter.api.Test;

import java.net.URI;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;

/** Section 6.2: only live, approved offers (never PENDING), and only https links, reach the API. */
class PublicMappingTest {
    static final Instant NOW = Instant.parse("2026-11-30T12:00:00Z");

    static FreebieOffer offer(String id, FreebieStore store, FreebieOffer.State state, String claim, String image, Instant ends, boolean gone) {
        return new FreebieOffer(id, "src-" + id, store, "PC", id + " Giveaway", "description", "steps", Optional.of("$9.99"),
                Optional.ofNullable(image).map(URI::create), URI.create(claim), URI.create("https://www.gamerpower.com/" + id.replace(':', '-')),
                Optional.ofNullable(ends), NOW.minus(Duration.ofDays(1)), state, Optional.of("111111111111111111"),
                Optional.of("222222222222222222"), Optional.of("333333333333333333"), false, gone, 3);
    }

    static FreebieOffer live(String id, FreebieStore store, FreebieOffer.State state) {
        return offer(id, store, state, "https://store.example.com/" + id, "https://img.example.com/" + id + ".jpg", NOW.plus(Duration.ofDays(2)), false);
    }

    @Test void onlyLiveApprovedOffersArePublicNeverPending() {
        var offers = List.of(
                live("a", FreebieStore.STEAM, FreebieOffer.State.APPROVED),
                live("b", FreebieStore.STEAM, FreebieOffer.State.COMPLETED),
                live("c", FreebieStore.STEAM, FreebieOffer.State.PENDING),
                live("d", FreebieStore.STEAM, FreebieOffer.State.REJECTED),
                live("e", FreebieStore.STEAM, FreebieOffer.State.STOPPED),
                live("f", FreebieStore.STEAM, FreebieOffer.State.EXPIRED),
                offer("g", FreebieStore.STEAM, FreebieOffer.State.APPROVED, "https://s.example.com/g", null, NOW.minusSeconds(1), false),
                offer("h", FreebieStore.STEAM, FreebieOffer.State.APPROVED, "https://s.example.com/h", null, null, true),
                live("i", FreebieStore.PS_PLUS, FreebieOffer.State.APPROVED));
        assertEquals(List.of("a", "b"), PublicMapping.freebies(offers, NOW).stream().map(PublicData.PublicFreebie::id).toList());
        for (FreebieOffer.State state : FreebieOffer.State.values())
            assertEquals(state == FreebieOffer.State.APPROVED || state == FreebieOffer.State.COMPLETED, PublicMapping.approved(state), state.name());
    }

    @Test void urlsMustBeHttps() {
        var offers = List.of(
                offer("js", FreebieStore.EPIC, FreebieOffer.State.APPROVED, "javascript:alert(1)", null, null, false),
                offer("http", FreebieStore.EPIC, FreebieOffer.State.APPROVED, "http://store.example.com/x", null, null, false),
                offer("img", FreebieStore.EPIC, FreebieOffer.State.APPROVED, "https://store.example.com/x", "data:image/png;base64,AAAA", null, false),
                offer("track", FreebieStore.EPIC, FreebieOffer.State.APPROVED, "https://store.example.com/y", "http://tracker.example.com/p.gif", null, false),
                offer("user", FreebieStore.EPIC, FreebieOffer.State.APPROVED, "https://user@store.example.com/z", null, null, false));
        var mapped = PublicMapping.freebies(offers, NOW);
        assertEquals(List.of("img", "track"), mapped.stream().map(PublicData.PublicFreebie::id).toList(), "no https claim link, no listing");
        assertTrue(mapped.stream().allMatch(f -> f.image().isEmpty()), "non-https art is dropped");
        assertEquals("img", mapped.getFirst().title(), "the \" Giveaway\" suffix is dropped");
    }

    @Test void horrorFollowsTheCardsRule() {
        var scary = new FreebieOffer("x", "src", FreebieStore.STEAM, "PC", "Dark Halls", "A horror adventure", "steps", Optional.empty(),
                Optional.empty(), URI.create("https://s.example.com/x"), URI.create("https://s.example.com/x"), Optional.empty(), NOW,
                FreebieOffer.State.APPROVED, Optional.empty(), Optional.empty(), Optional.empty(), false, false, 1);
        assertTrue(PublicMapping.freebies(List.of(scary), NOW).getFirst().horror());
        assertFalse(PublicMapping.freebies(List.of(live("calm", FreebieStore.STEAM, FreebieOffer.State.APPROVED)), NOW).getFirst().horror());
    }

    @Test void withoutReviewCountsTheSoonestToEndComesFirst() {
        var offers = List.of(
                offer("steam-late", FreebieStore.STEAM, FreebieOffer.State.APPROVED, "https://s.example.com/1", null, NOW.plus(Duration.ofDays(5)), false),
                offer("steam-open", FreebieStore.STEAM, FreebieOffer.State.APPROVED, "https://s.example.com/2", null, null, false),
                offer("steam-soon", FreebieStore.STEAM, FreebieOffer.State.APPROVED, "https://s.example.com/3", null, NOW.plus(Duration.ofHours(3)), false),
                offer("epic", FreebieStore.EPIC, FreebieOffer.State.APPROVED, "https://s.example.com/4", null, NOW.plus(Duration.ofDays(9)), false));
        assertEquals(List.of("steam-soon", "steam-late", "epic", "steam-open"),
                PublicMapping.freebies(offers, NOW).stream().map(PublicData.PublicFreebie::id).toList());
    }

    @Test void dealsKeepTheDealsCommandsRankingAndNeedHttpsLinks() {
        var good = new Deal("steam:1", DealStore.STEAM, "Good", URI.create("https://store.steampowered.com/app/1"), 999, 3999, 75, 95, 5000, Optional.empty(), false);
        var bad = new Deal("gog:2", DealStore.GOG, "Bad", URI.create("javascript:alert(1)"), 999, 3999, 75, 47, 500, Optional.empty(), false);
        var snapshot = new DealSnapshot(List.of(good, bad), NOW, 2);
        var mapped = PublicMapping.deals(snapshot.forStore(Optional.empty()));
        assertEquals(1, mapped.size());
        assertEquals("95% positive", mapped.getFirst().rating());
        assertEquals(List.of("steam:1"), PublicMapping.deals(snapshot.forStore(Optional.of(DealStore.STEAM))).stream().map(PublicData.PublicDeal::id).toList());
    }
}
