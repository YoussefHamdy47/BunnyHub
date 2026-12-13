package org.bunnys.bunnynexus.consoles;

import org.bunnys.bunnynexus.freebies.FreebieStore;

import java.net.URI;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.*;

/**
 * What PS Plus and Game Pass hold right now, from the stored console posts (docs/WEBSITE_DESIGN.md section 6.2): the
 * newest PS Plus monthly games while they can be claimed, and the games Game Pass added in the last {@link #RECENT}.
 * Nothing is fetched, and nothing that wasn't collected for the Discord posts appears. Pure.
 */
public record ConsoleCurrent(Optional<PsPlus> psPlus, List<Added> gamePass) {
    static final Duration RECENT = Duration.ofDays(30);
    static final int MAX_GAME_PASS = 60;

    /** @param from the first claim day, {@code until} the last; empty when the blog post doesn't say */
    public record PsPlus(String month, Optional<LocalDate> from, Optional<LocalDate> until, URI link, Optional<String> image, List<Game> games) {
        public PsPlus { games = List.copyOf(games); }
    }
    public record Game(String name, List<String> platforms, Optional<String> image, Optional<String> blurb, String link) {
        public Game { platforms = List.copyOf(platforms); }
    }
    public record Added(String id, String title, Optional<String> image, Optional<String> genre, long ratings, String link, Instant addedAt) {}

    public ConsoleCurrent { gamePass = List.copyOf(gamePass); }

    /** {@code recent}: stored PS Plus and Game Pass posts, oldest first. */
    static ConsoleCurrent of(List<ConsoleNews.Post> recent, Instant now) {
        Optional<PsPlus> ps = ConsoleNews.current(recent, ConsoleNews.State.EMPTY, now).stream()
                .flatMap(p -> p.psPlus().stream()).filter(p -> p.kind() == PsPlusPost.Kind.MONTHLY).findFirst()
                .map(p -> new PsPlus(p.month(), p.from(), p.until(), p.link(), p.image(), games(p)));
        Map<String, Added> added = new LinkedHashMap<>();
        for (ConsoleNews.Post post : recent.reversed()) {
            if (post.store() != FreebieStore.GAME_PASS || post.createdAt().isBefore(now.minus(RECENT))) continue;
            for (GamePass.Game g : post.gamePass().getOrDefault(GamePass.Shelf.ADDED, List.of()))
                added.putIfAbsent(g.id(), new Added(g.id(), g.title(), g.image(), g.genre(), g.ratings(), g.link(), post.createdAt()));
        }
        return new ConsoleCurrent(ps, added.values().stream().limit(MAX_GAME_PASS).toList());
    }

    /** The post's own game sections when it has them, otherwise just the names in its title. */
    private static List<Game> games(PsPlusPost p) {
        var listed = !p.details().isEmpty() ? p.details() : p.games().stream()
                .map(name -> new PsPlusPost.Game(name, List.of(), Optional.empty(), Optional.empty(), Optional.empty())).toList();
        return listed.stream().map(g -> new Game(g.name(), g.platforms(), g.image(), g.blurb(), g.storeSearch())).toList();
    }
}
