package org.bunnys.bunnynexus.botapi;

import org.bunnys.bunnynexus.deals.DealStore;
import org.bunnys.bunnynexus.freebies.FreebieStore;

import java.net.URI;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/**
 * Everything the public reads return (section 6). Production: {@link LivePublicData}, backed by the running systems;
 * tests: fixed data. The records here are the API's own view: no review, delivery or audit fields exist in them, so no
 * answer can show one.
 */
public interface PublicData {
    /** Live, owner-approved free games, sorted by store then end time. */
    List<PublicFreebie> free();

    /** When {@link #free()} was last read successfully; empty on a cold start before the first read. */
    Optional<Instant> freeUpdatedAt();

    /** The good deals of the last refresh, ranked as {@code /deals} ranks them; one store when given. */
    List<PublicDeal> deals(Optional<DealStore> store);

    /** When the deal snapshot was fetched; empty before the first refresh, or when it is over a day old. */
    Optional<Instant> dealsUpdatedAt();

    Stats stats();

    /** A game page (section 6.6), from storage only: never fetched on a request. */
    Optional<org.bunnys.bunnynexus.details.GameDetails> details(String detailsId);

    /**
     * One free game.
     *
     * @param image https art, or empty
     * @param claim https claim link (games without one are never listed)
     */
    record PublicFreebie(String id, String title, FreebieStore store, String platforms, Optional<String> worth,
                         Optional<Instant> endsAt, boolean endEstimated, Optional<URI> image, URI claim, boolean horror,
                         Optional<String> detailsId, List<String> genres) {
        public PublicFreebie {
            Objects.requireNonNull(id); Objects.requireNonNull(title); Objects.requireNonNull(store); Objects.requireNonNull(claim);
            Objects.requireNonNull(worth); Objects.requireNonNull(endsAt); Objects.requireNonNull(image); Objects.requireNonNull(detailsId);
            platforms = platforms == null ? "" : platforms;
            genres = List.copyOf(genres);
        }

        /** Without details. */
        public PublicFreebie(String id, String title, FreebieStore store, String platforms, Optional<String> worth, Optional<Instant> endsAt,
                             boolean endEstimated, Optional<URI> image, URI claim, boolean horror) {
            this(id, title, store, platforms, worth, endsAt, endEstimated, image, claim, horror, Optional.empty(), List.of());
        }
    }

    /** One deal. Money in US cents. */
    record PublicDeal(String id, String title, DealStore store, long priceCents, long normalCents, int percentOff, String rating,
                      Optional<Instant> endsAt, URI url, Optional<String> detailsId, List<String> genres) {
        public PublicDeal {
            Objects.requireNonNull(id); Objects.requireNonNull(title); Objects.requireNonNull(store); Objects.requireNonNull(url);
            Objects.requireNonNull(endsAt); Objects.requireNonNull(detailsId);
            genres = List.copyOf(genres);
        }

        /** Without details. */
        public PublicDeal(String id, String title, DealStore store, long priceCents, long normalCents, int percentOff, String rating,
                          Optional<Instant> endsAt, URI url) {
            this(id, title, store, priceCents, normalCents, percentOff, rating, endsAt, url, Optional.empty(), List.of());
        }
    }

    /** @param servers servers the bot is in; @param monthWorth "$312": worth of the games given away in the last 30 days */
    record Stats(int servers, int monthGames, String monthWorth) {}
}
