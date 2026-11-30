package org.bunnys.bunnynexus.web;

import org.bunnys.bunnynexus.deals.DealStore;
import org.bunnys.bunnynexus.freebies.FreebieStore;

import java.net.URI;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/**
 * Everything public pages and the API read (section 6.1). Production: {@link LiveSiteData}, backed by the running
 * systems; tests: fixed data. The records here are the site's own view: no review, delivery or audit fields exist in
 * them, so no page or API answer can show one.
 */
public interface SiteData {
    /** Changes when anything below changes, and at most once a minute for the "ends in" texts. */
    long version();

    /** Live, owner-approved free games, sorted by store then end time. */
    List<PublicFreebie> free();

    /** The good deals of the last refresh, best first (the same ranking as {@code /deals}); one store when given. */
    List<PublicDeal> deals(Optional<DealStore> store);

    Stats stats();

    /** When {@link #free()} was last read successfully; empty on a cold start before the first read. */
    Optional<Instant> freeUpdatedAt();

    /** When the deal snapshot was fetched; empty before the first refresh, or when it is over a day old. */
    Optional<Instant> dealsUpdatedAt();

    /** The bot's invite link, once Discord reported the bot ready. */
    Optional<String> inviteUrl();

    Instant now();

    /**
     * One free game as the site shows it.
     *
     * @param image   https art, or empty
     * @param claim   https claim link (games without one are never listed)
     * @param page    the source's https page for the giveaway, or empty
     */
    record PublicFreebie(String id, String title, FreebieStore store, String platforms, Optional<String> worth,
                         Optional<Instant> endsAt, boolean endEstimated, Optional<URI> image, URI claim, Optional<URI> page) {
        public PublicFreebie {
            Objects.requireNonNull(id); Objects.requireNonNull(title); Objects.requireNonNull(store); Objects.requireNonNull(claim);
            platforms = platforms == null ? "" : platforms;
        }
    }

    /** One deal as the site shows it. Money in US cents. */
    record PublicDeal(String id, String title, DealStore store, long priceCents, long normalCents, int percentOff, String rating,
                      Optional<Instant> endsAt, URI url, boolean lowest) {
        public PublicDeal { Objects.requireNonNull(id); Objects.requireNonNull(title); Objects.requireNonNull(store); Objects.requireNonNull(url); }
    }

    /** @param servers servers the bot is in; @param monthWorth "$312": worth of the games given away in the last 30 days */
    record Stats(int servers, int monthGames, String monthWorth) {}
}
