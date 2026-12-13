package org.bunnys.bunnynexus.freebies;

import com.mongodb.client.MongoCollection;
import com.mongodb.client.MongoDatabase;
import com.mongodb.client.model.Aggregates;
import com.mongodb.client.model.IndexOptions;
import com.mongodb.client.model.Indexes;
import com.mongodb.client.model.Projections;
import com.mongodb.client.model.ReplaceOptions;
import com.mongodb.client.model.Sorts;
import org.bson.Document;
import org.bson.conversions.Bson;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Optional;

import static com.mongodb.client.model.Filters.*;

/**
 * Which games were free before. Offers are removed after the retention window (90 days by default), but stores often
 * give the same game again a year or more later, so every approved giveaway also leaves one small history row here,
 * kept for good: its game (the normalized title, editions apart), store, window and page. Nothing personal.
 */
final class FreebieRepeats {
    static final String HISTORY = "FreebieHistory";
    /** A later giveaway that starts within this of an earlier one's end is a repeat; one that overlaps it is not. */
    static final Duration BACK_TO_BACK = Duration.ofHours(12);
    private final MongoCollection<Document> history, offers;

    FreebieRepeats(MongoDatabase db) {
        history = db.getCollection(HISTORY);
        offers = db.getCollection(FreebieRepository.OFFERS);
    }

    void installIndexes() {
        history.createIndex(Indexes.ascending("game", "endsAt"), new IndexOptions().name("history_game"));
    }

    /** The game a title names: the same for "Celeste" on Epic and "CELESTE" on Steam, never for another edition. */
    static String game(String title) { return FreebieIdentity.normalized(title); }

    /** Records an approved offer (idempotent: the latest window wins). Console news and untitled offers are skipped. */
    void record(Document offer) {
        if (offer == null) return;
        String title = offer.getString("title");
        var store = FreebieStore.byId(offer.getString("store"));
        if (title == null || game(title).isEmpty() || store.isEmpty() || store.get().news()) return;
        Document row = new Document("_id", offer.getString("_id")).append("game", game(title)).append("title", title)
                .append("store", store.get().id()).append("startsAt", FreebieIdentity.start(offer).map(Date::from).orElse(null))
                .append("endsAt", offer.getDate("endsAt")).append("publicId", offer.getString("publicId"))
                .append("approvedAt", offer.getDate("decidedAt"));
        history.replaceOne(eq("_id", row.getString("_id")), row, new ReplaceOptions().upsert(true));
    }

    /**
     * The latest earlier giveaway of this offer's game that ended before it began (or up to {@link #BACK_TO_BACK}
     * after), in any store; empty when there was none. {@code start}: when this one began, else when it was found.
     */
    Optional<FreebieRepeat> earlier(String offerId, String title, Instant start) {
        if (title == null || game(title).isEmpty()) return Optional.empty();
        Bson filter = and(eq("game", game(title)), ne("_id", offerId), ne("endsAt", null), lte("endsAt", Date.from(start.plus(BACK_TO_BACK))),
                or(eq("startsAt", null), lt("startsAt", Date.from(start))));
        Document last = history.find(filter).sort(Sorts.descending("endsAt")).first();
        if (last == null) return Optional.empty();
        var store = FreebieStore.byId(last.getString("store"));
        if (store.isEmpty()) return Optional.empty();
        return Optional.of(new FreebieRepeat(store.get(), Optional.ofNullable(last.getDate("endsAt")).map(Date::toInstant),
                Optional.ofNullable(last.getString("publicId"))));
    }

    /** The repeat to save on an offer that is being approved, from its stored title and window. */
    Optional<FreebieRepeat> forOffer(String offerId) {
        Document d = offers.find(eq("_id", offerId)).projection(Projections.include("title", "startsAt", "official", "discoveredAt")).first();
        if (d == null) return Optional.empty();
        Instant start = FreebieIdentity.start(d).or(() -> Optional.ofNullable(d.getDate("discoveredAt")).map(Date::toInstant)).orElse(Instant.now());
        return earlier(offerId, d.getString("title"), start);
    }

    /**
     * Fills the history from offers approved before it existed (they stay until retention removes them); run once at
     * start, safe to repeat. Only offers the history doesn't have yet are read (the database matches them by id), at most
     * {@code limit} per start, so a start never re-reads what it already remembered. Returns how many offers were read.
     */
    int backfill(int limit) {
        var news = java.util.Arrays.stream(FreebieStore.values()).filter(FreebieStore::news).map(FreebieStore::id).toList();
        int read = 0;
        for (Document d : offers.aggregate(List.of(
                Aggregates.match(and(in("state", "APPROVED", "COMPLETED"), exists("decidedBy"), ne("decidedBy", null), nin("store", news), ne("title", null))),
                Aggregates.lookup(HISTORY, "_id", "_id", "known"),
                Aggregates.match(size("known", 0)),
                Aggregates.limit(limit),
                Aggregates.project(Projections.include("_id", "title", "store", "startsAt", "official", "endsAt", "publicId", "decidedAt"))))) {
            read++;
            // Untitled offers are never recorded; they are read again next start, at most a batch, which is harmless.
            record(d);
        }
        return read;
    }
}
