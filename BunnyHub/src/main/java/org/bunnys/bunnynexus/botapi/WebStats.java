package org.bunnys.bunnynexus.botapi;

import com.mongodb.client.MongoCollection;
import com.mongodb.client.model.IndexOptions;
import com.mongodb.client.model.Indexes;
import com.mongodb.client.model.UpdateOneModel;
import com.mongodb.client.model.UpdateOptions;
import com.mongodb.client.model.Updates;
import org.bson.Document;
import org.bson.conversions.Bson;

import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.util.*;
import java.util.concurrent.TimeUnit;
import java.util.regex.Pattern;

/**
 * The marketing signal (sections 6.4 and 14): page views per hour and route, which {@code ref} brought people, and
 * {@code /go/*} clicks. Aggregate counts only: no IP, no user, nothing per person. The website reports its counts in
 * batches ({@code POST /internal/v1/stats}, added with the website in phase 2); they are summed here in memory and
 * added to MongoDB with {@code $inc}, so a restart loses at most one interval.
 *
 * <p>Document: {@code _id = "2026-11-30T12|/free-games"}, {@code views}, {@code refs: {discord: n, topgg: n}},
 * {@code clicks}, and {@code at} (the hour) for the 400-day TTL.
 */
final class WebStats {
    static final String COLLECTION = "WebStats";
    static final Duration RETENTION = Duration.ofDays(400);
    /** How often counts are written. The doc fixes hourly granularity, not the write interval. */
    static final Duration FLUSH_EVERY = Duration.ofMinutes(10);
    /** The {@code ref} values counted; anything else is ignored so the keys stay bounded. */
    static final Set<String> REFS = Set.of("discord", "topgg");
    /** A hard cap on distinct keys between flushes. */
    static final int MAX_KEYS = 1_000;
    /** A site path as the website reports it: our own routes, lower case. */
    /** The oldest hour a report may count for: the website reports every minute, so anything older is a stale retry. */
    static final Duration MAX_AGE = Duration.ofHours(2);
    /** Audit finding 10: one row's count is capped here (a page sees far fewer per hour from one website instance). */
    static final long MAX_COUNT = 10_000;

    /** {@code n} capped to 0..{@link #MAX_COUNT}. */
    static long capped(Long n) { return n == null ? 0 : Math.max(0, Math.min(MAX_COUNT, n)); }

    /** Adds without overflowing. */
    static long plus(long a, long b) { long r = a + b; return ((a ^ r) & (b ^ r)) < 0 ? Long.MAX_VALUE : r; }
    static final Pattern PATH = Pattern.compile("/[a-z0-9/_:.-]{0,100}");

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

    private final Map<String, Counter> counters = new HashMap<>();

    /**
     * Adds counts for one path in the hour holding {@code at}. Returns false (and adds nothing) for a path that is not
     * one of ours or negative counts; unknown {@code ref} names are ignored.
     */
    boolean add(Instant at, String path, long views, Map<String, Long> refs, long clicks) {
        if (path == null || !PATH.matcher(path).matches() || views < 0 || clicks < 0) return false;
        synchronized (counters) {
            Instant hour = at.truncatedTo(ChronoUnit.HOURS);
            String id = HOUR.format(hour) + "|" + path;
            Counter c = counters.get(id);
            if (c == null) {
                if (counters.size() >= MAX_KEYS) return false;
                counters.put(id, c = new Counter(hour));
            }
            Counter counter = c;
            counter.views = plus(counter.views, capped(views));
            counter.clicks = plus(counter.clicks, capped(clicks));
            refs.forEach((ref, n) -> {
                String name = ref == null ? "" : ref.toLowerCase(Locale.ROOT);
                if (REFS.contains(name) && n != null && n > 0) counter.refs.merge(name, capped(n), WebStats::plus);
            });
            return true;
        }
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
                    c.views = plus(c.views, r.views());
                    c.clicks = plus(c.clicks, r.clicks());
                    r.refs().forEach((k, v) -> c.refs.merge(k, v, WebStats::plus));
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
