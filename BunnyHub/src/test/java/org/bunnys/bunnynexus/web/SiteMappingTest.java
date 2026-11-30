package org.bunnys.bunnynexus.web;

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

/** Section 6.1: only live, approved offers, and only https links, reach the site. */
class SiteMappingTest {
    static final Instant NOW = Instant.parse("2026-11-28T12:00:00Z");

    static FreebieOffer offer(String id, FreebieStore store, FreebieOffer.State state, String claim, String image, Instant ends, boolean gone) {
        return new FreebieOffer(id, "src-" + id, store, "PC", id + " Giveaway", "description", "steps", Optional.of("$9.99"),
                Optional.ofNullable(image).map(URI::create), URI.create(claim), URI.create("https://www.gamerpower.com/" + id.replace(':', '-')),
                Optional.ofNullable(ends), NOW.minus(Duration.ofDays(1)), state, Optional.of("111111111111111111"),
                Optional.of("222222222222222222"), Optional.of("333333333333333333"), false, gone, 3);
    }

    static FreebieOffer live(String id, FreebieStore store, FreebieOffer.State state) {
        return offer(id, store, state, "https://store.example.com/" + id, "https://img.example.com/" + id + ".jpg", NOW.plus(Duration.ofDays(2)), false);
    }

    @Test void onlyLiveApprovedOffersArePublic() {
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
        assertEquals(List.of("a", "b"), SiteMapping.freebies(offers, NOW).stream().map(SiteData.PublicFreebie::id).toList());
    }

    @Test void urlsMustBeHttps() {
        var offers = List.of(
                offer("js", FreebieStore.EPIC, FreebieOffer.State.APPROVED, "javascript:alert(1)", null, null, false),
                offer("http", FreebieStore.EPIC, FreebieOffer.State.APPROVED, "http://store.example.com/x", null, null, false),
                offer("img", FreebieStore.EPIC, FreebieOffer.State.APPROVED, "https://store.example.com/x", "data:image/png;base64,AAAA", null, false),
                offer("track", FreebieStore.EPIC, FreebieOffer.State.APPROVED, "https://store.example.com/y", "http://tracker.example.com/p.gif", null, false));
        var mapped = SiteMapping.freebies(offers, NOW);
        assertEquals(List.of("img", "track"), mapped.stream().map(SiteData.PublicFreebie::id).toList(), "no https claim link, no listing");
        assertTrue(mapped.stream().allMatch(f -> f.image().isEmpty()), "non-https art is dropped");
        assertEquals("img", mapped.getFirst().title(), "the \" Giveaway\" suffix is dropped");
    }

    @Test void sortedByStoreThenEnd() {
        var offers = List.of(
                offer("steam-late", FreebieStore.STEAM, FreebieOffer.State.APPROVED, "https://s.example.com/1", null, NOW.plus(Duration.ofDays(5)), false),
                offer("steam-open", FreebieStore.STEAM, FreebieOffer.State.APPROVED, "https://s.example.com/2", null, null, false),
                offer("steam-soon", FreebieStore.STEAM, FreebieOffer.State.APPROVED, "https://s.example.com/3", null, NOW.plus(Duration.ofHours(3)), false),
                offer("epic", FreebieStore.EPIC, FreebieOffer.State.APPROVED, "https://s.example.com/4", null, NOW.plus(Duration.ofDays(9)), false));
        assertEquals(List.of("epic", "steam-soon", "steam-late", "steam-open"),
                SiteMapping.freebies(offers, NOW).stream().map(SiteData.PublicFreebie::id).toList());
    }

    @Test void dealsKeepTheirRankingAndNeedHttpsLinks() {
        var good = new Deal("steam:1", DealStore.STEAM, "Good", URI.create("https://store.steampowered.com/app/1"), 999, 3999, 75, 95, 5000, Optional.empty());
        var bad = new Deal("gog:2", DealStore.GOG, "Bad", URI.create("javascript:alert(1)"), 999, 3999, 75, 47, 500, Optional.empty());
        var snapshot = new DealSnapshot(List.of(good, bad), NOW, 2).withLowest(java.util.Set.of("steam:1"));
        var mapped = SiteMapping.deals(snapshot);
        assertEquals(1, mapped.size());
        assertTrue(mapped.getFirst().lowest());
        assertEquals("95% positive", mapped.getFirst().rating());
    }
}
