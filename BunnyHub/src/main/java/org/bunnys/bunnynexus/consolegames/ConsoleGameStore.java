package org.bunnys.bunnynexus.consolegames;

import com.mongodb.ErrorCategory;
import com.mongodb.MongoWriteException;
import com.mongodb.client.MongoCollection;
import com.mongodb.client.model.*;
import org.bson.Document;
import org.bson.conversions.Bson;
import org.bunnys.bunnynexus.details.DetailsStore;
import org.bunnys.bunnynexus.details.GameDetails;
import org.bunnys.bunnynexus.freebies.PublicIds;

import java.time.Duration;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.TimeUnit;

import static com.mongodb.client.model.Filters.*;
import static com.mongodb.client.model.Updates.*;

/**
 * Console game pages (contract v9), MongoDB collection {@code ConsoleGames}: {@code _id} = the index key
 * ({@code xbox:<id>}, {@code playstation:<id>}), an opaque {@code publicId} (unique), what the Console page lists
 * ({@code title}, {@code image}, {@code storeUrl}, {@code ways}), the store's details as JSON with {@code detailsAt},
 * and {@code goneAt} once the Console page stops listing it. A gone game keeps its last ways, so its page can say what
 * it is no longer in and since when, and is deleted {@link #KEEP_GONE} later ({@code expiresAt}, TTL).
 */
public final class ConsoleGameStore {
    public static final String COLLECTION = "ConsoleGames";
    static final Duration KEEP_GONE = Duration.ofDays(30), DETAILS_EVERY = Duration.ofDays(1), RETRY = Duration.ofHours(6);

    /** One stored game. {@code ways}: its current ways, or its last ones when gone. */
    public record Game(String key, ConsoleGameIndex.Platform platform, String productId, String publicId, String title, Optional<String> image,
                       Optional<String> storeUrl, List<ConsoleWay> ways, Optional<Instant> goneAt, Optional<GameDetails> details,
                       Optional<ConsoleGameDetails.Rating> rating, Optional<String> esrb) {
        public boolean gone() { return goneAt.isPresent(); }
    }

    private final MongoCollection<Document> c;

    public ConsoleGameStore(MongoCollection<Document> collection) { this.c = collection; }

    public void ensureIndexes() {
        c.createIndex(Indexes.ascending("publicId"), new IndexOptions().name("console_game_public_id").unique(true).partialFilterExpression(exists("publicId")));
        c.createIndex(Indexes.ascending("expiresAt"), new IndexOptions().name("ttl_expiresAt").expireAfter(0L, TimeUnit.SECONDS));
    }

    /**
     * Stores what the Console page lists now. A listed game is live again; a stored game of a {@code complete} platform
     * that is not listed is marked gone (once, keeping its last ways). A platform whose sources were not all read is
     * never marked gone. Every listed game gets a public ID. Returns the public IDs of the listed games by key.
     */
    public Map<String, String> sync(Map<String, ConsoleGameIndex.Entry> listed, Set<ConsoleGameIndex.Platform> complete, Instant now) {
        for (var e : listed.values()) {
            List<Bson> set = new ArrayList<>(List.of(set("platform", e.platform().id), set("productId", e.productId()), set("title", e.title()),
                    set("ways", e.ways().stream().map(ConsoleWay::write).toList()), set("seenAt", Date.from(now)), unset("goneAt"), unset("expiresAt")));
            set.add(e.image().isPresent() ? set("image", e.image().get()) : unset("image"));
            set.add(e.storeUrl().isPresent() ? set("storeUrl", e.storeUrl().get()) : unset("storeUrl"));
            set.add(setOnInsert("createdAt", Date.from(now)));
            c.updateOne(eq("_id", e.key()), combine(set), new UpdateOptions().upsert(true));
        }
        for (var platform : complete) {
            Bson missing = and(eq("platform", platform.id), exists("goneAt", false), nin("_id", new ArrayList<>(listed.keySet())));
            c.updateMany(missing, combine(set("goneAt", Date.from(now)), set("expiresAt", Date.from(now.plus(KEEP_GONE)))));
        }
        Map<String, String> ids = new LinkedHashMap<>();
        if (listed.isEmpty()) return ids;
        for (Document d : c.find(in("_id", new ArrayList<>(listed.keySet()))).projection(new Document("publicId", 1)))
            ids.put(d.getString("_id"), Optional.ofNullable(d.getString("publicId")).orElseGet(() -> assign(d.getString("_id"))));
        return ids;
    }

    private String assign(String key) {
        for (int attempt = 0; ; attempt++) {
            String id = PublicIds.candidate("console:" + key, attempt);
            try {
                if (c.updateOne(and(eq("_id", key), exists("publicId", false)), set("publicId", id)).getModifiedCount() == 1) return id;
                Document now = c.find(eq("_id", key)).first();
                if (now != null && now.getString("publicId") != null) return now.getString("publicId");
                throw new IllegalStateException("console game vanished while its page ID was set: " + key);
            } catch (MongoWriteException taken) {
                if (taken.getError().getCategory() != ErrorCategory.DUPLICATE_KEY || attempt >= 20) throw taken;
            }
        }
    }

    /** Listed games whose details are missing or a day old, oldest first, skipping ones that failed in the last {@link #RETRY}. */
    public List<String> due(Instant now, int limit) {
        Bson stale = or(exists("detailsAt", false), lt("detailsAt", Date.from(now.minus(DETAILS_EVERY))));
        Bson retry = or(exists("failedAt", false), lt("failedAt", Date.from(now.minus(RETRY))));
        List<String> out = new ArrayList<>();
        for (Document d : c.find(and(exists("goneAt", false), stale, retry)).sort(Sorts.ascending("detailsAt")).limit(limit).projection(new Document("_id", 1)))
            out.add(d.getString("_id"));
        return out;
    }

    public void saveDetails(String key, ConsoleGameDetails.Fetched f, Instant now) {
        List<Bson> set = new ArrayList<>(List.of(set("details", DetailsStore.toJson(f.details())), set("detailsAt", Date.from(now)), unset("failedAt")));
        set.add(f.rating().isPresent() ? set("rating", new Document("stars", f.rating().get().stars()).append("count", f.rating().get().count())) : unset("rating"));
        set.add(f.esrb().isPresent() ? set("esrb", f.esrb().get()) : unset("esrb"));
        c.updateOne(eq("_id", key), combine(set));
    }

    /** A failed read: the old details stay. */
    public void failed(String key, Instant now) { c.updateOne(eq("_id", key), set("failedAt", Date.from(now))); }

    public Optional<Game> byPublicId(String publicId) {
        if (!PublicIds.FORMAT.matcher(publicId).matches()) return Optional.empty();
        return Optional.ofNullable(c.find(eq("publicId", publicId)).first()).flatMap(ConsoleGameStore::game);
    }

    public Optional<Game> byKey(String key) { return Optional.ofNullable(c.find(eq("_id", key)).first()).flatMap(ConsoleGameStore::game); }

    static Optional<Game> game(Document d) {
        var platform = ConsoleGameIndex.Platform.byId(Objects.requireNonNullElse(d.getString("platform"), ""));
        if (platform.isEmpty() || d.getString("publicId") == null || d.getString("title") == null) return Optional.empty();
        List<ConsoleWay> ways = d.getList("ways", Document.class, List.of()).stream().map(ConsoleWay::read).flatMap(Optional::stream)
                .sorted(ConsoleWay.ORDER).toList();
        Optional<ConsoleGameDetails.Rating> rating = Optional.ofNullable(d.get("rating", Document.class))
                .filter(r -> r.get("stars") instanceof Number && r.get("count") instanceof Number)
                .map(r -> new ConsoleGameDetails.Rating(((Number) r.get("stars")).doubleValue(), ((Number) r.get("count")).longValue()));
        return Optional.of(new Game(d.getString("_id"), platform.get(), d.getString("productId"), d.getString("publicId"), d.getString("title"),
                Optional.ofNullable(d.getString("image")), Optional.ofNullable(d.getString("storeUrl")), ways,
                Optional.ofNullable(d.getDate("goneAt")).map(Date::toInstant), DetailsStore.fromJson(d.getString("details")), rating,
                Optional.ofNullable(d.getString("esrb"))));
    }
}
