package org.bunnys.bunnynexus.web;

import org.bunnys.bunnynexus.deals.Deal;
import org.bunnys.bunnynexus.deals.DealSnapshot;
import org.bunnys.bunnynexus.freebies.FreebieOffer;

import java.net.URI;
import java.time.Instant;
import java.util.*;

/**
 * Turns the bot's records into the site's (section 6.1). The second line of defence after the feeds' own checks:
 * only live, owner-approved offers pass; every URL must be absolute https with a host, otherwise an image or page
 * link is dropped and an item without a valid claim or store link is skipped.
 */
final class SiteMapping {
    private SiteMapping() {}

    /** Approved by the owner: {@code APPROVED}, or {@code COMPLETED} (approved and every delivery finished). */
    static boolean approved(FreebieOffer.State state) {
        return state == FreebieOffer.State.APPROVED || state == FreebieOffer.State.COMPLETED;
    }

    static List<SiteData.PublicFreebie> freebies(List<FreebieOffer> offers, Instant now) {
        List<SiteData.PublicFreebie> out = new ArrayList<>();
        for (FreebieOffer o : offers) {
            // PS Plus, Game Pass and console items are console news, not free games.
            if (!approved(o.state()) || o.ended(now) || o.store().news()) continue;
            Optional<URI> claim = https(o.claimUrl());
            if (claim.isEmpty() || o.title() == null || o.title().isBlank()) continue;
            out.add(new SiteData.PublicFreebie(o.id(), title(o.title()), o.store(), o.platforms(), o.worth().filter(w -> !w.isBlank()),
                    o.endsAt(), o.endEstimated(), o.image().flatMap(SiteMapping::https), claim.get(), https(o.pageUrl())));
        }
        out.sort(Comparator.comparing((SiteData.PublicFreebie f) -> f.store().ordinal())
                .thenComparing(f -> f.endsAt().orElse(Instant.MAX))
                .thenComparing(SiteData.PublicFreebie::title));
        return List.copyOf(out);
    }

    static List<SiteData.PublicDeal> deals(DealSnapshot snapshot) {
        List<SiteData.PublicDeal> out = new ArrayList<>();
        for (Deal d : snapshot.deals()) {
            Optional<URI> link = https(d.link());
            if (link.isEmpty()) continue;
            out.add(new SiteData.PublicDeal(d.id(), d.title(), d.store(), d.saleCents(), d.normalCents(), d.percentOff(), d.ratingText(),
                    d.endsAt(), link.get(), snapshot.lowest(d)));
        }
        return List.copyOf(out);
    }

    /** GamerPower titles end in " Giveaway"; the site, like the ads, shows the game's name. */
    static String title(String raw) { return raw.strip().replaceFirst("\\s+Giveaway$", ""); }

    static Optional<URI> https(URI uri) {
        if (uri == null) return Optional.empty();
        return Html.url(uri).isPresent() && uri.isAbsolute() ? Optional.of(uri) : Optional.empty();
    }
}
