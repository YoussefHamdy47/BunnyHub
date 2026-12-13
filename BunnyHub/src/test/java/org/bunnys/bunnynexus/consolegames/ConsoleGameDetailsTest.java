package org.bunnys.bunnynexus.consolegames;

import org.bunnys.bunnynexus.details.GameDetails;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;

class ConsoleGameDetailsTest {
    static final Instant NOW = Instant.parse("2026-12-06T12:00:00Z");
    static final String XBOX = "9NV8BWGH15GN", PS = "EP3969-PPSA11386_00-007FIRSTLIGHT000";

    static byte[] resource(String path) throws IOException {
        try (var in = ConsoleGameDetailsTest.class.getResourceAsStream(path)) { return in.readAllBytes(); }
    }

    @Test void readsAnXboxProductFromTheStoreCatalog() throws Exception {
        var fetched = ConsoleGameDetails.xbox(resource("/consoles/catalog-2-products.json"), XBOX, NOW).orElseThrow();
        GameDetails d = fetched.details();
        assertEquals("xbox:" + XBOX, d.id());
        assertEquals("xbox", d.source());
        assertFalse(d.title().isBlank());
        assertFalse(d.about().isEmpty(), "the store's own description");
        assertEquals(List.of("CI Games"), d.developers());
        assertEquals(List.of("CI Games"), d.publishers());
        assertFalse(d.screenshots().isEmpty());
        assertTrue(d.screenshots().stream().allMatch(s -> s.full().startsWith("https://store-images.s-microsoft.com/")));
        assertNotNull(d.trailer());
        assertTrue(d.trailer().hls().startsWith("https://cdn-dynmedia-1.microsoft.com/") && d.trailer().hls().contains(".m3u8"));
        assertFalse(d.art().isEmpty());
        assertEquals(Optional.of("M"), fetched.esrb());
        assertEquals(Optional.of("mature"), ConsoleGameDetails.level(fetched.esrb()));
        assertNotNull(d.releaseDate());
        assertEquals("https://www.xbox.com/en-US/games/store/x/" + XBOX, d.links().store());
    }

    @Test void anXboxProductThatIsNotInTheAnswerIsEmpty() throws Exception {
        assertTrue(ConsoleGameDetails.xbox(resource("/consoles/catalog-2-products.json"), "9ZZZZZZZZZZZ", NOW).isEmpty());
        assertTrue(ConsoleGameDetails.xbox("not json".getBytes(StandardCharsets.UTF_8), XBOX, NOW).isEmpty());
        assertTrue(ConsoleGameDetails.xbox(null, XBOX, NOW).isEmpty());
    }

    @Test void readsAPlayStationProductPage() throws Exception {
        var fetched = ConsoleGameDetails.playstation(resource("/consoles/playstation-product-007.html"), PS, NOW).orElseThrow();
        GameDetails d = fetched.details();
        assertEquals("playstation:" + PS, d.id());
        assertFalse(d.title().isBlank());
        assertEquals(List.of("IO Interactive A/S"), d.publishers());
        assertEquals("2026-05-26", d.releaseDate());
        assertFalse(d.screenshots().isEmpty());
        assertTrue(d.screenshots().size() <= GameDetails.MAX_SCREENSHOTS);
        assertTrue(d.screenshots().stream().allMatch(s -> s.full().startsWith("https://image.api.playstation.com/")));
        assertNotNull(d.trailer());
        assertTrue(d.trailer().mp4().startsWith("https://vulcan.dl.playstation.net/"));
        assertEquals(Optional.of("T"), fetched.esrb());
        assertEquals(Optional.of("none"), ConsoleGameDetails.level(fetched.esrb()));
        var rating = fetched.rating().orElseThrow();
        assertEquals(4.6, rating.stars());
        assertEquals(40327, rating.count());
        assertFalse(d.art().isEmpty());
    }

    @Test void aPlayStationPageWithoutTheProductIsEmpty() throws Exception {
        assertTrue(ConsoleGameDetails.playstation(resource("/consoles/playstation-product-007.html"), "UP0000-PPSA00000_00-NOTTHISGAME00000", NOW).isEmpty());
        assertTrue(ConsoleGameDetails.playstation(resource("/deals/playstation-product.html"), PS, NOW).isEmpty());
    }

    @Test void esrbLevels() {
        assertEquals(Optional.of("adult"), ConsoleGameDetails.level(Optional.of("AO")));
        assertEquals(Optional.of("mature"), ConsoleGameDetails.level(Optional.of("M")));
        assertEquals(Optional.empty(), ConsoleGameDetails.level(Optional.of("RP")), "rating pending: not known");
        assertEquals(Optional.empty(), ConsoleGameDetails.level(Optional.empty()));
        assertEquals(Optional.of("none"), ConsoleGameDetails.level(Optional.of("E10")));
    }

    @Test void datesOutsideReasonAreDropped() {
        assertEquals("2026-05-26", ConsoleGameDetails.date("2026-05-26T14:00:00Z"));
        assertEquals("2020-11-10", ConsoleGameDetails.date("2020-11-10T00:00:00.0000000Z"));
        assertNull(ConsoleGameDetails.date("1753-01-01T00:00:00.0000000Z"));
        assertNull(ConsoleGameDetails.date("9998-12-30T00:00:00.0000000Z"));
        assertNull(ConsoleGameDetails.date("soon"));
    }
}
