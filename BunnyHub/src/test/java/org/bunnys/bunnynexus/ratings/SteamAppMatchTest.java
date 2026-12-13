package org.bunnys.bunnynexus.ratings;

import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.util.Optional;
import java.util.OptionalLong;

import static org.junit.jupiter.api.Assertions.*;

/** The exact-match rule that lets a non-Steam game borrow Steam's details (section 6.6). */
class SteamAppMatchTest {
    static byte[] items(String... entries) {
        return ("{\"response\":{\"store_items\":[" + String.join(",", entries) + "]}}").getBytes(StandardCharsets.UTF_8);
    }

    static String app(long id, int type, String publisher) {
        return "{\"appid\":" + id + ",\"type\":" + type + ",\"basic_info\":{\"publishers\":[{\"name\":\"" + publisher + "\"}]}}";
    }

    @Test void exactlyOneGameMatches() {
        assertEquals(OptionalLong.of(10), SteamRatings.pickAppId(items(app(10, 0, "Supergiant Games")), Optional.empty()));
    }

    @Test void twoGamesWithTheTitleAndNoPublisherIsNoMatch() {
        assertTrue(SteamRatings.pickAppId(items(app(10, 0, "A"), app(11, 0, "B")), Optional.empty()).isEmpty());
    }

    @Test void aPublisherPicksTheRightOneAndAWrongPublisherIsNoMatch() {
        var both = items(app(10, 0, "Supergiant Games LLC"), app(11, 0, "Someone Else"));
        assertEquals(OptionalLong.of(10), SteamRatings.pickAppId(both, Optional.of("Supergiant Games")));
        assertTrue(SteamRatings.pickAppId(both, Optional.of("Unrelated Studio")).isEmpty());
    }

    @Test void dlcAndOtherTypesNeverMatch() {
        assertTrue(SteamRatings.pickAppId(items(app(10, 4, "A")), Optional.empty()).isEmpty());
        assertTrue(SteamRatings.pickAppId("junk".getBytes(), Optional.empty()).isEmpty());
    }

    @Test void titlesMustBeExactAfterNormalizing() {
        var search = "{\"items\":[{\"type\":\"app\",\"id\":1,\"name\":\"Hades™\"},{\"type\":\"app\",\"id\":2,\"name\":\"Hades II\"},{\"type\":\"app\",\"id\":3,\"name\":\"Bread & Fred\"}]}"
                .getBytes(StandardCharsets.UTF_8);
        assertEquals(java.util.List.of(1L), SteamRatings.exactMatches(search, "Hades"));
        assertEquals(java.util.List.of(3L), SteamRatings.exactMatches(search, "Bread and Fred"));
        assertTrue(SteamRatings.exactMatches(search, "Hade").isEmpty(), "never a fuzzy guess");
    }
}
