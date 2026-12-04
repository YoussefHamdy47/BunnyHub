package org.bunnys.bunnynexus.freebies;

import org.bunnys.bunnynexus.ratings.GameRating;

import java.net.URI;
import java.time.Instant;
import java.util.List;
import java.util.Optional;

/**
 * One live, approved free game with the saved facts the Discord card shows (rating, regions, checkout, mobile versions),
 * for the Bot API's public list (docs/WEBSITE_DESIGN.md section 6.2). Read-only, from what is already stored; nothing is
 * fetched. Built by {@link FreebieSystem#livePublic}.
 *
 * @param postTitle   the title as the card shows it
 * @param description the excerpt the card shows, without Discord's escapes; empty when there is none
 * @param blocked     ISO codes the fresh evidence says can't claim it
 * @param only        ISO codes it is limited to, when known
 * @param checkout    Epic's checkout for this one game, when the card shows that button
 * @param mobile      owner-reviewed mobile versions that are live
 * @param postedAt    when the owner approved it, which is when it is posted; the discovery time when that isn't stored
 * @param publicId    its public page ID ({@link PublicIds}); empty until one is given
 * @param goneAt      when the source stopped listing it; empty while listed, and for offers that went before this was recorded
 * @param repeat      the earlier times this game was free, saved when it was approved
 */
public record PublicOffer(FreebieOffer offer, String postTitle, String description, Optional<GameRating> rating, List<String> blocked,
                          List<String> only, Optional<URI> checkout, List<Mobile> mobile, Instant postedAt,
                          Optional<String> publicId, Optional<Instant> goneAt, Optional<FreebieRepeat> repeat) {
    public record Mobile(FreebieStore store, String label, URI page, Instant endsAt, List<String> blocked, List<String> only) {
        public Mobile { blocked = List.copyOf(blocked); only = List.copyOf(only); }
    }

    public PublicOffer {
        blocked = List.copyOf(blocked); only = List.copyOf(only); mobile = List.copyOf(mobile);
        if (publicId == null) publicId = Optional.empty();
        if (goneAt == null) goneAt = Optional.empty();
        if (repeat == null) repeat = Optional.empty();
    }

    public PublicOffer(FreebieOffer offer, String postTitle, String description, Optional<GameRating> rating, List<String> blocked,
                       List<String> only, Optional<URI> checkout, List<Mobile> mobile, Instant postedAt) {
        this(offer, postTitle, description, rating, blocked, only, checkout, mobile, postedAt, Optional.empty(), Optional.empty(), Optional.empty());
    }

    public PublicOffer withPage(Optional<String> id, Optional<Instant> gone) {
        return new PublicOffer(offer, postTitle, description, rating, blocked, only, checkout, mobile, postedAt, id, gone, repeat);
    }

    static PublicOffer of(FreebieOffer o, FreebieFacts f, Optional<Instant> decidedAt, boolean checkout, Instant now) {
        var mobile = f.publicVariants(now).stream().map(v -> new Mobile(
                v.platform() == EgDataIntake.Platform.ANDROID ? FreebieStore.ANDROID : FreebieStore.IOS, v.label(), v.page(), v.endsAt(),
                FreebieRegions.blocked(v.regions(), now), FreebieRegions.only(v.regions(), now))).toList();
        // The same condition as the card's "Instant Checkout" button (FreebieAnnouncementCards.combined).
        Optional<URI> link = checkout && o.store() == FreebieStore.EPIC && !o.ended(now)
                ? f.epicOffer().flatMap(e -> EpicLinks.checkout(List.of(e))) : Optional.empty();
        String description = o.description() == null || o.description().isBlank() ? "" : FreebieComponentCards.cutAt(o.description(), 300);
        return new PublicOffer(o, o.title() == null ? "" : FreebieMessages.title(o.title()), description, f.rating(),
                FreebieRegions.blocked(f.regions(), now), FreebieRegions.only(f.regions(), now), link, mobile, decidedAt.orElse(o.discoveredAt()),
                Optional.empty(), Optional.empty(), f.repeat());
    }
}
