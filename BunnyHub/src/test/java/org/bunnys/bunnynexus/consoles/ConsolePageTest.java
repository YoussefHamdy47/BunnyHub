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

    ConsolePage page() { return ConsolePage.of(store.recent(now.minus(ConsoleNews.KEEP)), store.page, new SourceHealth(ConsoleNews.sources(), rows, t -> {}).lastSuccesses(), now); }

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
