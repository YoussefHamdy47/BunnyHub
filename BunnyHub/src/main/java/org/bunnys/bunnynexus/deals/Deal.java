package org.bunnys.bunnynexus.deals;

import java.net.URI;
import java.time.Instant;
import java.util.Objects;
import java.util.Optional;

/**
 * One game on sale at one store, read from that store's own data. Money in whole US cents.
 *
 * @param id      {@code steam:<appid>} or {@code gog:<product id>}: the game at that store
 * @param link    the store's own page for the game (never a third-party redirect)
 * @param rating  Steam: percent positive; GOG: stars in tenths (47 = 4.7 of 5)
 * @param reviews how many reviews the rating is based on
 * @param endsAt  when the sale ends, when the store says
 * @param critics the rating is the critics' score out of 100 (IGDB), not players': Nintendo games that are not on Steam
 */
public record Deal(String id, DealStore store, String title, URI link, long saleCents, long normalCents, int percentOff,
                   int rating, int reviews, Optional<Instant> endsAt, boolean critics) {
    public Deal {
        Objects.requireNonNull(id); Objects.requireNonNull(store); Objects.requireNonNull(title);
        Objects.requireNonNull(link); Objects.requireNonNull(endsAt);
    }

    /** Rated by the store's players (or, for Nintendo, Steam's). */
    public Deal(String id, DealStore store, String title, URI link, long saleCents, long normalCents, int percentOff,
                int rating, int reviews, Optional<Instant> endsAt) {
        this(id, store, title, link, saleCents, normalCents, percentOff, rating, reviews, endsAt, false);
    }

    /**
     * "86% positive" on Steam, "rated 4.7/5" in stores that rate in stars, "86% positive on Steam" for Nintendo games
     * on Steam, "critics: 86/100" for the other Nintendo games.
     */
    public String ratingText() {
        if (critics) return "critics: " + rating + "/100";
        if (store.stars) return "rated " + rating / 10 + "." + rating % 10 + "/5";
        return rating + "% positive" + (store == DealStore.NINTENDO ? " on Steam" : "");
    }
}
