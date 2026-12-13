package org.bunnys.bunnynexus.details;

import org.junit.jupiter.api.Test;

import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.stream.LongStream;

import static org.junit.jupiter.api.Assertions.*;

/** Section 6.6, against the real GetItems capture of 2026-11-30 (Hades, Portal 2, The Witcher 3, Cyberpunk 2077, Dota 2). */
class SteamDetailsTest {
    @Test void theRealCaptureParses() {
        var all = DetailsFixtures.all();
        assertEquals(Set.of(1145360L, 620L, 292030L, 1091500L, 570L), all.keySet());
        GameDetails h = DetailsFixtures.hades();
        assertEquals("steam:1145360", h.id());
        assertEquals("Hades", h.title());
        assertEquals("steam", h.source());
        assertTrue(h.shortDescription().startsWith("Defy the god of the dead"), h.shortDescription());
        assertTrue(h.about().getFirst().startsWith("Hades is a god-like rogue-like dungeon crawler"), h.about().getFirst());
        assertTrue(h.about().contains("BATTLE OUT OF HELL"), h.about().toString());
        assertEquals(List.of("Supergiant Games"), h.developers());
        assertEquals(List.of("Supergiant Games"), h.publishers());
        assertEquals("2020-09-17", h.releaseDate());
        assertEquals(List.of("windows", "mac"), h.platforms());
        assertEquals(new GameDetails.Reviews(97, 288_223, "Overwhelmingly Positive"), h.reviews());
        assertEquals(List.of("Indie", "Action", "RPG"), h.genres(), "the item's tags that are Steam store genres, by weight");
        assertEquals("Action Roguelike", h.tags().getFirst());
        assertEquals(GameDetails.MAX_TAGS, h.tags().size());
        assertEquals("full", h.controller());
        assertEquals("English", h.languages().shown().getFirst());
        assertEquals("https://store.steampowered.com/app/1145360/", h.links().store());
    }

    @Test void mediaIsBuiltOnTheAllowlistedCdns() {
        GameDetails h = DetailsFixtures.hades();
        assertFalse(h.screenshots().isEmpty());
        assertTrue(h.screenshots().size() <= GameDetails.MAX_SCREENSHOTS);
        for (var s : h.screenshots()) {
            assertTrue(s.full().startsWith("https://shared.akamai.steamstatic.com/store_item_assets/steam/apps/1145360/ss_"), s.full());
            assertTrue(s.thumb().contains(".600x338.jpg"), s.thumb());
        }
        assertNotNull(h.trailer());
        assertTrue(h.trailer().mp4().startsWith("https://video.akamai.steamstatic.com/store_trailers/1145360/") && h.trailer().mp4().endsWith(".mp4"));
        assertTrue(h.trailer().webm().endsWith(".webm"));
        assertTrue(h.trailer().hls().endsWith(".m3u8"));
        assertTrue(h.trailer().poster().endsWith("movie_full.jpg"));
    }

    @Test void matureLanguagesAndControllerCodesMap() {
        var all = DetailsFixtures.all();
        var witcher = all.get(292030L);
        assertEquals(new GameDetails.Mature(false, true, false, List.of(1, 5)), witcher.mature(), "descriptors 1 and 5");
        assertEquals(Optional.of("mature"), witcher.mature().level());
        assertEquals("partial", witcher.controller(), "category 18");
        var cyberpunk = all.get(1091500L);
        assertEquals(new GameDetails.Mature(true, true, false, List.of(1, 2, 5)), cyberpunk.mature(), "descriptors 1, 2 and 5");
        assertEquals(Optional.of("adult"), new GameDetails.Mature(false, true, false, List.of(3, 4)).level(), "3: adult only sexual content");
        assertEquals(Optional.of("none"), new GameDetails.Mature(false, false, false, List.of()).level());
        assertEquals(Optional.empty(), new GameDetails.Mature(false, false, false).level(), "not known");
        var dota = all.get(570L);
        assertNull(dota.controller());
        assertTrue(dota.genres().contains("Free to Play"));
        assertEquals(GameDetails.MAX_LANGUAGES_SHOWN, dota.languages().shown().size());
        assertTrue(dota.languages().more() > 0);
        var portal = all.get(620L);
        assertEquals(List.of("windows", "linux"), portal.platforms());
    }

    @Test void theHorrorFlagCarriesOver() {
        var flagged = SteamDetails.parse(DetailsFixtures.items(), DetailsFixtures.tags(), Set.of(620L), DetailsFixtures.FETCHED);
        assertTrue(flagged.get(620L).mature().horror());
        assertFalse(flagged.get(570L).mature().horror());
    }

    @Test void noCriticScoreIsEverRequestedOrKept() {
        String url = URLDecoder.decode(SteamDetails.itemsUrl(List.of(1L)), StandardCharsets.UTF_8);
        assertFalse(url.toLowerCase().contains("metacritic"));
        for (String flag : List.of("include_basic_info", "include_full_description", "include_screenshots", "include_trailers", "include_release",
                "include_platforms", "include_tag_count", "include_supported_languages", "include_ratings", "include_reviews"))
            assertTrue(url.contains(flag), flag);
    }

    @Test void batchesAreAtMostFifty() {
        assertDoesNotThrow(() -> SteamDetails.itemsUrl(LongStream.rangeClosed(1, 50).boxed().toList()));
        assertThrows(IllegalArgumentException.class, () -> SteamDetails.itemsUrl(LongStream.rangeClosed(1, 51).boxed().toList()));
    }

    @Test void hostileItemsAreCleanedOrSkipped() {
        String body = """
                {"response":{"store_items":[
                 {"appid":1,"success":1,"name":"Evil\\u202e<b>Game</b>","basic_info":{"short_description":"<script>x()</script>Nice","developers":[{"name":"<i>Dev</i>"}]},
                  "full_description_bbcode":"[url=javascript:alert(1)]click[/url] <iframe src=x>bad</iframe>Ok",
                  "screenshots":{"all_ages_screenshots":[{"filename":"../../evil.example.com/x.jpg"}]},
                  "trailers":{"highlights":[{"all_ages":true,"microtrailer":[{"filename":"x.mp4","type":"video/mp4"}],"screenshot_full":"1/movie_full.jpg"}]}},
                 {"appid":2,"success":1,"name":""},
                 {"appid":3,"success":2,"name":"Not found"},
                 {"appid":"x","success":1,"name":"Bad id"}]}}""";
        var got = SteamDetails.parse(body.getBytes(StandardCharsets.UTF_8), Map.of(), Set.of(), DetailsFixtures.FETCHED);
        assertEquals(Set.of(1L), got.keySet(), "no title, a failed item and a bad id are skipped");
        var d = got.get(1L);
        assertEquals("EvilGame", d.title(), "the override and the tag are gone; nothing is invented");
        assertEquals("Nice", d.shortDescription());
        assertEquals(List.of("click", "Ok"), d.about(), "a dropped iframe ends the paragraph");
        assertEquals(List.of("Dev"), d.developers());
        for (var s : d.screenshots()) assertTrue(MediaHosts.allowed(s.full()).isPresent());
        assertTrue(SteamDetails.parse("not json".getBytes(), Map.of(), Set.of(), DetailsFixtures.FETCHED).isEmpty());
    }
}
