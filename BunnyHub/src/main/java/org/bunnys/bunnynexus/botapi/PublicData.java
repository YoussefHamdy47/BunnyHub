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

    /** PS Plus and Game Pass right now (contract v2); empty before the first read or while console news is off. */
    default Optional<org.bunnys.bunnynexus.consoles.ConsoleCurrent> console() { return Optional.empty(); }

    default Optional<Instant> consoleUpdatedAt() { return Optional.empty(); }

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
                         Optional<String> detailsId, List<String> genres, Extra extra) {
        public PublicFreebie {
            Objects.requireNonNull(id); Objects.requireNonNull(title); Objects.requireNonNull(store); Objects.requireNonNull(claim);
            Objects.requireNonNull(worth); Objects.requireNonNull(endsAt); Objects.requireNonNull(image); Objects.requireNonNull(detailsId);
            platforms = platforms == null ? "" : platforms;
            genres = List.copyOf(genres);
            if (extra == null) extra = Extra.NONE;
        }

        public PublicFreebie(String id, String title, FreebieStore store, String platforms, Optional<String> worth, Optional<Instant> endsAt,
                             boolean endEstimated, Optional<URI> image, URI claim, boolean horror, Optional<String> detailsId, List<String> genres) {
            this(id, title, store, platforms, worth, endsAt, endEstimated, image, claim, horror, detailsId, genres, Extra.NONE);
        }

        PublicFreebie with(Extra more) {
            return new PublicFreebie(id, title, store, platforms, worth, endsAt, endEstimated, image, claim, horror, detailsId, genres, more);
        }

        /** Without details. */
        public PublicFreebie(String id, String title, FreebieStore store, String platforms, Optional<String> worth, Optional<Instant> endsAt,
                             boolean endEstimated, Optional<URI> image, URI claim, boolean horror) {
            this(id, title, store, platforms, worth, endsAt, endEstimated, image, claim, horror, Optional.empty(), List.of());
        }
    }

    /**
     * What contract v2 adds to a free game.
     *
     * @param popularity   how many reviews the game has; empty when not known
     * @param postTitle    the title as the Discord card shows it; empty uses the game's title
     * @param keyGiveaway  a key handed out by a site rather than claimed in the store
     * @param poweredBy    "Epic Games", as the card's footer names its source
     * @param art          the store's own art: card size first, then the widest
     */
    record Extra(Optional<Long> popularity, String postTitle, String description, List<String> blocked, List<String> only, Optional<URI> checkout,
                 Optional<Instant> postedAt, boolean bonus, boolean keyGiveaway, String poweredBy,
                 Optional<org.bunnys.bunnynexus.ratings.GameRating> rating, List<org.bunnys.bunnynexus.freebies.PublicOffer.Mobile> mobile, List<String> art) {
        public static final Extra NONE = new Extra(Optional.empty(), "", "", List.of(), List.of(), Optional.empty(), Optional.empty(), false, false, "",
                Optional.empty(), List.of(), List.of());
        public Extra { blocked = List.copyOf(blocked); only = List.copyOf(only); mobile = List.copyOf(mobile); art = List.copyOf(art); }
    }

    /** One deal. Money in US cents. {@code popularity}: player reviews, empty for critics' scores. */
    record PublicDeal(String id, String title, DealStore store, long priceCents, long normalCents, int percentOff, String rating,
                      Optional<Instant> endsAt, URI url, Optional<String> detailsId, List<String> genres, Optional<String> image,
                      Optional<Long> popularity) {
        public PublicDeal {
            Objects.requireNonNull(id); Objects.requireNonNull(title); Objects.requireNonNull(store); Objects.requireNonNull(url);
            Objects.requireNonNull(endsAt); Objects.requireNonNull(detailsId);
            genres = List.copyOf(genres);
        }

        public PublicDeal(String id, String title, DealStore store, long priceCents, long normalCents, int percentOff, String rating,
                          Optional<Instant> endsAt, URI url, Optional<String> detailsId, List<String> genres) {
            this(id, title, store, priceCents, normalCents, percentOff, rating, endsAt, url, detailsId, genres, Optional.empty(), Optional.empty());
        }

        /** Without details. */
        public PublicDeal(String id, String title, DealStore store, long priceCents, long normalCents, int percentOff, String rating,
                          Optional<Instant> endsAt, URI url) {
            this(id, title, store, priceCents, normalCents, percentOff, rating, endsAt, url, Optional.empty(), List.of());
        }
    }

    /** @param members members across those servers; @param servers servers the bot is in; @param monthWorth "$312": worth of the games given away in the last 30 days */
    record Stats(int servers, long members, int monthGames, String monthWorth) {}
}
