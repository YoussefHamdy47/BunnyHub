package org.bunnys.bunnynexus.consoles;

import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Optional;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Only facts are taken from Pure Xbox and Xbox Wire: dates, links, publish times, game titles and the plan a game
 * needs. Never their headline wording, article text or pictures (Xbox Wire game pictures come from the Microsoft Store).
 */
class SourceFactsTest {
    static final String PURE = "<?xml version=\"1.0\"?><rss xmlns:media=\"http://search.yahoo.com/mrss/\"><channel><item>"
            + "<title>Free Play Days: Three Huge Shooters Lead A Brilliant Weekend (December 3-9)</title>"
            + "<link>https://www.purexbox.com/news/2026/12/free-play-days-december-3-9</link>"
            + "<pubDate>Thu, 03 Dec 2026 16:18:00 +0000</pubDate>"
            + "<description>Our writer's opinion of this weekend's line-up, in their own words.</description>"
            + "<media:content url=\"https://images.purexbox.com/x/large.jpg\" medium=\"image\"/>"
            + "<enclosure url=\"https://images.purexbox.com/x/large.jpg\" type=\"image/jpeg\"/>"
            + "</item></channel></rss>";

    @Test void pureXboxGivesOnlyTheDatesTheLinkAndTheTime() {
        var weekends = FreeWeekend.parse(PURE.getBytes(StandardCharsets.UTF_8));
        assertEquals(1, weekends.size());
        var w = weekends.getFirst();
        assertEquals("December 3-9", w.dates(), "the dates from the headline's brackets, nothing else of it");
        assertEquals(Optional.empty(), w.image(), "never Pure Xbox's pictures");
        var stored = w.toDocument();
        assertEquals(Set.of("id", "dates", "link", "published", "image"), stored.keySet());
        assertNull(stored.get("image"));
        String json = stored.toJson();
        assertFalse(json.contains("Huge Shooters") || json.contains("Brilliant") || json.contains("opinion") || json.contains("images.purexbox.com"), json);
        // A picture an older version saved is dropped on reading.
        stored.put("image", "https://images.purexbox.com/x/large.jpg");
        assertEquals(Optional.empty(), FreeWeekend.read(stored).orElseThrow().image());
    }

    @Test void xboxWireGivesDatesTitlesPlansAndLinksOnly() {
        var week = XboxWire.freePlayWeeks(XboxWireTest.feed(XboxWireTest.WEEK)).getFirst();
        var stored = week.toDocument();
        assertEquals(Set.of("from", "until", "link", "published", "games"), stored.keySet());
        for (var g : stored.getList("games", org.bson.Document.class))
            assertEquals(Set.of("title", "until", "exact", "gamePass", "productId", "image"), g.keySet());
        String json = stored.toJson();
        assertFalse(json.contains("Have fun") || json.contains("Free Play Days &") || json.contains("available this weekend"), json);
        assertEquals(List.of("Game A", "Game B", "Game C: Deluxe Edition", "Game D", "Game E"),
                week.games().stream().map(XboxWire.Game::title).sorted().toList());
    }

    @Test void anXboxWireGamePictureIsKeptOnlyFromTheMicrosoftStore() {
        var week = XboxWire.freePlayWeeks(XboxWireTest.feed(XboxWireTest.WEEK)).getFirst();
        var doc = week.toDocument();
        var games = doc.getList("games", org.bson.Document.class);
        games.get(0).put("image", "https://news.xbox.com/en-us/wp-content/uploads/a.jpg");
        games.get(1).put("image", "https://store-images.s-microsoft.com/image/apps.1.jpg");
        var read = XboxWire.Week.read(doc).orElseThrow();
        assertEquals(Optional.empty(), read.games().get(0).image(), "never Xbox Wire's own pictures");
        assertEquals(Optional.of("https://store-images.s-microsoft.com/image/apps.1.jpg"), read.games().get(1).image());
    }
}
