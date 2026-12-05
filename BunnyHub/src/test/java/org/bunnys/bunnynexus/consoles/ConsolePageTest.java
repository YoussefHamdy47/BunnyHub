package org.bunnys.bunnynexus.consoles;

import net.dv8tion.jda.api.utils.messages.MessageCreateData;
import org.bunnys.bunnynexus.health.SourceHealth;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.net.URI;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.*;

import static org.junit.jupiter.api.Assertions.*;

/** The Console page data a refresh keeps, and the health it reports. */
class ConsolePageTest {
    Instant now = Instant.parse("2026-12-05T12:00:00Z");
    final Map<GamePass.Shelf, List<String>> shelves = new EnumMap<>(GamePass.Shelf.class);
    final Map<String, GamePass.Game> catalog = new HashMap<>();
    List<PsPlusPost> feed = List.of();
    byte[] wire = XboxWireTest.feed(XboxWireTest.WEEK);
    byte[] gamePass = XboxWireTest.feed(XboxWireTest.GAME_PASS);
    boolean wireDown;
    final Page store = new Page();
    final Rows rows = new Rows();

    static final class Rows implements SourceHealth.Store {
        final Map<String, SourceHealth.Row> map = new HashMap<>();
        @Override public Optional<SourceHealth.Row> find(String id) { return Optional.ofNullable(map.get(id)); }
        @Override public void save(SourceHealth.Row row) { map.put(row.id(), row); }
    }
    final List<String> notices = new ArrayList<>();

    static final class Page extends ConsoleNewsTest.Memory {
        ConsoleNews.PageData page = ConsoleNews.PageData.EMPTY;
        @Override public ConsoleNews.PageData page() { return page; }
        @Override public void savePage(ConsoleNews.PageData p) { page = p; }
    }

    ConsoleNews news() {
        return new ConsoleNews(new ConsoleNews.Source() {
            @Override public Optional<List<PsPlusPost>> psPlus() { return Optional.of(feed); }
            @Override public List<String> shelf(GamePass.Shelf shelf) { return shelves.getOrDefault(shelf, List.of()); }
            @Override public List<GamePass.Game> games(List<String> ids) { return ids.stream().map(catalog::get).filter(Objects::nonNull).toList(); }
            @Override public Optional<List<FreeWeekend>> freeWeekends() { return Optional.of(List.of()); }
            @Override public Optional<List<ConsoleItem>> items() { return Optional.of(List.of()); }
            @Override public Optional<List<XboxWire.Week>> xboxWireFreePlay() throws IOException {
                if (wireDown) throw new IOException("HTTP 503");
                return Optional.of(XboxWire.freePlayWeeks(wire));
            }
            @Override public Optional<XboxWire.Dates> xboxWireGamePass() throws IOException {
                if (wireDown) throw new IOException("HTTP 503");
                return Optional.of(XboxWire.gamePassDates(gamePass));
            }
        }, store, new ConsoleNews.Discord() {
            @Override public boolean ready() { return true; }
            @Override public Optional<String> send(String g, String c, MessageCreateData m) { return Optional.empty(); }
        }, s -> List.of(), () -> false).withHealth(new SourceHealth(ConsoleNews.sources(), rows, notices::add));
    }

    GamePass.Game game(String id, String title) {
        var g = new GamePass.Game(id, title, Optional.empty(), true, Optional.empty());
        catalog.put(id, g);
        return g;
    }

    ConsolePage page() { return ConsolePage.of(store.recent(now.minus(ConsoleNews.KEEP)), store.page, new SourceHealth(ConsoleNews.sources(), rows, t -> {}).statuses(now), now); }

    @Test void leavingAndComingTakeXboxWireDatesByExactTitle() {
        game("9N0000000001", "FINAL FANTASY"); game("9N0000000002", "Clone Drone in the Danger Zone"); game("9N0000000003", "Game X");
        game("9N0000000004", "Ori");
        shelves.put(GamePass.Shelf.LEAVING, List.of("9N0000000002", "9N0000000001"));
        shelves.put(GamePass.Shelf.COMING, List.of("9N0000000003"));
        shelves.put(GamePass.Shelf.ADDED, List.of("9N0000000004"));
        news().run(now);
        var p = page();
        assertEquals("FINAL FANTASY", p.leaving().getFirst().game().title(), "dated games first");
        assertEquals(Optional.of(LocalDate.of(2026, 12, 31)), p.leaving().getFirst().date());
        // "Clone Drone" leaves on the 15th; "Clone Drone in the Danger Zone" is another title: no date, never a guess.
        assertEquals(Optional.empty(), p.leaving().get(1).date());
        assertEquals(Optional.of(LocalDate.of(2026, 12, 2)), p.coming().getFirst().date());
        assertTrue(p.freePlayDays().isPresent());
    }

    @Test void addedDatesStartAfterTheFirstRead() {
        game("9N0000000004", "Ori"); game("9N0000000005", "Hades");
        shelves.put(GamePass.Shelf.ADDED, List.of("9N0000000004"));
        news().run(now);
        assertEquals(Optional.empty(), page().added().getFirst().addedAt(), "listed before recording began");
        shelves.put(GamePass.Shelf.ADDED, List.of("9N0000000005", "9N0000000004"));
        var later = now.plus(Duration.ofHours(3));
        news().run(later);
        var added = page().added();
        assertEquals(Optional.of(later), added.getFirst().addedAt());
        assertEquals(Optional.empty(), added.get(1).addedAt());
    }

    @Test void anEmptyComingOrLeavingListNeverWarnsAnEmptyAddedListDoes() {
        game("9N0000000004", "Ori");
        shelves.put(GamePass.Shelf.ADDED, List.of("9N0000000004"));
        for (int h = 0; h <= 24; h += 3) news().run(now.plus(Duration.ofHours(h)));
        assertTrue(notices.stream().noneMatch(n -> n.contains("Game Pass")), notices.toString());
        shelves.put(GamePass.Shelf.ADDED, List.of());
        for (int h = 27; h <= 48; h += 3) news().run(now.plus(Duration.ofHours(h)));
        assertEquals(1, notices.stream().filter(n -> n.contains("Game Pass added list")).count(), notices.toString());
    }

    @Test void xboxWireDownWarnsOnceAndThePageKeepsTheLastRead() {
        game("9N0000000004", "Ori");
        shelves.put(GamePass.Shelf.ADDED, List.of("9N0000000004"));
        news().run(now);
        wireDown = true;
        for (int h = 3; h <= 30; h += 3) news().run(now.plus(Duration.ofHours(h)));
        assertEquals(1, notices.stream().filter(n -> n.startsWith("Source warning: Xbox Wire")).count(), notices.toString());
        assertFalse(store.page.wire().isEmpty(), "the last good read stays");
        wireDown = false;
        news().run(now.plus(Duration.ofHours(33)));
        assertEquals(1, notices.stream().filter(n -> n.startsWith("Source recovered: Xbox Wire")).count());
    }

    static final String LINKED = XboxWireTest.item("Free Play Days &#8211; Diablo IV and More", "https://news.xbox.com/en-us/2026/12/03/free-play-days-12-03-2026/",
            "Thu, 03 Dec 2026 16:00:00 +0000", "Free Play Days",
            "<p><a href=\"https://www.xbox.com/en-GB/games/store/house-flipper-2/9n67z2d5phw2\">House Flipper 2</a>, "
                    + "<a href=\"https://www.xbox.com/en-GB/games/store/train-sim/9pg6tw46qtzn\">Train Sim World 7: Standard Edition</a> and "
                    + "<a href=\"https://www.xbox.com/en-GB/games/store/odd/9p07zx96dtp6\">Lynked</a> are available this weekend for Xbox Game Pass Essential members "
                    + "to play from Thursday, December 3 until Sunday, December 6.</p>"
                    + "<p>Diablo IV Season 16 is available for everyone to try for free from December 3 until December 8 at 10am PT.</p>"
                    + "<p><a href=\"https://www.xbox.com/en-GB/games/store/diablo-iv/9nqrcd3w41l3\">Diablo IV</a></p>");

    GamePass.Game stored(String id, String title, String image) {
        var g = new GamePass.Game(id, title, Optional.of(image), true, Optional.empty());
        catalog.put(id, g);
        return g;
    }

    @Test void freePlayDaysPicturesComeFromTheStoreOnlyForTheSameGame() {
        wire = XboxWireTest.feed(LINKED);
        game("9N0000000004", "Ori");
        shelves.put(GamePass.Shelf.ADDED, List.of("9N0000000004"));
        stored("9N67Z2D5PHW2", "House Flipper 2", "https://store-images.s-microsoft.com/image/house.jpg?w=800");
        stored("9PG6TW46QTZN", "Train Sim World\u00ae 7: Standard Edition", "https://store-images.s-microsoft.com/image/train.jpg?w=800");
        // The link on "Lynked" goes to another product: its title doesn't match, so no picture is borrowed.
        stored("9P07ZX96DTP6", "Something Else Entirely", "https://store-images.s-microsoft.com/image/other.jpg?w=800");
        // "Diablo IV Season 16" is "Diablo\u00ae IV" without its season: the picture is the game's.
        stored("9NQRCD3W41L3", "Diablo\u00ae IV", "https://store-images.s-microsoft.com/image/diablo.jpg?w=800");
        news().run(now);
        var games = page().freePlayDays().orElseThrow().games();
        Map<String, Optional<String>> art = new HashMap<>();
        games.forEach(g -> art.put(g.title(), g.image()));
        assertEquals(Optional.of("https://store-images.s-microsoft.com/image/house.jpg?w=800"), art.get("House Flipper 2"));
        assertEquals(Optional.of("https://store-images.s-microsoft.com/image/train.jpg?w=800"), art.get("Train Sim World 7: Standard Edition"));
        assertEquals(Optional.empty(), art.get("Lynked"));
        assertEquals(Optional.of("https://store-images.s-microsoft.com/image/diablo.jpg?w=800"), art.get("Diablo IV Season 16"));
        assertEquals(Optional.of("9NQRCD3W41L3"), games.stream().filter(g -> g.title().startsWith("Diablo")).findFirst().orElseThrow().productId());
    }

    @Test void aGamePassListPictureIsUsedWithoutAStoreRequest() {
        wire = XboxWireTest.feed(LINKED);
        stored("9N0000000009", "House Flipper\u2122 2", "https://store-images.s-microsoft.com/image/listed.jpg?w=800");
        shelves.put(GamePass.Shelf.ADDED, List.of("9N0000000009"));
        news().run(now);
        var house = page().freePlayDays().orElseThrow().games().stream().filter(g -> g.title().equals("House Flipper 2")).findFirst().orElseThrow();
        assertEquals(Optional.of("https://store-images.s-microsoft.com/image/listed.jpg?w=800"), house.image());
    }

    @Test void sourcesReportStaleOnlyPastTheirLimit() {
        game("9N0000000004", "Ori");
        shelves.put(GamePass.Shelf.ADDED, List.of("9N0000000004"));
        news().run(now);
        assertTrue(page().sources().stream().noneMatch(SourceHealth.Status::stale), page().sources().toString());
        wireDown = true;
        now = now.plus(Duration.ofHours(13));
        news().run(now);
        var stale = page().sources().stream().filter(SourceHealth.Status::stale).map(SourceHealth.Status::label).toList();
        assertEquals(List.of("Xbox Wire feeds"), stale);
    }

    @Test void theGameCatalogStaysUntilTheNextPostAndMonthlyGamesWhileClaimable() {
        var oldCatalog = new PsPlusPost("c", PsPlusPost.Kind.CATALOG, "November", List.of(), false, URI.create("https://blog.playstation.com/c"),
                now.minus(Duration.ofDays(24)), Optional.empty(), Optional.empty(), Optional.empty(), List.of(
                new PsPlusPost.Game("B", List.of("PS5"), Optional.empty(), Optional.of("A big adventure."), Optional.empty())));
        var lastMonth = new PsPlusPost("m", PsPlusPost.Kind.MONTHLY, "November", List.of("A"), false, URI.create("https://blog.playstation.com/m"),
                now.minus(Duration.ofDays(35)), Optional.of(LocalDate.of(2026, 11, 3)), Optional.of(LocalDate.of(2026, 12, 1)), Optional.empty());
        feed = List.of(oldCatalog, lastMonth);
        game("9N0000000004", "Ori");
        shelves.put(GamePass.Shelf.ADDED, List.of("9N0000000004"));
        news().run(now);
        assertEquals(List.of(ConsolePage.Tier.EXTRA), page().psPlus().stream().map(ConsolePage.PsTier::tier).toList(),
                "November's catalog is still the catalog; November's monthly games can no longer be claimed");
        now = now.plus(Duration.ofDays(40));
        assertEquals(List.of(), page().psPlus(), "never older than 60 days");
    }

    @Test void psPlusTiersMonthlyIsEssentialCatalogIsExtraOrPremium() {
        var monthly = new PsPlusPost("m", PsPlusPost.Kind.MONTHLY, "December", List.of("A"), false, URI.create("https://blog.playstation.com/m"),
                now.minus(Duration.ofDays(5)), Optional.of(LocalDate.of(2026, 12, 1)), Optional.of(LocalDate.of(2027, 1, 4)), Optional.empty());
        var catalogPost = new PsPlusPost("c", PsPlusPost.Kind.CATALOG, "December", List.of(), false, URI.create("https://blog.playstation.com/c"),
                now.minus(Duration.ofDays(1)), Optional.empty(), Optional.empty(), Optional.empty(), List.of(
                new PsPlusPost.Game("B", List.of("PS5"), Optional.empty(), Optional.of("A big adventure."), Optional.empty()),
                new PsPlusPost.Game("C", List.of("PS4"), Optional.empty(), Optional.of("A classic, with PlayStation Plus Premium."), Optional.empty())));
        feed = List.of(monthly, catalogPost);
        game("9N0000000004", "Ori");
        shelves.put(GamePass.Shelf.ADDED, List.of("9N0000000004"));
        news().run(now);
        var tiers = page().psPlus();
        assertEquals(List.of(ConsolePage.Tier.ESSENTIAL, ConsolePage.Tier.EXTRA, ConsolePage.Tier.PREMIUM), tiers.stream().map(ConsolePage.PsTier::tier).toList());
        assertEquals("B", tiers.get(1).games().getFirst().name());
        assertEquals("C", tiers.get(2).games().getFirst().name());
    }
}
