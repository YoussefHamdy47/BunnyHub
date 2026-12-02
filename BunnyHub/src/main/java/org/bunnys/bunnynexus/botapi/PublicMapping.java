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
        List<PublicData.PublicFreebie> out = new ArrayList<>();
        for (PublicOffer p : live) {
            FreebieOffer o = p.offer();
            // PS Plus, Game Pass and console items are console news, not free games.
            if (!approved(o.state()) || o.ended(now) || o.store().news()) continue;
            Optional<URI> claim = https(o.claimUrl());
            if (claim.isEmpty() || o.title() == null || o.title().isBlank()) continue;
            Optional<GameDetailsSystem.Ref> ref = refs.ref(o.id());
            Optional<Long> popularity = p.rating().map(r -> r.reviews()).or(() -> ref.flatMap(GameDetailsSystem.Ref::reviews));
            var extra = new PublicData.Extra(popularity, DetailsText.line(p.postTitle(), 256), DetailsText.line(p.description(), 320), p.blocked(), p.only(),
                    p.checkout().flatMap(PublicMapping::https), Optional.of(p.postedAt()), o.bonus(), PublicTitles.key(o.title()) || !onStore(o.store(), claim.get()),
                    o.sourceLabel(), p.rating(), p.mobile().stream().filter(m -> https(m.page()).isPresent()).toList(),
                    ref.map(GameDetailsSystem.Ref::art).orElse(List.of()));
            out.add(new PublicData.PublicFreebie(o.id(), PublicTitles.clean(o.title()), o.store(), o.platforms(), o.worth().filter(w -> !w.isBlank()),
                    o.endsAt(), o.endEstimated(), o.image().flatMap(PublicMapping::https), claim.get(), o.horror(),
                    ref.map(GameDetailsSystem.Ref::detailsId), ref.map(GameDetailsSystem.Ref::genres).orElse(List.of()), extra));
        }
        out = new ArrayList<>(once(out));
        out.sort(ORDER);
        return List.copyOf(out);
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
