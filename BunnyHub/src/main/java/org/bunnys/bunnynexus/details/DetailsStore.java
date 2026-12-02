package org.bunnys.bunnynexus.details;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.mongodb.client.MongoCollection;
import com.mongodb.client.model.Filters;
import com.mongodb.client.model.IndexOptions;
import com.mongodb.client.model.Indexes;
import com.mongodb.client.model.UpdateOptions;
import com.mongodb.client.model.Updates;
import org.bson.Document;

import java.time.Duration;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;

/**
 * Where game details live (section 6.6): MongoDB collection {@code GameDetails}, {@code _id} = the details ID, the
 * details as JSON, {@code fetchedAt}, {@code failedAt}, and {@code neededAt} with a 30-day TTL. The same collection keeps
 * the outcome of each exact-match lookup for a non-Steam game ({@code _id = "match:<game key>"}), so a game that is not
 * on Steam is asked about once a week, not on every refresh.
 */
public interface DetailsStore {
    /** @param details empty when only a failure was ever recorded */
    record Entry(Optional<GameDetails> details, Optional<Instant> fetchedAt, Optional<Instant> failedAt) {}
    /** @param appId empty when Steam has no exact match */
    record Match(OptionalLong appId, Instant checkedAt) {}

    Map<String, Entry> load(Collection<String> ids);
    Optional<GameDetails> find(String id);
    void save(GameDetails details, Instant now);
    /** Records a failed fetch; old details stay. */
    void failed(String id, Instant now);
    /** Marks these still live, which restarts their 30 days. */
    void touch(Collection<String> ids, Instant now);
    Map<String, Match> matches(Collection<String> gameKeys);
    void saveMatch(String gameKey, OptionalLong appId, Instant now);

    String COLLECTION = "GameDetails";
    Duration KEEP = Duration.ofDays(30);

    // ------------------------------------------------------------------ JSON for the stored details

    ObjectMapper JSON = new ObjectMapper().disable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES);

    /** {@link GameDetails} with the time as text, which needs no extra Jackson module. */
    record Stored(String id, String title, String source, String updatedAt, String shortDescription, List<String> about, List<String> genres,
                  List<String> tags, List<String> developers, List<String> publishers, String releaseDate, String releaseText,
                  List<String> platforms, List<GameDetails.Screenshot> screenshots, GameDetails.Trailer trailer, GameDetails.Reviews reviews,
                  GameDetails.Mature mature, GameDetails.Languages languages, String controller, GameDetails.Links links, List<String> art) {}

    static String toJson(GameDetails d) {
        try {
            return JSON.writeValueAsString(new Stored(d.id(), d.title(), d.source(), d.updatedAt().toString(), d.shortDescription(), d.about(),
                    d.genres(), d.tags(), d.developers(), d.publishers(), d.releaseDate(), d.releaseText(), d.platforms(), d.screenshots(),
                    d.trailer(), d.reviews(), d.mature(), d.languages(), d.controller(), d.links(), d.art()));
        } catch (JsonProcessingException e) {
            throw new IllegalStateException(e);
        }
    }

    static Optional<GameDetails> fromJson(String json) {
        if (json == null) return Optional.empty();
        try {
            Stored s = JSON.readValue(json, Stored.class);
            return Optional.of(new GameDetails(s.id(), s.title(), s.source(), Instant.parse(s.updatedAt()), s.shortDescription(), s.about(),
                    s.genres(), s.tags(), s.developers(), s.publishers(), s.releaseDate(), s.releaseText(), s.platforms(), s.screenshots(),
                    s.trailer(), s.reviews(), s.mature(), s.languages(), s.controller(), s.links(), s.art()));
        } catch (JsonProcessingException | RuntimeException unreadable) {
            return Optional.empty();
        }
    }

    // ------------------------------------------------------------------ MongoDB

    static DetailsStore mongo(MongoCollection<Document> collection) { return new Mongo(collection); }

    final class Mongo implements DetailsStore {
        private final MongoCollection<Document> c;

        Mongo(MongoCollection<Document> collection) { this.c = collection; }

        public void ensureIndexes() {
            c.createIndex(Indexes.ascending("neededAt"), new IndexOptions().name("ttl_neededAt").expireAfter(KEEP.toSeconds(), TimeUnit.SECONDS));
        }

        @Override public Map<String, Entry> load(Collection<String> ids) {
            Map<String, Entry> out = new HashMap<>();
            if (ids.isEmpty()) return out;
            for (Document d : c.find(Filters.in("_id", new ArrayList<>(ids))))
                out.put(d.getString("_id"), new Entry(fromJson(d.getString("json")), beforeArt(d.getString("json")) ? Optional.of(Instant.EPOCH) : time(d, "fetchedAt"),
                        time(d, "failedAt")));
            return out;
        }

        @Override public Optional<GameDetails> find(String id) {
            Document d = c.find(Filters.eq("_id", id)).first();
            return d == null ? Optional.empty() : fromJson(d.getString("json"));
        }

        @Override public void save(GameDetails details, Instant now) {
            c.updateOne(Filters.eq("_id", details.id()), Updates.combine(Updates.set("json", toJson(details)), Updates.set("fetchedAt", Date.from(now)),
                    Updates.set("neededAt", Date.from(now)), Updates.unset("failedAt")), new UpdateOptions().upsert(true));
        }

        @Override public void failed(String id, Instant now) {
            c.updateOne(Filters.eq("_id", id), Updates.combine(Updates.set("failedAt", Date.from(now)), Updates.set("neededAt", Date.from(now))),
                    new UpdateOptions().upsert(true));
        }

        @Override public void touch(Collection<String> ids, Instant now) {
            if (!ids.isEmpty()) c.updateMany(Filters.in("_id", new ArrayList<>(ids)), Updates.set("neededAt", Date.from(now)));
        }

        @Override public Map<String, Match> matches(Collection<String> gameKeys) {
            Map<String, Match> out = new HashMap<>();
            if (gameKeys.isEmpty()) return out;
            List<String> ids = gameKeys.stream().map(k -> "match:" + k).toList();
            for (Document d : c.find(Filters.in("_id", ids))) {
                Optional<Instant> checked = time(d, "checkedAt");
                if (checked.isEmpty()) continue;
                OptionalLong app = d.get("steamAppId") instanceof Number n ? OptionalLong.of(n.longValue()) : OptionalLong.empty();
                out.put(d.getString("_id").substring(6), new Match(app, checked.get()));
            }
            return out;
        }

        @Override public void saveMatch(String gameKey, OptionalLong appId, Instant now) {
            var set = new ArrayList<>(List.of(Updates.set("checkedAt", Date.from(now)), Updates.set("neededAt", Date.from(now))));
            set.add(appId.isPresent() ? Updates.set("steamAppId", appId.getAsLong()) : Updates.unset("steamAppId"));
            c.updateOne(Filters.eq("_id", "match:" + gameKey), Updates.combine(set), new UpdateOptions().upsert(true));
        }

        /** Saved before details had art (contract v2): kept, but counted as stale so the next refresh adds it. */
        static boolean beforeArt(String json) { return json != null && !json.contains("\"art\":"); }

        private static Optional<Instant> time(Document d, String key) {
            return d.get(key) instanceof Date date ? Optional.of(date.toInstant()) : Optional.empty();
        }
    }

    // ------------------------------------------------------------------ memory (tests)

    final class Memory implements DetailsStore {
        final Map<String, Entry> entries = new ConcurrentHashMap<>();
        final Map<String, Match> matches = new ConcurrentHashMap<>();
        final Map<String, Instant> needed = new ConcurrentHashMap<>();

        @Override public Map<String, Entry> load(Collection<String> ids) {
            Map<String, Entry> out = new HashMap<>();
            for (String id : ids) if (entries.containsKey(id)) out.put(id, entries.get(id));
            return out;
        }
        @Override public Optional<GameDetails> find(String id) { return Optional.ofNullable(entries.get(id)).flatMap(Entry::details); }
        @Override public void save(GameDetails d, Instant now) { entries.put(d.id(), new Entry(Optional.of(d), Optional.of(now), Optional.empty())); needed.put(d.id(), now); }
        @Override public void failed(String id, Instant now) {
            Entry old = entries.get(id);
            entries.put(id, new Entry(old == null ? Optional.empty() : old.details(), old == null ? Optional.empty() : old.fetchedAt(), Optional.of(now)));
        }
        @Override public void touch(Collection<String> ids, Instant now) { ids.forEach(id -> needed.put(id, now)); }
        @Override public Map<String, Match> matches(Collection<String> keys) {
            Map<String, Match> out = new HashMap<>();
            for (String k : keys) if (matches.containsKey(k)) out.put(k, matches.get(k));
            return out;
        }
        @Override public void saveMatch(String key, OptionalLong appId, Instant now) { matches.put(key, new Match(appId, now)); }
    }
}
