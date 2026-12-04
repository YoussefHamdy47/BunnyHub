package org.bunnys.bunnynexus.freebies;

import org.bson.Document;

import java.time.Instant;
import java.util.Date;
import java.util.Objects;
import java.util.Optional;

/**
 * A game that was free before: the latest earlier giveaway (its store, when it ended and its page). How many times is
 * not kept: the history only reaches back to the offers still stored when it began, so a count could be too low. Saved
 * on the offer when it is approved ({@code repeat}), so posts, DMs and the website read it without another query.
 *
 * @param store    the store of the latest one
 * @param endedAt  when the latest one ended, as planned; empty when it had no end date
 * @param publicId the latest one's public page, when it had one
 */
public record FreebieRepeat(FreebieStore store, Optional<Instant> endedAt, Optional<String> publicId) {
    public FreebieRepeat {
        Objects.requireNonNull(store); Objects.requireNonNull(endedAt); Objects.requireNonNull(publicId);
    }

    Document write() {
        return new Document("store", store.id()).append("endedAt", endedAt.map(Date::from).orElse(null))
                .append("publicId", publicId.orElse(null));
    }

    /** The saved repeat; empty when there is none or it can't be read (a store this version doesn't know). */
    static Optional<FreebieRepeat> read(Document offer) {
        Document r = offer == null ? null : offer.get("repeat", Document.class);
        if (r == null) return Optional.empty();
        try {
            var store = FreebieStore.byId(r.getString("store"));
            if (store.isEmpty()) return Optional.empty();
            return Optional.of(new FreebieRepeat(store.get(), Optional.ofNullable(r.getDate("endedAt")).map(Date::toInstant),
                    Optional.ofNullable(r.getString("publicId"))));
        } catch (RuntimeException unreadable) {
            return Optional.empty();
        }
    }
}
