package org.bunnys.bunnynexus.freebies;

import com.mongodb.client.MongoCollection;
import com.mongodb.client.MongoDatabase;
import com.mongodb.client.model.UpdateOptions;
import org.bson.Document;
import org.bunnys.handler.cards.Card;

import java.time.Instant;
import java.util.*;

import static com.mongodb.client.model.Filters.eq;

/**
 * Console news sent as personal DMs through the same queue as game DMs ({@link FreebieDmJobs}): the two extra alerts a
 * person ticks on their own ({@link Extra}), and Switch news the owner approved, which goes to everyone following
 * Switch. A news DM's job is {@code news:<key>|<userId>}, so each reaches a person at most once: the extras are keyed
 * by month (PS Plus) or by wave (Leaving Game Pass), so neither fires twice for the same month or wave.
 *
 * <p>Extras never count toward {@link FreebieDm#DAILY_CAP}; Switch news counts like any game.
 */
public final class FreebieDmNews {
    private FreebieDmNews() {}

    public static final String PREFIX = "news:", COLLECTION = "FreebieDmNews";

    /** The extra alerts: each its own choice, off unless ticked. {@code code}: one stable character, never reused. */
    public enum Extra {
        PS_PLUS_MONTHLY("psplus-monthly", 'y', FreebieSection.PLAYSTATION, "PS Plus monthly games",
                "Once a month, when the lineup is announced. Needs PS Plus."),
        GAME_PASS_LEAVING("gamepass-leaving", 'l', FreebieSection.XBOX, "Leaving Game Pass soon",
                "Once per wave of games leaving, with dates.");

        public final String id, label, note;
        public final char code;
        public final FreebieSection section;

        Extra(String id, char code, FreebieSection section, String label, String note) {
            this.id = id; this.code = code; this.section = section; this.label = label; this.note = note;
        }

        public static Optional<Extra> byId(String id) { return Arrays.stream(values()).filter(e -> e.id.equals(id)).findFirst(); }
        public static Optional<Extra> byCode(char code) { return Arrays.stream(values()).filter(e -> e.code == code).findFirst(); }

        public static String encode(Set<Extra> extras) {
            var out = new StringBuilder();
            for (Extra e : values()) if (extras.contains(e)) out.append(e.code);
            return out.toString();
        }

        public static Set<Extra> decode(String codes) {
            Set<Extra> out = EnumSet.noneOf(Extra.class);
            if (codes != null) for (char c : codes.toCharArray()) byCode(c).ifPresent(out::add);
            return out;
        }

        public static Set<Extra> ids(Collection<String> ids) {
            Set<Extra> out = EnumSet.noneOf(Extra.class);
            for (String id : ids) byId(id).ifPresent(out::add);
            return out;
        }
    }

    /**
     * One news DM: who it is for ({@code extra}, else everyone following {@code section}), whether it counts toward the
     * daily limit, until when it may still be sent, and where its content is ({@code kind}, {@code ref}).
     */
    public record News(String id, Optional<Extra> extra, FreebieSection section, boolean counted, Instant until, String kind, String ref) {
        Document toDocument(Instant now) {
            return new Document("_id", id).append("extra", extra.map(e -> e.id).orElse(null)).append("section", String.valueOf(section.code()))
                    .append("counted", counted).append("until", Date.from(until)).append("kind", kind).append("ref", ref)
                    .append("createdAt", Date.from(now));
        }

        static Optional<News> read(Document d) {
            if (d == null || d.getDate("until") == null) return Optional.empty();
            var section = FreebieSection.byCode(d.getString("section"));
            if (section.isEmpty()) return Optional.empty();
            return Optional.of(new News(d.getString("_id"), Optional.ofNullable(d.getString("extra")).flatMap(Extra::byId), section.get(),
                    d.getBoolean("counted", true), d.getDate("until").toInstant(), d.getString("kind"), d.getString("ref")));
        }

        /** Still worth sending. */
        boolean live(Instant now) { return now.isBefore(until); }
    }

    /** Builds a news DM's card (no role, no buttons of its own) from where its content is kept; empty when gone. */
    public interface Content { Optional<Card> card(String kind, String ref); }

    private static volatile Content content = (kind, ref) -> Optional.empty();

    /** Registered by the console and Switch news systems at start. */
    public static void register(Content source) { content = Objects.requireNonNull(source); }

    static Optional<Card> card(News news) { return content.card(news.kind(), news.ref()); }

    static boolean isNews(String offerId) { return offerId != null && offerId.startsWith(PREFIX); }

    /** The month's PS Plus key (one DM a month) or the wave's key (one DM a wave). */
    public static String extraId(Extra extra, String key) { return PREFIX + "extra:" + extra.id + ":" + key; }

    public static String switchId(String itemId) { return PREFIX + "switch:" + itemId; }

    /** The news DMs' own data: what each one is and until when. */
    static final class Store {
        private final MongoCollection<Document> rows;
        Store(MongoDatabase db) { rows = db.getCollection(COLLECTION); }

        /** Records it once; a second call with the same id changes nothing. */
        void create(News news, Instant now) {
            rows.updateOne(eq("_id", news.id()), new Document("$setOnInsert", news.toDocument(now)), new UpdateOptions().upsert(true));
        }

        Optional<News> find(String id) { return News.read(rows.find(eq("_id", id)).first()); }

        long forget(Instant before) {
            return rows.deleteMany(com.mongodb.client.model.Filters.lt("until", Date.from(before))).getDeletedCount();
        }
    }

    /**
     * Queues {@code news} for everyone it is for; returns how many DMs were new. Safe to call again: nothing is queued
     * twice for one person. Empty when DMs aren't running.
     */
    public static OptionalInt plan(News news, Instant now) {
        var system = FreebieSystem.current();
        if (system.isEmpty()) return OptionalInt.empty();
        return OptionalInt.of(system.get().planNews(news, now));
    }
}
