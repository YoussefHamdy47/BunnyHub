package org.bunnys.bunnynexus.deals;

import org.junit.jupiter.api.Test;

import java.net.URI;
import java.time.*;
import java.util.*;

import static org.junit.jupiter.api.Assertions.*;

/** Nintendo games that are not on Steam, rated by critics (IGDB) instead. */
class DealCriticsTest {
    static Deal nintendo(int score, int critics) {
        return new DealConsoleIntake.NintendoRow("70010000000001", "Octopath Traveler", URI.create("https://www.nintendo.com/us/store/products/octopath/"),
                1499, 5999, 75, Optional.empty(), Optional.of("Nintendo")).withCritics(score, critics);
    }

    static Deal steam(int percent, int reviews) {
        return new Deal("steam:1", DealStore.STEAM, "Some Game", URI.create("https://store.steampowered.com/app/1/"), 499, 1999, 75, percent, reviews, Optional.empty());
    }

    @Test void everyNintendoDealIsShownWhateverItsScore() {
        assertTrue(DealRules.qualifies(nintendo(85, 60)));
        assertTrue(DealRules.qualifies(nintendo(40, 1)), "a low score from few critics still shows, ranked lower");
        var steamRated = new DealConsoleIntake.NintendoRow("70010000000002", "Hades", URI.create("https://www.nintendo.com/us/store/products/hades/"),
                1499, 5999, 75, Optional.empty(), Optional.empty()).withRating(85, 60);
        assertTrue(DealRules.qualifies(steamRated));
        var unrated = new DealConsoleIntake.NintendoRow("70010000000003", "Unknown", URI.create("https://www.nintendo.com/us/store/products/unknown/"),
                1499, 1999, 25, Optional.empty(), Optional.empty()).unrated();
        assertTrue(DealRules.qualifies(unrated), "25% off and unrated: still a deal");
        assertTrue(DealRules.ORDER.compare(nintendo(85, 60), unrated) < 0, "rated ranks before unrated");
        assertEquals(DealCards.NOT_RATED, DealCards.rating(unrated));
    }

    @Test void theCardSaysCritics() {
        assertEquals("critics: 85/100", nintendo(85, 60).ratingText());
        assertTrue(DealCards.rating(nintendo(85, 60)).endsWith("critics: 85/100 (60 critic reviews)"), DealCards.rating(nintendo(85, 60)));
        assertEquals("91% positive on Steam", new DealConsoleIntake.NintendoRow("7", "x", URI.create("https://www.nintendo.com/us/"), 1, 2, 75,
                Optional.empty(), Optional.empty()).withRating(91, 4200).ratingText());
    }

    @Test void aWellReviewedSwitchGameRanksAmongSteamDealsNotBelowThemAll() {
        var octopath = nintendo(88, 40);
        var middling = steam(86, 1500);
        assertTrue(DealRules.relevance(octopath) > DealRules.relevance(middling), DealRules.relevance(octopath) + " vs " + DealRules.relevance(middling));
        assertTrue(DealRules.relevance(octopath) < DealRules.relevance(steam(95, 200_000)), "a hugely loved Steam game still leads");
    }

    @Test void aRefreshRatesSwitchGamesOffSteamByCriticsAndAsksOncePerGame() {
        var source = new DealConsoleTest.Source() {
            int critics;
            @Override public Optional<DealRefresh.CriticScore> criticRating(String title, Optional<String> publisher) {
                critics++;
                return Optional.of(new DealRefresh.CriticScore(90, 40));
            }
        };
        List<DealSnapshot> published = new ArrayList<>();
        var refresh = new DealRefresh(source, snapshot -> {}, Clock.fixed(Instant.parse("2026-11-27T20:00:00Z"), ZoneOffset.UTC),
                () -> published.isEmpty() ? DealSnapshot.EMPTY : published.getLast(), published::add);
        refresh.run();
        var nintendo = published.getLast().forStore(Optional.of(DealStore.NINTENDO));
        var mlb = nintendo.stream().filter(d -> d.id().equals("nintendo:70010000099939")).findFirst().orElseThrow();
        assertFalse(mlb.critics(), "on Steam: Steam players' rating comes first");
        assertTrue(nintendo.stream().anyMatch(Deal::critics), "the others, by critics");
        assertTrue(source.critics > 0 && source.critics < source.steamLookups, "critics are asked only when Steam has nothing");
        int asked = source.critics;
        refresh.run();
        assertEquals(asked, source.critics, "kept for three days");
    }
}
