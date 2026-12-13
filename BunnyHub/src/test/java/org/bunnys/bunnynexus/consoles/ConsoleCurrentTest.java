package org.bunnys.bunnynexus.consoles;

import org.bunnys.bunnynexus.freebies.FreebieStore;
import org.junit.jupiter.api.Test;

import java.net.URI;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;

/** The Bot API's console list: only what is stored, only what is current. */
class ConsoleCurrentTest {
    static final Instant NOW = Instant.parse("2026-12-10T12:00:00Z");

    static ConsoleNews.Post ps(String id, PsPlusPost.Kind kind, String month, Instant published, LocalDate until, List<PsPlusPost.Game> details) {
        var post = new PsPlusPost(id, kind, month, List.of("A", "B"), false, URI.create("https://blog.playstation.com/" + id), published,
                Optional.of(until.minusDays(34)), Optional.of(until), Optional.empty(), details);
        return ConsoleNews.Post.of(id, FreebieStore.PS_PLUS, published, post);
    }

    static ConsoleNews.Post gp(String id, Instant at, GamePass.Shelf shelf, String... ids) {
        return ConsoleNews.Post.of(id, FreebieStore.GAME_PASS, at, Map.of(shelf, List.of(ids).stream()
                .map(g -> new GamePass.Game(g, "Game " + g, Optional.empty(), true, Optional.empty())).toList()));
    }

    @Test void theMonthlyGamesWhileTheyCanBeClaimed() {
        var november = ps("nov", PsPlusPost.Kind.MONTHLY, "November", Instant.parse("2026-10-28T12:00:00Z"), LocalDate.of(2026, 11, 30), List.of());
        var december = ps("dec", PsPlusPost.Kind.MONTHLY, "December", Instant.parse("2026-11-25T12:00:00Z"), LocalDate.of(2027, 1, 4),
                List.of(new PsPlusPost.Game("A", List.of("PS5"), Optional.empty(), Optional.of("First."), Optional.empty())));
        var catalog = ps("cat", PsPlusPost.Kind.CATALOG, "December", Instant.parse("2026-12-09T12:00:00Z"), LocalDate.of(2027, 1, 4), List.of());
        var current = ConsoleCurrent.of(List.of(november, december, catalog), NOW).psPlus().orElseThrow();
        assertEquals("December", current.month());
        assertEquals(Optional.of(LocalDate.of(2027, 1, 4)), current.until());
        assertEquals(List.of("A"), current.games().stream().map(ConsoleCurrent.Game::name).toList());
        assertTrue(ConsoleCurrent.of(List.of(november), NOW).psPlus().isEmpty(), "last month's games are never shown");
        assertEquals(List.of("A", "B"), ConsoleCurrent.of(List.of(ps("x", PsPlusPost.Kind.MONTHLY, "December", NOW, LocalDate.of(2027, 1, 4), List.of())), NOW)
                .psPlus().orElseThrow().games().stream().map(ConsoleCurrent.Game::name).toList(), "names only when the post's sections weren't read");
    }

    @Test void recentGamePassAdditionsNewestFirstOnce() {
        var current = ConsoleCurrent.of(List.of(
                gp("old", NOW.minus(Duration.ofDays(31)), GamePass.Shelf.ADDED, "AAAAAAAAAAA1"),
                gp("one", NOW.minus(Duration.ofDays(9)), GamePass.Shelf.ADDED, "AAAAAAAAAAA2", "AAAAAAAAAAA3"),
                gp("coming", NOW.minus(Duration.ofDays(2)), GamePass.Shelf.COMING, "AAAAAAAAAAA4"),
                gp("two", NOW.minus(Duration.ofDays(1)), GamePass.Shelf.ADDED, "AAAAAAAAAAA5", "AAAAAAAAAAA2")), NOW);
        assertEquals(List.of("AAAAAAAAAAA5", "AAAAAAAAAAA2", "AAAAAAAAAAA3"), current.gamePass().stream().map(ConsoleCurrent.Added::id).toList());
        assertTrue(current.psPlus().isEmpty());
    }

    @Test void nothingStoredIsNothingShown() {
        assertEquals(new ConsoleCurrent(Optional.empty(), List.of()), ConsoleCurrent.of(List.of(), NOW));
    }
}
