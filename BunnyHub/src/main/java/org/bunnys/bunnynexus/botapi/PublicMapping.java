package org.bunnys.bunnynexus.botapi;

import org.bunnys.bunnynexus.deals.Deal;
import org.bunnys.bunnynexus.details.GameDetailsSystem;
import org.bunnys.bunnynexus.freebies.FreebieOffer;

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
        List<PublicData.PublicFreebie> out = new ArrayList<>();
        for (FreebieOffer o : offers) {
            // PS Plus, Game Pass and console items are console news, not free games.
            if (!approved(o.state()) || o.ended(now) || o.store().news()) continue;
            Optional<URI> claim = https(o.claimUrl());
            if (claim.isEmpty() || o.title() == null || o.title().isBlank()) continue;
            out.add(new PublicData.PublicFreebie(o.id(), title(o.title()), o.store(), o.platforms(), o.worth().filter(w -> !w.isBlank()),
                    o.endsAt(), o.endEstimated(), o.image().flatMap(PublicMapping::https), claim.get(), o.horror(),
                    refs.ref(o.id()).map(GameDetailsSystem.Ref::detailsId), refs.ref(o.id()).map(GameDetailsSystem.Ref::genres).orElse(List.of())));
        }
        out.sort(Comparator.comparing((PublicData.PublicFreebie f) -> f.store().ordinal())
                .thenComparing(f -> f.endsAt().orElse(Instant.MAX))
                .thenComparing(PublicData.PublicFreebie::title));
        return List.copyOf(out);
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
                    refs.ref(d.id()).map(GameDetailsSystem.Ref::genres).orElse(List.of())));
        }
        return List.copyOf(out);
    }

    /** GamerPower titles end in " Giveaway"; the site, like the ads, shows the game's name. */
    static String title(String raw) { return raw.strip().replaceFirst("\\s+Giveaway$", ""); }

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
