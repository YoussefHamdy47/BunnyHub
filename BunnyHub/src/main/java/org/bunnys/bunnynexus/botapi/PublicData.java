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
    /** The Console page (contract v8): PS Plus by tier, the Game Pass lists, Free Play Days, items; empty before the first read. */
    default Optional<org.bunnys.bunnynexus.consoles.ConsolePage> consolePage() { return Optional.empty(); }

    /** Switch news the owner approved, still offered, newest first (contract v9); empty while it is off. Our text only. */
    default List<org.bunnys.bunnynexus.nintendo.SwitchNewsStore.Item> switchNews() { return List.of(); }

    /**
     * A free game's page (contract v6) by its public ID, live or ended; empty when unknown or not shown. Throws when
     * the bot's storage can't be read, which is not the same as "not found".
     */
    default Optional<FreePage> freePage(String publicId) { return Optional.empty(); }

    /** Contract v9: the page ID of a game the Console page lists now, by its key ({@code xbox:<id>}, {@code playstation:<id>}). */
    default Optional<String> consoleGameId(String key) { return Optional.empty(); }

    /** Contract v9: the page ID of a PS Plus game, by its PlayStation Blog name; empty when no store product matched it. */
    default Optional<String> psPlusGameId(String name) { return Optional.empty(); }

    /**
     * Contract v9: a console game's page by its public ID, listed or gone; empty when unknown. Throws when the bot's
     * storage can't be read, which is not the same as "not found".
     */
    default Optional<org.bunnys.bunnynexus.consolegames.ConsoleGameStore.Game> consoleGame(String publicId) { return Optional.empty(); }

    /** @param endedAt when it ended, when known exactly; @param kind {@code game}, {@code key} or {@code bonus} */
    record FreePage(PublicFreebie game, boolean ended, Optional<Instant> endedAt, String kind) {
        public FreePage { Objects.requireNonNull(game); Objects.requireNonNull(endedAt); Objects.requireNonNull(kind); }
    }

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
                         Optional<String> detailsId, List<String> genres, Extra extra, Page page) {
        public PublicFreebie {
            Objects.requireNonNull(id); Objects.requireNonNull(title); Objects.requireNonNull(store); Objects.requireNonNull(claim);
            Objects.requireNonNull(worth); Objects.requireNonNull(endsAt); Objects.requireNonNull(image); Objects.requireNonNull(detailsId);
            platforms = platforms == null ? "" : platforms;
            genres = List.copyOf(genres);
            if (extra == null) extra = Extra.NONE;
            if (page == null) page = Page.NONE;
        }

        public PublicFreebie(String id, String title, FreebieStore store, String platforms, Optional<String> worth, Optional<Instant> endsAt,
                             boolean endEstimated, Optional<URI> image, URI claim, boolean horror, Optional<String> detailsId, List<String> genres, Extra extra) {
            this(id, title, store, platforms, worth, endsAt, endEstimated, image, claim, horror, detailsId, genres, extra, Page.NONE);
        }

        public PublicFreebie(String id, String title, FreebieStore store, String platforms, Optional<String> worth, Optional<Instant> endsAt,
                             boolean endEstimated, Optional<URI> image, URI claim, boolean horror, Optional<String> detailsId, List<String> genres) {
            this(id, title, store, platforms, worth, endsAt, endEstimated, image, claim, horror, detailsId, genres, Extra.NONE, Page.NONE);
        }

        PublicFreebie with(Extra more) {
            return new PublicFreebie(id, title, store, platforms, worth, endsAt, endEstimated, image, claim, horror, detailsId, genres, more, page);
        }

        public PublicFreebie with(Page more) {
            return new PublicFreebie(id, title, store, platforms, worth, endsAt, endEstimated, image, claim, horror, detailsId, genres, extra, more);
        }

        public PublicFreebie withClaim(URI link) {
            return new PublicFreebie(id, title, store, platforms, worth, endsAt, endEstimated, image, link, horror, detailsId, genres, extra, page);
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

    /**
     * What contract v6 adds to a free game.
     *
     * @param publicId       its page ID; empty until the bot has given one
     * @param mature         {@code mature} or {@code adult} from the store's content descriptors; empty when none or not known
     * @param claimSponsored the claim link is an affiliate link ({@link StoreLinks})
     */
    record Page(Optional<String> publicId, Access access, Optional<String> mature, boolean claimSponsored,
                Optional<org.bunnys.bunnynexus.freebies.FreebieRepeat> repeat) {
        public static final Page NONE = new Page(Optional.empty(), Access.UNKNOWN, Optional.empty(), false);
        public Page { Objects.requireNonNull(publicId); Objects.requireNonNull(access); Objects.requireNonNull(mature); Objects.requireNonNull(repeat); }
        /** Not known to have been free before. */
        public Page(Optional<String> publicId, Access access, Optional<String> mature, boolean claimSponsored) {
            this(publicId, access, mature, claimSponsored, Optional.empty());
        }
    }

    /**
     * How a free game is had (contract v6). {@code kind}: {@code free}, {@code subscription}, {@code trial} or {@code unknown};
     * the website treats any other value as unknown. {@code service}: the subscription it needs.
     */
    record Access(String kind, Optional<Service> service, Optional<Instant> until) {
        public static final Access FREE = new Access("free", Optional.empty(), Optional.empty());
        public static final Access UNKNOWN = new Access("unknown", Optional.empty(), Optional.empty());
        public Access { Objects.requireNonNull(kind); Objects.requireNonNull(service); Objects.requireNonNull(until); }
    }

    record Service(String id, String name) {}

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
