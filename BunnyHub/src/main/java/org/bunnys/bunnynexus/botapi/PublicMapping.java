package org.bunnys.bunnynexus.botapi;

import org.bunnys.bunnynexus.deals.Deal;
import org.bunnys.bunnynexus.details.DetailsText;
import org.bunnys.bunnynexus.details.GameDetailsSystem;
import org.bunnys.bunnynexus.freebies.FreebieOffer;
import org.bunnys.bunnynexus.freebies.FreebieStore;
import org.bunnys.bunnynexus.freebies.PublicOffer;
import org.bunnys.bunnynexus.ratings.SteamRatings;

import java.net.URI;
import java.time.Instant;
import java.util.*;
import java.util.regex.Pattern;

/**
 * Turns the bot's records into the API's (section 6.2). The second line of defence after the feeds' own checks: only
 * live, owner-approved offers pass, never pending, rejected or stopped ones; every URL must be absolute https with a
 * host, otherwise an image is dropped and an item without a valid claim or store link is skipped.
 */
final class PublicMapping {
    private PublicMapping() {}

    /** Approved by the owner: {@code APPROVED}, or {@code COMPLETED} (approved and every delivery finished). */
    static boolean approved(FreebieOffer.State state) {
        return state == FreebieOffer.State.APPROVED || state == FreebieOffer.State.COMPLETED;
    }

    /** The details reference of a game, by its free-game or deal ID. */
    interface Refs { Optional<GameDetailsSystem.Ref> ref(String gameKey); }
    static final Refs NO_DETAILS = key -> Optional.empty();

    static List<PublicData.PublicFreebie> freebies(List<FreebieOffer> offers, Instant now) { return freebies(offers, now, NO_DETAILS); }

    static List<PublicData.PublicFreebie> freebies(List<FreebieOffer> offers, Instant now, Refs refs) {
        return offers(offers.stream().map(PublicMapping::plain).toList(), now, refs);
    }

    /** An offer without its card facts. */
    private static PublicOffer plain(FreebieOffer o) {
        return new PublicOffer(o, "", "", Optional.empty(), List.of(), List.of(), Optional.empty(), List.of(), o.discoveredAt());
    }

    static List<PublicData.PublicFreebie> offers(List<PublicOffer> live, Instant now, Refs refs) {
        return offers(live, now, refs, StoreLinks.shared());
    }

    static List<PublicData.PublicFreebie> offers(List<PublicOffer> live, Instant now, Refs refs, StoreLinks links) {
        List<PublicData.PublicFreebie> out = new ArrayList<>();
        for (PublicOffer p : live) {
            if (p.offer().ended(now)) continue;
            one(p, refs, links).ifPresent(out::add);
        }
        out = new ArrayList<>(once(out));
        out.sort(ORDER);
        return List.copyOf(out);
    }

    /**
     * One approved offer, live or ended: empty for any other state, console news, or an offer without a title or a
     * valid claim link.
     */
    private static Optional<PublicData.PublicFreebie> one(PublicOffer p, Refs refs, StoreLinks links) {
        FreebieOffer o = p.offer();
        // PS Plus, Game Pass and console items are console news, not free games.
        if (!approved(o.state()) || o.store().news()) return Optional.empty();
        Optional<URI> claim = https(o.claimUrl());
        if (claim.isEmpty() || o.title() == null || o.title().isBlank()) return Optional.empty();
        Optional<GameDetailsSystem.Ref> ref = refs.ref(o.id());
        Optional<String> mature = ref.flatMap(GameDetailsSystem.Ref::mature).filter(l -> l.equals("mature") || l.equals("adult"));
        boolean adult = mature.filter("adult"::equals).isPresent();
        Optional<Long> popularity = p.rating().map(r -> r.reviews()).or(() -> ref.flatMap(GameDetailsSystem.Ref::reviews));
        // Adult-only games: never the store's sexual-content description (contract v6).
        var extra = new PublicData.Extra(popularity, DetailsText.line(p.postTitle(), 256), adult ? "" : DetailsText.line(p.description(), 320), p.blocked(), p.only(),
                p.checkout().flatMap(PublicMapping::https), Optional.of(p.postedAt()), o.bonus(), PublicTitles.key(o.title()) || !onStore(o.store(), claim.get()),
                o.sourceLabel(), p.rating(), p.mobile().stream().filter(m -> https(m.page()).isPresent()).toList(),
                ref.map(GameDetailsSystem.Ref::art).orElse(List.of()));
        StoreLinks.Link link = links.claim(o.store(), claim.get());
        var page = new PublicData.Page(p.publicId().filter(id -> org.bunnys.bunnynexus.freebies.PublicIds.FORMAT.matcher(id).matches()),
                access(o), mature, link.sponsored(), p.repeat());
        return Optional.of(new PublicData.PublicFreebie(o.id(), PublicTitles.clean(o.title()), o.store(), o.platforms(), o.worth().filter(w -> !w.isBlank()),
                o.endsAt(), o.endEstimated(), o.image().flatMap(PublicMapping::https), link.url(), o.horror(),
                ref.map(GameDetailsSystem.Ref::detailsId), ref.map(GameDetailsSystem.Ref::genres).orElse(List.of()), extra, page));
    }

    /** A game page (contract v6): the offer live or ended, with when it ended when that is known exactly. */
    static Optional<PublicData.FreePage> page(PublicOffer p, Instant now, Refs refs, StoreLinks links) {
        FreebieOffer o = p.offer();
        return one(p, refs, links).map(game -> {
            boolean ended = o.ended(now);
            return new PublicData.FreePage(game, ended, ended ? endedAt(o, p.goneAt(), now) : Optional.empty(), kind(game));
        });
    }

    /**
     * The earlier of a real end date that has passed and the time the source stopped listing it. An offer that went
     * before that time was recorded has none: it may have ended before its end date.
     */
    static Optional<Instant> endedAt(FreebieOffer o, Optional<Instant> goneAt, Instant now) {
        Optional<Instant> byDate = o.realEnd().filter(end -> !now.isBefore(end));
        if (o.gone() && goneAt.isEmpty()) return Optional.empty();
        if (goneAt.isPresent() && byDate.isPresent()) return Optional.of(goneAt.get().isBefore(byDate.get()) ? goneAt.get() : byDate.get());
        return goneAt.or(() -> byDate);
    }

    /** {@code bonus}: an in-game item, never the game itself; {@code key}: a key a site hands out; else the {@code game}. */
    static String kind(PublicData.PublicFreebie game) {
        if (game.extra().bonus() || game.store() == FreebieStore.CONSOLE_ITEMS) return "bonus";
        return game.extra().keyGiveaway() ? "key" : "game";
    }

    private record Need(Pattern name, PublicData.Service service) {}
    private static final int CI = Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE;
    private static final List<Need> SERVICES = List.of(
            new Need(Pattern.compile("\\b(playstation plus|ps plus|ps\\+)", CI), new PublicData.Service("psplus", "PS Plus")),
            new Need(Pattern.compile("\\b(xbox )?game ?pass\\b", CI), new PublicData.Service("gamepass", "Game Pass")),
            new Need(Pattern.compile("\\bnintendo switch online\\b", CI), new PublicData.Service("nso", "Nintendo Switch Online")),
            new Need(Pattern.compile("\\b(prime gaming|amazon prime)\\b", CI), new PublicData.Service("prime", "Prime Gaming")));
    private static final Pattern REQUIRED = Pattern.compile(
            "\\b(requires?|required|membership|members?|subscription|subscribers?|need(s|ed)?|active)\\b", CI);
    private static final Pattern SENTENCES = Pattern.compile("(?<=[.!?])\\s+|\\R+");

    /**
     * How the game is had, from the offer's own text only (contract v6). {@code subscription} only when a sentence names
     * the service and says it is needed. A service named without that, and any console offer, is {@code unknown}: never
     * shown as free. Everything else is {@code free}.
     */
    static PublicData.Access access(FreebieOffer o) {
        boolean named = false;
        for (String text : new String[]{o.title(), o.description(), o.instructions()}) {
            if (text == null) continue;
            for (String sentence : SENTENCES.split(text)) {
                for (Need need : SERVICES) {
                    if (!need.name().matcher(sentence).find()) continue;
                    if (REQUIRED.matcher(sentence).find()) return new PublicData.Access("subscription", Optional.of(need.service()), Optional.empty());
                    named = true;
                }
            }
        }
        if (named || o.store().section() == org.bunnys.bunnynexus.freebies.FreebieSection.CONSOLE) return PublicData.Access.UNKNOWN;
        return PublicData.Access.FREE;
    }

    /**
     * Epic, Steam and GOG first, then the other PC stores, then consoles, then mobile. In each, the most reviewed first;
     * games with no review count last, soonest to end first.
     */
    static final Comparator<PublicData.PublicFreebie> ORDER = Comparator.comparingInt((PublicData.PublicFreebie f) -> group(f.store()))
            .thenComparing(f -> f.extra().popularity().isEmpty())
            .thenComparing(f -> f.extra().popularity().orElse(0L), Comparator.reverseOrder())
            .thenComparing(f -> f.endsAt().orElse(Instant.MAX))
            .thenComparing(PublicData.PublicFreebie::title);

    private static int group(FreebieStore store) {
        if (store == FreebieStore.EPIC || store == FreebieStore.STEAM || store == FreebieStore.GOG) return 0;
        return switch (store.section()) {
            case MAJOR_PC, OTHER_PC -> 1;
            case CONSOLE -> 2;
            case MOBILE -> 3;
        };
    }

    /**
     * One entry per game and store when two sources list the same game: the store's own listing wins over an
     * aggregator's, and takes over a review count or art only the other one had.
     */
    private static List<PublicData.PublicFreebie> once(List<PublicData.PublicFreebie> games) {
        Map<String, PublicData.PublicFreebie> kept = new LinkedHashMap<>();
        for (var g : games) {
            String name = SteamRatings.normalize(g.title());
            kept.merge(g.store() + "|" + (name.isEmpty() ? g.id() : name), g, (a, b) -> {
                var first = aggregator(a) && !aggregator(b) ? b : a;
                var other = first == a ? b : a;
                var x = first.extra();
                return first.with(new PublicData.Extra(x.popularity().or(() -> other.extra().popularity()), x.postTitle(), x.description(), x.blocked(), x.only(),
                        x.checkout().or(() -> other.extra().checkout()), x.postedAt(), x.bonus(), x.keyGiveaway(), x.poweredBy(),
                        x.rating().or(() -> other.extra().rating()), x.mobile(), x.art().isEmpty() ? other.extra().art() : x.art()));
            });
        }
        return List.copyOf(kept.values());
    }

    private static boolean aggregator(PublicData.PublicFreebie g) { return g.id().startsWith("gamerpower:"); }

    /** A major PC store's game whose claim link is the store's own site; other stores have no single site. */
    static boolean onStore(FreebieStore store, URI claim) {
        List<String> sites = switch (store) {
            case EPIC -> List.of("epicgames.com");
            case STEAM -> List.of("steampowered.com", "steamcommunity.com");
            case GOG -> List.of("gog.com");
            case UBISOFT -> List.of("ubisoft.com", "ubi.com");
            case EA -> List.of("ea.com", "origin.com");
            case BATTLENET -> List.of("battle.net", "blizzard.com");
            default -> List.of();
        };
        String host = claim.getHost().toLowerCase(Locale.ROOT);
        return sites.isEmpty() || sites.stream().anyMatch(s -> host.equals(s) || host.endsWith("." + s));
    }

    /** Deals in the order given (the snapshot's ranking); those without an https link are skipped. */
    static List<PublicData.PublicDeal> deals(List<Deal> deals) { return deals(deals, NO_DETAILS); }

    static List<PublicData.PublicDeal> deals(List<Deal> deals, Refs refs) {
        List<PublicData.PublicDeal> out = new ArrayList<>();
        for (Deal d : deals) {
            Optional<URI> link = https(d.link());
            if (link.isEmpty()) continue;
            out.add(new PublicData.PublicDeal(d.id(), d.title(), d.store(), d.saleCents(), d.normalCents(), d.percentOff(), d.ratingText(),
                    d.endsAt(), link.get(), refs.ref(d.id()).map(GameDetailsSystem.Ref::detailsId),
                    refs.ref(d.id()).map(GameDetailsSystem.Ref::genres).orElse(List.of()),
                    d.image().or(() -> refs.ref(d.id()).flatMap(r -> r.art().stream().findFirst())),
                    d.critics() || d.reviews() <= 0 ? Optional.empty() : Optional.of((long) d.reviews())));
        }
        return List.copyOf(out);
    }

    /** Absolute https with a host and no user info, at most 2,048 characters of printable ASCII with no quotes or brackets. */
    static Optional<URI> https(URI uri) {
        if (uri == null || !uri.isAbsolute() || !"https".equalsIgnoreCase(uri.getScheme()) || uri.getHost() == null
                || uri.getHost().isEmpty() || uri.getRawUserInfo() != null) return Optional.empty();
        String s = uri.toASCIIString();
        if (s.length() > Pipeline.MAX_TARGET) return Optional.empty();
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c <= 0x20 || c >= 0x7F || c == '\\' || c == '"' || c == '<' || c == '>' || c == '`') return Optional.empty();
        }
        return Optional.of(URI.create(s));
    }
}
