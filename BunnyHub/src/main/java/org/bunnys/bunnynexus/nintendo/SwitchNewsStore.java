package org.bunnys.bunnynexus.nintendo;

import com.mongodb.client.MongoCollection;
import com.mongodb.client.MongoDatabase;
import com.mongodb.client.model.FindOneAndUpdateOptions;
import com.mongodb.client.model.Indexes;
import com.mongodb.client.model.ReturnDocument;
import com.mongodb.client.model.UpdateOptions;
import org.bson.Document;
import org.bson.conversions.Bson;

import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.*;

import static com.mongodb.client.model.Filters.*;
import static com.mongodb.client.model.Updates.*;

/**
 * Switch news items ({@code SwitchNewsItems}) and the owner's record per type ({@code SwitchNewsStats}). An item holds
 * Nintendo Life's guid and link, the type we matched, and our own fields: the game names we found, our proposed title
 * and label, the owner's final ones, dates and delivery. Never their headline or description.
 */
public final class SwitchNewsStore {
    public static final String ITEMS = "SwitchNewsItems", STATS = "SwitchNewsStats";
    /** Kept this long after it stops being offered, then deleted. */
    static final Duration KEEP = Duration.ofDays(30);
    /** Undos within this window that turn automatic posting off for the type. */
    static final Duration UNDO_WINDOW = Duration.ofDays(30);

    public enum State {
        /** Waiting for the owner. */
        REVIEW,
        /** Approved (or posted automatically): sent to servers and DMs. */
        APPROVED,
        REJECTED,
        /** Nobody decided before it stopped being offered. */
        EXPIRED,
        /** Posted automatically, then taken back. */
        UNDONE;
        String id() { return name().toLowerCase(Locale.ROOT); }
        static State of(String id) { return valueOf(id.toUpperCase(Locale.ROOT)); }
    }

    /**
     * One item. {@code title}/{@code label}: the owner's (or, for an automatic post, the proposed) text, empty until
     * decided. {@code delivered}: channel id to message id ("" while sending). {@code holdUntil}: an automatic post
     * waits until then so Undo can stop it before anything is sent.
     */
    public record Item(String id, String guid, URI link, SwitchNewsRules.Type type, List<String> games, String proposedTitle,
                       String proposedLabel, Optional<LocalDate> until, Instant published, Instant foundAt, Instant expiresAt, State state,
                       Optional<String> title, Optional<String> label, Optional<String> decidedBy, boolean changed, boolean auto,
                       Optional<Instant> holdUntil, Map<String, String> delivered, Map<String, Integer> failures) {
        public Item {
            games = List.copyOf(games);
            delivered = Map.copyOf(delivered);
            failures = Map.copyOf(failures);
        }

        /** Our text that is shown: the decided one, else the proposal. */
        public String shownTitle() { return title.orElse(proposedTitle); }
        public String shownLabel() { return label.orElse(proposedLabel); }

        public boolean live(Instant now) { return now.isBefore(expiresAt); }

        Document toDocument() {
            var d = new Document("_id", id).append("guid", guid).append("link", link.toString()).append("type", type.id).append("games", games)
                    .append("proposedTitle", proposedTitle).append("proposedLabel", proposedLabel)
                    .append("until", until.map(LocalDate::toString).orElse(null)).append("published", Date.from(published))
                    .append("foundAt", Date.from(foundAt)).append("expiresAt", Date.from(expiresAt)).append("state", state.id())
                    .append("changed", changed).append("auto", auto).append("delivered", new Document()).append("failures", new Document());
            title.ifPresent(t -> d.append("title", t));
            label.ifPresent(l -> d.append("label", l));
            decidedBy.ifPresent(b -> d.append("decidedBy", b));
            holdUntil.ifPresent(h -> d.append("holdUntil", Date.from(h)));
            return d;
        }

        static Optional<Item> read(Document d) {
            if (d == null) return Optional.empty();
            try {
                var type = SwitchNewsRules.Type.byId(d.getString("type")).orElseThrow();
                Map<String, String> delivered = new HashMap<>();
                var dd = d.get("delivered", Document.class);
                if (dd != null) dd.forEach((k, v) -> delivered.put(k, String.valueOf(v)));
                Map<String, Integer> failures = new HashMap<>();
                var ff = d.get("failures", Document.class);
                if (ff != null) ff.forEach((k, v) -> failures.put(k, ((Number) v).intValue()));
                return Optional.of(new Item(d.getString("_id"), d.getString("guid"), URI.create(d.getString("link")), type,
                        d.getList("games", String.class, List.of()), d.getString("proposedTitle"), d.getString("proposedLabel"),
                        Optional.ofNullable(d.getString("until")).map(LocalDate::parse), d.getDate("published").toInstant(),
                        d.getDate("foundAt").toInstant(), d.getDate("expiresAt").toInstant(), State.of(d.getString("state")),
                        Optional.ofNullable(d.getString("title")), Optional.ofNullable(d.getString("label")),
                        Optional.ofNullable(d.getString("decidedBy")), d.getBoolean("changed", false), d.getBoolean("auto", false),
                        Optional.ofNullable(d.getDate("holdUntil")).map(Date::toInstant), delivered, failures));
            } catch (RuntimeException unreadable) { return Optional.empty(); }
        }
    }

    /**
     * The owner's record for one type. {@code approvedUnchanged}: approved with our proposed title and label as they
     * were. {@code undos}: when automatic posts were taken back.
     */
    public record Stats(SwitchNewsRules.Type type, int approved, int approvedUnchanged, int rejected, int expired, boolean autoOn,
                        List<Instant> undos) {
        public Stats { undos = List.copyOf(undos); }
        public int decisions() { return approved + rejected; }
        public double unchangedRate() { return decisions() == 0 ? 0 : (double) approvedUnchanged / decisions(); }
        int recentUndos(Instant now) { return (int) undos.stream().filter(u -> u.isAfter(now.minus(UNDO_WINDOW))).count(); }

        static Stats read(SwitchNewsRules.Type type, Document d) {
            if (d == null) return new Stats(type, 0, 0, 0, 0, false, List.of());
            return new Stats(type, d.getInteger("approved", 0), d.getInteger("approvedUnchanged", 0), d.getInteger("rejected", 0),
                    d.getInteger("expired", 0), d.getBoolean("autoOn", false),
                    d.getList("undos", Date.class, List.of()).stream().map(Date::toInstant).toList());
        }
    }

    private final MongoCollection<Document> items, stats;

    public SwitchNewsStore(MongoDatabase db) {
        items = db.getCollection(ITEMS);
        stats = db.getCollection(STATS);
    }

    void installIndexes() {
        items.createIndex(Indexes.ascending("state", "foundAt"));
        items.createIndex(Indexes.ascending("expiresAt"));
    }

    /** A stable id from the guid: the same story is one item however often the feed lists it. */
    static String id(String guid) {
        try {
            byte[] hash = MessageDigest.getInstance("SHA-256").digest(guid.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(hash, 0, 8);
        } catch (NoSuchAlgorithmException impossible) { throw new IllegalStateException(impossible); }
    }

    /** Records the item unless it is known; true when this call added it. */
    boolean add(Item item) {
        return items.updateOne(eq("_id", item.id()), new Document("$setOnInsert", item.toDocument()), new UpdateOptions().upsert(true))
                .getUpsertedId() != null;
    }

    public Optional<Item> find(String id) { return Item.read(items.find(eq("_id", id)).first()); }

    List<Item> inState(State state) {
        List<Item> out = new ArrayList<>();
        for (Document d : items.find(eq("state", state.id())).sort(new Document("foundAt", 1)).limit(200)) Item.read(d).ifPresent(out::add);
        return out;
    }

    /** Approved and still offered, newest first: what the Console page lists. */
    public List<Item> current(Instant now) {
        List<Item> out = new ArrayList<>();
        for (Document d : items.find(and(eq("state", State.APPROVED.id()), gt("expiresAt", Date.from(now)), not(gt("holdUntil", Date.from(now)))))
                .sort(new Document("published", -1)).limit(20)) Item.read(d).ifPresent(out::add);
        return out;
    }

    /**
     * Moves the item from {@code from} to {@code to} with the given changes, once: the item as it is now when this call
     * made the change, empty when it was not in {@code from} (decided by someone else meanwhile).
     */
    Optional<Item> move(String id, State from, State to, Bson... changes) {
        List<Bson> all = new ArrayList<>(List.of(changes));
        all.add(set("state", to.id()));
        return Item.read(items.findOneAndUpdate(and(eq("_id", id), eq("state", from.id())), combine(all),
                new FindOneAndUpdateOptions().returnDocument(ReturnDocument.AFTER)));
    }

    /** Claims the channel for sending, once; true when this call claimed it. */
    boolean claim(String id, String channelId) {
        return items.updateOne(and(eq("_id", id), eq("state", State.APPROVED.id()), exists("delivered." + channelId, false)),
                set("delivered." + channelId, "")).getModifiedCount() == 1;
    }

    void sent(String id, String channelId, String messageId) { items.updateOne(eq("_id", id), set("delivered." + channelId, messageId)); }

    void failed(String id, String channelId) {
        items.updateOne(eq("_id", id), combine(unset("delivered." + channelId), inc("failures." + channelId, 1)));
    }

    /** Items waiting for the owner that stopped being offered: marked expired and returned. */
    List<Item> expire(Instant now) {
        List<Item> out = new ArrayList<>();
        for (Document d : items.find(and(eq("state", State.REVIEW.id()), lte("expiresAt", Date.from(now)))))
            Item.read(d).flatMap(i -> move(i.id(), State.REVIEW, State.EXPIRED)).ifPresent(out::add);
        return out;
    }

    long forget(Instant now) { return items.deleteMany(lt("expiresAt", Date.from(now.minus(KEEP)))).getDeletedCount(); }

    // ---- stats ------------------------------------------------------------------------------------------------------

    public Stats stats(SwitchNewsRules.Type type) { return Stats.read(type, stats.find(eq("_id", type.id)).first()); }

    void approved(SwitchNewsRules.Type type, boolean unchanged) {
        stats.updateOne(eq("_id", type.id), combine(inc("approved", 1), inc("approvedUnchanged", unchanged ? 1 : 0)), new UpdateOptions().upsert(true));
    }

    void rejected(SwitchNewsRules.Type type) { stats.updateOne(eq("_id", type.id), inc("rejected", 1), new UpdateOptions().upsert(true)); }

    void expired(SwitchNewsRules.Type type) { stats.updateOne(eq("_id", type.id), inc("expired", 1), new UpdateOptions().upsert(true)); }

    void auto(SwitchNewsRules.Type type, boolean on) { stats.updateOne(eq("_id", type.id), set("autoOn", on), new UpdateOptions().upsert(true)); }

    /** Records an undo; returns the type's record after it. */
    Stats undone(SwitchNewsRules.Type type, Instant now) {
        stats.updateOne(eq("_id", type.id), push("undos", Date.from(now)), new UpdateOptions().upsert(true));
        stats.updateOne(eq("_id", type.id), pull("undos", new Document("$lt", Date.from(now.minus(UNDO_WINDOW)))));
        return stats(type);
    }
}
