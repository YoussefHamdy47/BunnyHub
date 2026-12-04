package org.bunnys.bunnynexus.consoles;

import org.junit.jupiter.api.Test;

import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;

/** Xbox Wire's Free Play Days and Game Pass posts, shaped like the real feed (the text is made up). */
class XboxWireTest {
    static byte[] feed(String... items) {
        return ("<?xml version=\"1.0\" encoding=\"UTF-8\"?><rss version=\"2.0\" xmlns:content=\"http://purl.org/rss/1.0/modules/content/\"><channel>"
                + String.join("", items) + "</channel></rss>").getBytes(StandardCharsets.UTF_8);
    }

    static String item(String title, String link, String date, String category, String html) {
        return "<item><title>" + title + "</title><link>" + link + "</link><pubDate>" + date + "</pubDate><category><![CDATA[" + category
                + "]]></category><content:encoded><![CDATA[" + html + "]]></content:encoded></item>";
    }

    static final String WEEK = item("Free Play Days &#8211; Game A, Game B and More", "https://news.xbox.com/en-us/2026/12/03/free-play-days-12-03-2026/",
            "Thu, 03 Dec 2026 16:00:00 +0000", "Free Play Days",
            "<p>Have fun this weekend! <em>Game A</em> , <em>Game B</em> and <em>Game C: Deluxe Edition</em> are available this weekend for XBOX Game Pass "
                    + "Ultimate, Premium and Essential members to play from Thursday, December 3 until Sunday, December 6.</p>"
                    + "<p><em>Game D</em> is available for everyone to try for free from Tuesday, December 1 at 10am PT through Tuesday, December 8 at 10am PT.</p>"
                    + "<p>Additionally, <em>Game B</em> and <em>Game E</em> are free for all XBOX members to try from December 3 until December 6 "
                    + "(XBOX Game Pass Ultimate, Premium and Essential membership not required).</p>"
                    + "<p><em>Game F</em> will have a 2-hour trial from Thursday, December 3 until Sunday, December 6.</p>");

    @Test void readsTheWeekAndWhatEachGameNeeds() {
        var weeks = XboxWire.freePlayWeeks(feed(WEEK));
        assertEquals(1, weeks.size());
        var w = weeks.getFirst();
        assertEquals(LocalDate.of(2026, 12, 3), w.from());
        assertEquals(LocalDate.of(2026, 12, 6), w.until());
        var byTitle = new java.util.HashMap<String, XboxWire.Game>();
        w.games().forEach(g -> byTitle.put(g.title(), g));
        assertEquals(Optional.of("Essential"), byTitle.get("Game A").gamePass());
        assertEquals(Optional.of("Essential"), byTitle.get("Game C: Deluxe Edition").gamePass());
        // Day only: the end of that day, Pacific time, and not exact.
        assertFalse(byTitle.get("Game A").exact());
        assertEquals(Instant.parse("2026-12-07T07:59:00Z"), byTitle.get("Game A").until());
        // Anyone can play: no plan, and its own window with a time.
        assertEquals(Optional.empty(), byTitle.get("Game D").gamePass());
        assertTrue(byTitle.get("Game D").exact());
        assertEquals(Instant.parse("2026-12-08T18:00:00Z"), byTitle.get("Game D").until());
        // Listed as a Game Pass game and later as free for all: free for all wins.
        assertEquals(Optional.empty(), byTitle.get("Game B").gamePass());
        assertEquals(Optional.empty(), byTitle.get("Game E").gamePass());
        // A window the parser can't place is left out.
        assertFalse(byTitle.containsKey("Game F"));
    }

    @Test void aPostWithoutTheMainSentenceIsSkipped() {
        assertTrue(XboxWire.freePlayWeeks(feed(item("Free Play Days &#8211; soon", "https://news.xbox.com/en-us/x/", "Thu, 03 Dec 2026 16:00:00 +0000",
                "Free Play Days", "<p>More games are coming soon.</p>"))).isEmpty());
    }

    @Test void onlyXboxWireLinksAreRead() {
        assertTrue(XboxWire.freePlayWeeks(feed(WEEK.replace("https://news.xbox.com/", "https://evil.example.com/"))).isEmpty());
    }

    @Test void aDateWithoutAYearTakesTheYearNearestThePost() {
        assertEquals(2027, XboxWire.yearNear(LocalDate.of(2026, 12, 30), java.time.Month.JANUARY));
        assertEquals(2026, XboxWire.yearNear(LocalDate.of(2027, 1, 2), java.time.Month.DECEMBER));
        assertEquals(2026, XboxWire.yearNear(LocalDate.of(2026, 12, 3), java.time.Month.DECEMBER));
    }

    static final String GAME_PASS = item("Coming to XBOX Game Pass: Game X and More", "https://news.xbox.com/en-us/2026/12/01/xbox-game-pass-december-2026-wave-1/",
            "Tue, 01 Dec 2026 17:00:00 +0000", "Xbox Game Pass",
            "<p><strong><em>Game X </em>(Cloud, XBOX Series X|S, and PC) &#8211; December 2</strong><br>Game Pass Ultimate</p>"
                    + "<p><strong><em>Ghosts at the Inn</em> (Game Preview) (PC) &#8211; December 9</strong><br>Game Pass Ultimate</p>"
                    + "<p><strong><em>Bundle &#8211;</em> Membership Bundle (XBOX Series X|S)– December 17</strong></p>"
                    + "<h2 class=\"wp-block-heading\"><strong>Leaving December 15</strong></h2><ul class=\"wp-block-list\"><li><em>Brews &amp; Bastards</em> (Cloud, Console, and PC)</li>"
                    + "<li><em>Clone Drone </em>(Cloud, Console, and PC)</li></ul>"
                    + "<h2 class=\"wp-block-heading\"><strong>Leaving December 31</strong></h2><ul><li><em>FINAL FANTASY™</em> (Cloud, Console, and PC)</li></ul>"
                    + "<p>See you next year.</p>");

    @Test void readsLeavingAndArrivalDates() {
        var d = XboxWire.gamePassDates(feed(GAME_PASS));
        assertEquals(LocalDate.of(2026, 12, 15), d.leaving().get("brews and bastards"));
        assertEquals(LocalDate.of(2026, 12, 15), d.leaving().get("clone drone"));
        assertEquals(LocalDate.of(2026, 12, 31), d.leaving().get("final fantasy"));
        assertEquals(LocalDate.of(2026, 12, 2), d.coming().get("game x"));
        assertEquals(LocalDate.of(2026, 12, 9), d.coming().get("ghosts at the inn"));
        // In-game benefits aren't games arriving.
        assertFalse(d.coming().keySet().stream().anyMatch(k -> k.contains("bundle")));
        assertEquals(3, d.leaving().size());
    }

    @Test void titlesMatchExactlyAfterNormalizingNeverFuzzily() {
        assertEquals(XboxWire.normalize("FINAL FANTASY™"), XboxWire.normalize("Final Fantasy"));
        assertEquals(XboxWire.normalize("Pokémon: Café"), XboxWire.normalize("pokemon cafe"));
        assertEquals(XboxWire.normalize("Brews & Bastards"), XboxWire.normalize("Brews and Bastards"));
        assertNotEquals(XboxWire.normalize("Final Fantasy"), XboxWire.normalize("Final Fantasy II"));
        assertNotEquals(XboxWire.normalize("Clone Drone"), XboxWire.normalize("Clone Drone in the Danger Zone"));
    }

    @Test void weeksAndDatesSurviveStorage() {
        var w = XboxWire.freePlayWeeks(feed(WEEK)).getFirst();
        assertEquals(Optional.of(w), XboxWire.Week.read(w.toDocument()));
        var d = XboxWire.gamePassDates(feed(GAME_PASS));
        assertEquals(d, XboxWire.Dates.read(d.toDocument()));
    }

    // ---- merging with Pure Xbox

    static FreeWeekend pure(String dates, String published) {
        return new FreeWeekend("freeplay:/news/" + dates, dates, URI.create("https://www.purexbox.com/news/2026/12/free-play-days-" + dates.replace(' ', '-')),
                Instant.parse(published), Optional.empty());
    }

    @Test void xboxWireOnly() {
        var weeks = FreePlayDays.merge(XboxWire.freePlayWeeks(feed(WEEK)), List.of());
        assertEquals(1, weeks.size());
        assertTrue(weeks.getFirst().xboxWire().isPresent());
        assertTrue(weeks.getFirst().pureXbox().isEmpty());
        assertFalse(weeks.getFirst().games().isEmpty());
    }

    @Test void pureXboxOnlyGivesDatesAndALinkButNoGames() {
        var weeks = FreePlayDays.merge(List.of(), List.of(pure("December 3-9", "2026-12-03T16:18:00Z")));
        assertEquals(1, weeks.size());
        var w = weeks.getFirst();
        assertEquals(LocalDate.of(2026, 12, 3), w.from());
        assertEquals(LocalDate.of(2026, 12, 9), w.until());
        assertTrue(w.xboxWire().isEmpty());
        assertTrue(w.pureXbox().isPresent());
        assertTrue(w.games().isEmpty());
    }

    @Test void bothAreOneWeekWithXboxWiresGamesAndPureXboxAsBackup() {
        var weeks = FreePlayDays.merge(XboxWire.freePlayWeeks(feed(WEEK)), List.of(pure("December 3-9", "2026-12-03T16:18:00Z"),
                pure("November 26-29", "2026-11-26T16:00:00Z")));
        assertEquals(2, weeks.size());
        var w = weeks.getFirst();
        assertEquals(LocalDate.of(2026, 12, 6), w.until(), "Xbox Wire's dates win");
        assertTrue(w.xboxWire().isPresent());
        assertTrue(w.pureXbox().isPresent());
        assertFalse(w.games().isEmpty());
        assertTrue(weeks.get(1).xboxWire().isEmpty());
    }

    @Test void aWeekThatCrossesTheMonthOrTheYearReads() {
        var w = FreePlayDays.range(pure("December 31 - January 3", "2026-12-31T16:00:00Z")).orElseThrow();
        assertEquals(LocalDate.of(2026, 12, 31), w[0]);
        assertEquals(LocalDate.of(2027, 1, 3), w[1]);
    }

    @Test void theCurrentWeekIsTheOneStillRunning() {
        var weeks = FreePlayDays.merge(XboxWire.freePlayWeeks(feed(WEEK)), List.of());
        assertTrue(FreePlayDays.current(weeks, Instant.parse("2026-12-05T12:00:00Z")).isPresent());
        // Game D runs until December 8 at 10am PT: the week is still on.
        assertTrue(FreePlayDays.current(weeks, Instant.parse("2026-12-08T12:00:00Z")).isPresent());
        assertTrue(FreePlayDays.current(weeks, Instant.parse("2026-12-09T12:00:00Z")).isEmpty());
    }
}
