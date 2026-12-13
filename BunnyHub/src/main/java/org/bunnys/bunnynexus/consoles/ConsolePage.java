package org.bunnys.bunnynexus.consoles;

import org.bunnys.bunnynexus.freebies.FreebieStore;
import org.bunnys.bunnynexus.health.SourceHealth;

import java.net.URI;
import java.time.Instant;
import java.time.LocalDate;
import java.util.*;

/**
 * What the Console page shows (contract v8), from stored data only: PS Plus by tier, the Game Pass lists with their
 * dates, this week's Free Play Days, and the console items listed now. Nothing is fetched. Pure.
 *
 * @param sources how each source behind the page stands (console sources, then the PlayStation and Xbox deal stores)
 */
public record ConsolePage(List<PsTier> psPlus, List<Shelved> leaving, List<Shelved> coming, List<Shelved> added,
                          Optional<FreePlayDays.Week> freePlayDays, List<ConsoleItem> items, List<SourceHealth.Status> sources) {
    public ConsolePage {
        psPlus = List.copyOf(psPlus); leaving = List.copyOf(leaving); coming = List.copyOf(coming); added = List.copyOf(added);
        items = List.copyOf(items); sources = List.copyOf(sources);
    }

    public static final ConsolePage EMPTY = new ConsolePage(List.of(), List.of(), List.of(), List.of(), Optional.empty(), List.of(), List.of());

    /** A Game Catalog post stays on the page until the next one, but never longer than this. */
    static final java.time.Duration CATALOG_SHOWN = java.time.Duration.ofDays(60);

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

    static ConsolePage of(List<ConsoleNews.Post> recent, ConsoleNews.PageData page, List<SourceHealth.Status> sources, Instant now) {
        List<PsTier> tiers = new ArrayList<>();
        var current = psPlus(recent, page.ps(), now);
        for (Tier tier : Tier.values()) {
            for (PsPlusPost p : current) {
                boolean monthly = p.kind() == PsPlusPost.Kind.MONTHLY;
                if (monthly != (tier == Tier.ESSENTIAL)) continue;
                var games = games(p).stream().filter(g -> tier == Tier.ESSENTIAL || premium(g) == (tier == Tier.PREMIUM))
                        .map(g -> new ConsoleCurrent.Game(g.name(), g.platforms(), g.image(), g.blurb(), g.storeSearch())).toList();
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

    /**
     * The PS Plus posts shown: the newest of each kind, from the feed's copy in the page data or the posts made. Monthly
     * games while they can be claimed; a Game Catalog post until the next one ({@link #CATALOG_SHOWN} at most), since
     * its games stay in the catalog.
     */
    static List<PsPlusPost> psPlus(List<ConsoleNews.Post> recent, List<PsPlusPost> feed, Instant now) {
        LocalDate today = LocalDate.ofInstant(now, java.time.ZoneOffset.UTC);
        Map<PsPlusPost.Kind, PsPlusPost> newest = new EnumMap<>(PsPlusPost.Kind.class);
        var all = new ArrayList<>(feed);
        for (var post : recent) if (post.store() == FreebieStore.PS_PLUS || post.store() == FreebieStore.PS_PLUS_CATALOG) post.psPlus().ifPresent(all::add);
        for (PsPlusPost p : all) newest.merge(p.kind(), p, (a, b) -> a.published().isAfter(b.published()) ? a : b);
        List<PsPlusPost> out = new ArrayList<>();
        for (PsPlusPost p : newest.values()) {
            boolean shown = p.kind() == PsPlusPost.Kind.MONTHLY
                    ? p.until().map(until -> !today.isAfter(until)).orElse(java.time.YearMonth.from(p.published().atZone(java.time.ZoneOffset.UTC)).equals(java.time.YearMonth.from(today)))
                    : p.published().isAfter(now.minus(CATALOG_SHOWN));
            if (shown) out.add(p);
        }
        return out;
    }

    /** A Game Catalog game the post lists under its Premium heading, or whose line or platforms say Premium (Classics and the like). */
    static boolean premium(PsPlusPost.Game g) {
        return g.premium() || g.blurb().map(b -> b.toLowerCase(Locale.ROOT).contains("premium")).orElse(false)
                || g.platforms().stream().anyMatch(p -> p.toLowerCase(Locale.ROOT).contains("premium"));
    }

    /** The post's games: their sections when the post has any, otherwise just the title's names. */
    private static List<PsPlusPost.Game> games(PsPlusPost p) {
        return !p.details().isEmpty() ? p.details() : p.games().stream()
                .map(name -> new PsPlusPost.Game(name, List.of(), Optional.empty(), Optional.empty(), Optional.empty())).toList();
    }
}
