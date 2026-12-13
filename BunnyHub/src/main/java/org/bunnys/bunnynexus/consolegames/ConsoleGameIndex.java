package org.bunnys.bunnynexus.consolegames;

import org.bunnys.bunnynexus.consoles.ConsolePage;
import org.bunnys.bunnynexus.deals.Deal;
import org.bunnys.bunnynexus.deals.DealStore;

import java.text.Normalizer;
import java.time.Instant;
import java.time.LocalDate;
import java.util.*;
import java.util.regex.Pattern;

/**
 * Every console game the Console page shows, one per platform and store product, with all its current ways to play.
 * Keys are the store's own product IDs: {@code xbox:<Microsoft Store ID>}, {@code playstation:<PS Store product ID>}.
 * <p>Xbox: Game Pass (in it, leaving with its date, coming with its date), Free Play Days games whose post links the
 * store product, and the Xbox deals shown. PlayStation: the PS deals shown, and PS Plus games whose name matches one
 * of those deals exactly (after normalizing case, marks and punctuation): the PS Plus posts give no product ID, so a
 * PS Plus game without a matching deal gets no page. Pure.
 */
public final class ConsoleGameIndex {
    private ConsoleGameIndex() {}

    public enum Platform {
        XBOX("xbox", "Xbox"), PLAYSTATION("playstation", "PlayStation");
        public final String id, label;
        Platform(String id, String label) { this.id = id; this.label = label; }
        public static Optional<Platform> byId(String id) { return Arrays.stream(values()).filter(p -> p.id.equals(id)).findFirst(); }
    }

    /** One game: what the page needs to list it before its store details are read. */
    public record Entry(String key, Platform platform, String productId, String title, Optional<String> image, Optional<String> storeUrl,
                        List<ConsoleWay> ways) {
        public Entry { ways = ways.stream().sorted(ConsoleWay.ORDER).toList(); }
    }

    /** Microsoft Store big IDs, and PlayStation Store product IDs (the deals read's own check). */
    static final Pattern XBOX_ID = Pattern.compile("[0-9A-Z]{12}");
    static final Pattern PS_ID = Pattern.compile("[A-Z]{2}[0-9]{4}-[A-Z]{4}[0-9]{5}_00-[A-Z0-9]{16}");

    public static Optional<String> key(Platform platform, String productId) {
        if (productId == null) return Optional.empty();
        return (platform == Platform.XBOX ? XBOX_ID : PS_ID).matcher(productId).matches()
                ? Optional.of(platform.id + ":" + productId) : Optional.empty();
    }

    /** {@code psDeals}, {@code xboxDeals}: the deals the Console page shows, in its order. */
    public static Map<String, Entry> build(ConsolePage page, List<Deal> psDeals, List<Deal> xboxDeals) {
        Map<String, Builder> games = new LinkedHashMap<>();
        // Xbox.
        for (var s : page.added()) xbox(games, s.game().id(), s.game().title(), s.game().image())
                .add(ConsoleWay.subscription(ConsoleWay.GAME_PASS, Optional.empty()));
        for (var s : page.leaving()) xbox(games, s.game().id(), s.game().title(), s.game().image())
                .add(ConsoleWay.subscription(ConsoleWay.GAME_PASS, s.date()));
        for (var s : page.coming()) xbox(games, s.game().id(), s.game().title(), s.game().image())
                .add(ConsoleWay.coming(ConsoleWay.GAME_PASS, s.date()));
        page.freePlayDays().ifPresent(week -> week.games().forEach(g -> g.productId().ifPresent(id ->
                xbox(games, id, g.title(), g.image()).add(ConsoleWay.trial(g.gamePass().map(plan ->
                        new ConsoleWay.Service("game-pass-" + plan.toLowerCase(Locale.ROOT), "Game Pass " + plan)), g.until())))));
        for (Deal d : xboxDeals) deal(games, Platform.XBOX, d);
        // PlayStation: deals first, so PS Plus games can find their product by name.
        Map<String, String> psByName = new HashMap<>();
        for (Deal d : psDeals) deal(games, Platform.PLAYSTATION, d).ifPresent(b -> psByName.putIfAbsent(normalize(b.title), b.key));
        for (var tier : page.psPlus()) {
            var service = new ConsoleWay.Service("ps-plus-" + tier.tier().id, tier.tier().service);
            for (var g : tier.games()) {
                var builder = Optional.ofNullable(psByName.get(normalize(g.name()))).map(games::get);
                if (builder.isEmpty()) continue;
                builder.get().add(tier.tier() == ConsolePage.Tier.ESSENTIAL ? ConsoleWay.free(service, tier.until())
                        : ConsoleWay.subscription(service, Optional.empty()));
                if (builder.get().image.isEmpty()) builder.get().image = g.image();
            }
        }
        Map<String, Entry> out = new LinkedHashMap<>();
        games.forEach((k, b) -> { if (!b.ways.isEmpty()) out.put(k, b.entry()); });
        return out;
    }

    private static Builder xbox(Map<String, Builder> games, String id, String title, Optional<String> image) {
        var key = key(Platform.XBOX, id);
        if (key.isEmpty()) return new Builder("", Platform.XBOX, id, title, image); // Not indexed: a throwaway.
        var b = games.computeIfAbsent(key.get(), k -> new Builder(k, Platform.XBOX, id, title, image));
        if (b.image.isEmpty()) b.image = image;
        return b;
    }

    private static Optional<Builder> deal(Map<String, Builder> games, Platform platform, Deal d) {
        String prefix = platform.id + ":";
        if (!d.id().startsWith(prefix) || d.store() != (platform == Platform.XBOX ? DealStore.XBOX : DealStore.PLAYSTATION)) return Optional.empty();
        String id = d.id().substring(prefix.length());
        var key = key(platform, id);
        if (key.isEmpty()) return Optional.empty();
        var b = games.computeIfAbsent(key.get(), k -> new Builder(k, platform, id, d.title(), d.image()));
        if (b.image.isEmpty()) b.image = d.image();
        b.store = Optional.of(d.link().toString());
        b.add(ConsoleWay.deal(d.saleCents(), d.normalCents(), d.percentOff(), d.endsAt()));
        return Optional.of(b);
    }

    /** Lower case, no accents, trademark signs or punctuation, single spaces. */
    public static String normalize(String title) {
        String t = Normalizer.normalize(title.replaceAll("[™®©℠]", ""), Normalizer.Form.NFKD).replaceAll("\\p{M}", "").toLowerCase(Locale.ROOT);
        return t.replaceAll("[^a-z0-9]+", " ").strip();
    }

    private static final class Builder {
        final String key, productId, title; final Platform platform;
        Optional<String> image, store = Optional.empty();
        final List<ConsoleWay> ways = new ArrayList<>();
        Builder(String key, Platform platform, String productId, String title, Optional<String> image) {
            this.key = key; this.platform = platform; this.productId = productId; this.title = title; this.image = image;
        }
        void add(ConsoleWay way) { if (!ways.contains(way)) ways.add(way); }
        Entry entry() {
            var url = store.or(() -> Optional.of(platform == Platform.XBOX ? "https://www.xbox.com/en-US/games/store/x/" + productId
                    : "https://store.playstation.com/en-us/product/" + productId));
            return new Entry(key, platform, productId, title, image, url, ways);
        }
    }

    /** For tests and callers that want "now" as a day. */
    static LocalDate day(Instant at) { return LocalDate.ofInstant(at, java.time.ZoneOffset.UTC); }
}
