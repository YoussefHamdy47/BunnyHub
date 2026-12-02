package org.bunnys.bunnynexus.botapi;

import org.bunnys.bunnynexus.details.GameDetailsSystem;
import org.bunnys.bunnynexus.freebies.FreebieOffer;
import org.bunnys.bunnynexus.freebies.FreebieStore;
import org.bunnys.bunnynexus.freebies.PublicOffer;
import org.bunnys.bunnynexus.ratings.GameRating;
import org.junit.jupiter.api.Test;

import java.net.URI;
import java.time.Duration;
import java.time.Instant;
import java.util.*;

import static org.junit.jupiter.api.Assertions.*;

/** Contract v2: clean titles, one entry per game and store, the popularity order, and the console list's safety. */
class ContractV2Test {
    static final Instant NOW = PublicMappingTest.NOW;

    @Test void storeAndGiveawaySuffixesGo() {
        Map<String, String> cases = new LinkedHashMap<>();
        cases.put("Contractor: The Clean Up Part 2 (Epic Games) Giveaway", "Contractor: The Clean Up Part 2");
        cases.put("Dwarven Realms (Steam) Key", "Dwarven Realms");
        cases.put("Dwarven Realms (Steam) Key Giveaway", "Dwarven Realms");
        cases.put("OUTBREAK BREAKER (itch.io)", "OUTBREAK BREAKER");
        cases.put("Rulebound (itch.io) Giveaway", "Rulebound");
        cases.put("Some Game Steam Key", "Some Game");
        cases.put("Cool Game [GOG]", "Cool Game");
        cases.put("Racer (Android, iOS) Giveaway", "Racer");
        cases.put("  Bread and Fred  ", "Bread and Fred");
        cases.forEach((raw, clean) -> assertEquals(clean, PublicTitles.clean(raw), raw));
    }

    @Test void realTitlesWithBracketsAndKeysSurvive() {
        for (String title : List.of("Life is Strange (Remastered)", "Observer (System Redux)", "Firestone (2019)", "Tomb Raider (Definitive Edition)",
                "The Golden Key", "Hollow Keys", "Key", "Giveaway", "(Steam)", "Half-Life 2: Episode One", "PC Building Simulator", "Steam Marines",
                "Doom (Classic)", "Fate/EXTELLA [LINK]", "Switch Galaxy Ultra"))
            assertEquals(title, PublicTitles.clean(title), title);
        assertTrue(PublicTitles.key("Dwarven Realms (Steam) Key Giveaway"));
        assertTrue(PublicTitles.key("Some Game Steam Key"));
        assertFalse(PublicTitles.key("The Golden Key"));
        assertFalse(PublicTitles.key("Contractor (Epic Games) Giveaway"));
    }

    static PublicOffer offer(String id, FreebieStore store, String title, Long reviews, String claim) {
        var o = new FreebieOffer(id, "src-" + id, store, "PC", title, "d", "s", Optional.of("$9.99"), Optional.empty(), URI.create(claim),
                URI.create(claim), Optional.of(NOW.plus(Duration.ofDays(2))), NOW.minus(Duration.ofDays(1)), FreebieOffer.State.APPROVED,
                Optional.empty(), Optional.empty(), Optional.empty(), false, false, 1);
        return new PublicOffer(o, title, "text", Optional.ofNullable(reviews).map(r -> new GameRating(1, 90, r, "Very Positive")), List.of(), List.of(),
                Optional.empty(), List.of(), NOW);
    }

    static List<String> ids(List<PublicData.PublicFreebie> games) { return games.stream().map(PublicData.PublicFreebie::id).toList(); }

    @Test void popularFirstInsideEachGroupAndUnknownLast() {
        var live = List.of(
                offer("ios", FreebieStore.IOS, "M1", 999_999L, "https://apps.apple.com/x"),
                offer("itch", FreebieStore.ITCHIO, "O1", 900_000L, "https://a.itch.io/x"),
                offer("ubi", FreebieStore.UBISOFT, "O2", null, "https://store.ubisoft.com/x"),
                offer("steam-none", FreebieStore.STEAM, "S0", null, "https://store.steampowered.com/app/3"),
                offer("gog", FreebieStore.GOG, "G1", 50L, "https://www.gog.com/x"),
                offer("epic", FreebieStore.EPIC, "E1", 10_000L, "https://store.epicgames.com/p/x"),
                offer("xbox", FreebieStore.XBOX, "C1", 5L, "https://www.xbox.com/x"));
        assertEquals(List.of("epic", "gog", "steam-none", "itch", "ubi", "xbox", "ios"), ids(PublicMapping.offers(live, NOW, PublicMapping.NO_DETAILS)));
    }

    @Test void reviewsOfTheMatchedSteamGameCountWhenTheOfferHasNone() {
        PublicMapping.Refs refs = key -> key.equals("epic") ? Optional.of(new GameDetailsSystem.Ref("steam:9", List.of("Action"), List.of("https://cdn1.epicgames.com/a.jpg"),
                Optional.of(77L))) : Optional.empty();
        var mapped = PublicMapping.offers(List.of(offer("epic", FreebieStore.EPIC, "E1", null, "https://store.epicgames.com/p/x")), NOW, refs).getFirst();
        assertEquals(Optional.of(77L), mapped.extra().popularity());
        assertEquals(List.of("https://cdn1.epicgames.com/a.jpg"), mapped.extra().art());
    }

    @Test void theSameGameInTheSameStoreIsListedOnce() {
        var live = List.of(
                offer("gamerpower:1", FreebieStore.EPIC, "Bread & Fred (Epic Games) Giveaway", 8_000L, "https://store.epicgames.com/p/bread-and-fred"),
                offer("epic:ns", FreebieStore.EPIC, "Bread and Fred", null, "https://store.epicgames.com/en-US/p/bread-and-fred"),
                offer("steam:5", FreebieStore.STEAM, "Bread and Fred", null, "https://store.steampowered.com/app/5"));
        var mapped = PublicMapping.offers(live, NOW, PublicMapping.NO_DETAILS);
        assertEquals(List.of("epic:ns", "steam:5"), ids(mapped), "the store's own listing wins; another store's copy stays");
        assertEquals(Optional.of(8_000L), mapped.getFirst().extra().popularity(), "the review count only the other source had is kept");
    }

    @Test void keysHandedOutBySitesAreMarked() {
        var live = List.of(
                offer("a", FreebieStore.STEAM, "A (Steam) Key Giveaway", 1L, "https://store.steampowered.com/app/1"),
                offer("b", FreebieStore.STEAM, "B", 1L, "https://na.alienwarearena.com/x"),
                offer("c", FreebieStore.STEAM, "C", 1L, "https://store.steampowered.com/app/3"),
                offer("d", FreebieStore.EPIC, "D", 1L, "https://store.epicgames.com.evil.example.com/x"),
                offer("e", FreebieStore.ITCHIO, "E", 1L, "https://someone.itch.io/e"));
        Map<String, Boolean> keys = new HashMap<>();
        for (var g : PublicMapping.offers(live, NOW, PublicMapping.NO_DETAILS)) keys.put(g.id(), g.extra().keyGiveaway());
        assertEquals(Map.of("a", true, "b", true, "c", false, "d", true, "e", false), keys);
    }

    @Test void consolePicturesComeOnlyFromTheAllowlist() {
        var data = FakePublicData.standard();
        data.console = Optional.of(FakePublicData.console(true));
        var dto = new PublicReads(data, List.of(), () -> new Health.Status(true, true)).console();
        assertNull(dto.psPlus().image());
        assertNull(dto.psPlus().games().getFirst().image());
        assertFalse(dto.loading());
        data.console = Optional.empty();
        var none = new PublicReads(data, List.of(), () -> new Health.Status(true, true)).console();
        assertTrue(none.loading());
        assertNull(none.psPlus());
        assertTrue(none.gamePass().isEmpty());
    }
}
