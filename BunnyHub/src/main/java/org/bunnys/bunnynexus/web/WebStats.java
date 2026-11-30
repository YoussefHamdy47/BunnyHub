package org.bunnys.bunnynexus.web;

import com.mongodb.client.MongoCollection;
import com.mongodb.client.model.IndexOptions;
import com.mongodb.client.model.Indexes;
import com.mongodb.client.model.UpdateOneModel;
import com.mongodb.client.model.UpdateOptions;
import com.mongodb.client.model.Updates;
import org.bson.Document;
import org.bson.conversions.Bson;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.util.*;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;

/**
 * The marketing signal (sections 6.2 and 11): page views per hour and route, which {@code ref} brought people
 * ({@code ?ref=discord}), and {@code /go/*} clicks per store. Aggregate counts only: no IP, no user, nothing per
 * person. Counted in memory and added to MongoDB ({@code WebStats}) every few minutes with {@code $inc}, so a restart
 * loses at most one interval.
 *
 * <p>Document: {@code _id = "2026-11-28T12|/free-games"}, {@code views}, {@code refs: {discord: n, topgg: n}},
 * {@code clicks}, and {@code at} (the hour) for the 400-day TTL.
 */
final class WebStats implements Consumer<Pipeline.Outcome>, Pages.Clicks {
    static final String COLLECTION = "WebStats";
    static final Duration RETENTION = Duration.ofDays(400);
    /** How often counts are written. The doc fixes hourly granularity, not the write interval. */
    static final Duration FLUSH_EVERY = Duration.ofMinutes(10);
    /** The {@code ref} values counted; anything else is ignored so the keys stay bounded. */
    static final Set<String> REFS = Set.of("discord", "topgg");
    /** Pages whose views count (HTML pages, not redirects, assets, health or robots). */
    static final Set<String> VIEW_ROUTES = Set.of("/", "/free-games", "/free-games/{freeStore}", "/deals", "/deals/{dealStore}",
            "/commands", "/privacy", "/terms");
    /** A hard cap on distinct keys between flushes (routes × stores × hours is far below it). */
    static final int MAX_KEYS = 1_000;

    private static final DateTimeFormatter HOUR = DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH").withZone(ZoneOffset.UTC);

    /** One document's increments. */
    record Row(String id, Instant hour, long views, Map<String, Long> refs, long clicks) {}

    interface Sink { void write(List<Row> rows); }

    private static final class Counter {
        final Instant hour;
        long views, clicks;
        final Map<String, Long> refs = new TreeMap<>();
        Counter(Instant hour) { this.hour = hour; }
    }

    private final Clock clock;
    private final Map<String, Counter> counters = new HashMap<>();

    WebStats(Clock clock) { this.clock = clock; }

    @Override public void accept(Pipeline.Outcome o) {
        if (o.route() == null || !VIEW_ROUTES.contains(o.route()) || (o.status() != 200 && o.status() != 304)) return;
        String ref = Optional.ofNullable(o.query().get("ref")).filter(v -> !v.isEmpty()).map(List::getFirst)
                .map(v -> v.toLowerCase(Locale.ROOT)).filter(REFS::contains).orElse(null);
        synchronized (counters) {
            Counter c = counter(o.path());
            if (c == null) return;
            c.views++;
            if (ref != null) c.refs.merge(ref, 1L, Long::sum);
        }
    }

    @Override public void click(String kind, String store) {
        synchronized (counters) {
            Counter c = counter("/go/" + kind + "/" + store);
            if (c != null) c.clicks++;
        }
    }

    private Counter counter(String path) {
        Instant hour = clock.instant().truncatedTo(ChronoUnit.HOURS);
        String id = HOUR.format(hour) + "|" + path;
        Counter c = counters.get(id);
        if (c == null && counters.size() < MAX_KEYS) counters.put(id, c = new Counter(hour));
        return c;
    }

    /** Everything counted since the last drain. */
    List<Row> drain() {
        List<Row> rows = new ArrayList<>();
        synchronized (counters) {
            counters.forEach((id, c) -> rows.add(new Row(id, c.hour, c.views, Map.copyOf(c.refs), c.clicks)));
            counters.clear();
        }
        rows.sort(Comparator.comparing(Row::id));
        return rows;
    }

    /** Writes the counts; on failure they are added back, so the next flush retries them. */
    void flush(Sink sink) {
        List<Row> rows = drain();
        if (rows.isEmpty()) return;
        try {
            sink.write(rows);
        } catch (RuntimeException failure) {
            synchronized (counters) {
                for (Row r : rows) {
                    Counter existing = counters.get(r.id());
                    if (existing == null && counters.size() < MAX_KEYS) counters.put(r.id(), existing = new Counter(r.hour()));
                    if (existing == null) continue;
                    Counter c = existing;
                    c.views += r.views();
                    c.clicks += r.clicks();
                    r.refs().forEach((k, v) -> c.refs.merge(k, v, Long::sum));
                }
            }
            throw failure;
        }
    }

    /** MongoDB: one upsert per row with {@code $inc}; the TTL index on {@code at} removes rows after 400 days. */
    static Sink mongo(MongoCollection<Document> collection) {
        return rows -> {
            List<UpdateOneModel<Document>> writes = new ArrayList<>();
            for (Row r : rows) {
                List<Bson> updates = new ArrayList<>();
                if (r.views() > 0) updates.add(Updates.inc("views", r.views()));
                if (r.clicks() > 0) updates.add(Updates.inc("clicks", r.clicks()));
                r.refs().forEach((ref, n) -> updates.add(Updates.inc("refs." + ref, n)));
                updates.add(Updates.setOnInsert("at", Date.from(r.hour())));
                writes.add(new UpdateOneModel<>(new Document("_id", r.id()), Updates.combine(updates), new UpdateOptions().upsert(true)));
            }
            collection.bulkWrite(writes);
        };
    }

    static void ensureIndexes(MongoCollection<Document> collection) {
        collection.createIndex(Indexes.ascending("at"), new IndexOptions().name("ttl_at").expireAfter(RETENTION.toSeconds(), TimeUnit.SECONDS));
    }
}
