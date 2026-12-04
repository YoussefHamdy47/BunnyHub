package org.bunnys.bunnynexus.consoles;

import org.bunnys.bunnynexus.freebies.FreebieStore;

import java.net.URI;
import java.time.Instant;
import java.time.LocalDate;
import java.util.*;

/**
 * What the Console page shows (contract v8), from stored data only: PS Plus by tier, the Game Pass lists with their
 * dates, this week's Free Play Days, and the console items listed now. Nothing is fetched. Pure.
 *
 * @param sources each console source's last success, by source ID
 */
public record ConsolePage(List<PsTier> psPlus, List<Shelved> leaving, List<Shelved> coming, List<Shelved> added,
                          Optional<FreePlayDays.Week> freePlayDays, List<ConsoleItem> items, Map<String, Instant> sources) {
    public ConsolePage {
        psPlus = List.copyOf(psPlus); leaving = List.copyOf(leaving); coming = List.copyOf(coming); added = List.copyOf(added);
        items = List.copyOf(items); sources = Map.copyOf(sources);
    }

    public static final ConsolePage EMPTY = new ConsolePage(List.of(), List.of(), List.of(), List.of(), Optional.empty(), List.of(), Map.of());

    /** PS Plus tiers, in this order. Monthly games are Essential's; Game Catalog games are Extra's, Premium's when the post says so. */
    public enum Tier { ESSENTIAL("essential", "PS Plus Essential"), EXTRA("extra", "PS Plus Extra"), PREMIUM("premium", "PS Plus Premium");
        public final String id, service;
        Tier(String id, String service) { this.id = id; this.service = service; }
    }

    public record PsTier(Tier tier, String month, Optional<LocalDate> from, Optional<LocalDate> until, URI link, List<ConsoleCurrent.Game> games) {
        public PsTier { games = List.copyOf(games); }
    }

    /**
     * One Game Pass game. {@code date}: Leaving, the day it leaves; Coming, the day it arrives; both from Xbox Wire,
     * matched by exact normalized title, empty when there is no match. {@code addedAt}: Added, when the bot first saw it.
     */
    public record Shelved(GamePass.Game game, Optional<LocalDate> date, Optional<Instant> addedAt) {}

    static ConsolePage of(List<ConsoleNews.Post> recent, ConsoleNews.PageData page, Map<String, Instant> sources, Instant now) {
        List<PsTier> tiers = new ArrayList<>();
        var current = ConsoleNews.current(recent, ConsoleNews.State.EMPTY, now).stream().filter(p -> p.store() == FreebieStore.PS_PLUS)
                .flatMap(p -> p.psPlus().stream()).toList();
        for (Tier tier : Tier.values()) {
            for (PsPlusPost p : current) {
                boolean monthly = p.kind() == PsPlusPost.Kind.MONTHLY;
                if (monthly != (tier == Tier.ESSENTIAL)) continue;
                var games = games(p).stream().filter(g -> tier == Tier.ESSENTIAL || premium(g) == (tier == Tier.PREMIUM)).toList();
                if (!games.isEmpty()) tiers.add(new PsTier(tier, p.month(), p.from(), p.until(), p.link(), games));
            }
        }
        var dates = page.dates();
        var shelves = page.shelves();
        List<Shelved> leaving = shelves.getOrDefault(GamePass.Shelf.LEAVING, List.of()).stream()
                .map(g -> new Shelved(g, Optional.ofNullable(dates.leaving().get(XboxWire.normalize(g.title()))), Optional.empty()))
                .sorted(Comparator.comparing((Shelved s) -> s.date().orElse(LocalDate.MAX))).toList();
        List<Shelved> coming = shelves.getOrDefault(GamePass.Shelf.COMING, List.of()).stream()
                .map(g -> new Shelved(g, Optional.ofNullable(dates.coming().get(XboxWire.normalize(g.title()))), Optional.empty()))
                .sorted(Comparator.comparing((Shelved s) -> s.date().orElse(LocalDate.MAX))).toList();
        List<Shelved> added = shelves.getOrDefault(GamePass.Shelf.ADDED, List.of()).stream()
                .map(g -> new Shelved(g, Optional.empty(), Optional.ofNullable(page.addedAt().get(g.id())).filter(at -> !at.equals(ConsoleNews.UNKNOWN))))
                .toList();
        var items = page.items().stream().filter(i -> i.ends().map(end -> end.isAfter(now)).orElse(true)).toList();
        return new ConsolePage(tiers, leaving, coming, added, FreePlayDays.current(page.weeks(), now), items, sources);
    }

    /** A Game Catalog game the post marks as Premium (Classics and the like). */
    static boolean premium(ConsoleCurrent.Game g) {
        return g.blurb().map(b -> b.toLowerCase(Locale.ROOT).contains("premium")).orElse(false)
                || g.platforms().stream().anyMatch(p -> p.toLowerCase(Locale.ROOT).contains("premium"));
    }

    private static List<ConsoleCurrent.Game> games(PsPlusPost p) {
        var listed = !p.details().isEmpty() ? p.details() : p.games().stream()
                .map(name -> new PsPlusPost.Game(name, List.of(), Optional.empty(), Optional.empty(), Optional.empty())).toList();
        return listed.stream().map(g -> new ConsoleCurrent.Game(g.name(), g.platforms(), g.image(), g.blurb(), g.storeSearch())).toList();
    }
}
