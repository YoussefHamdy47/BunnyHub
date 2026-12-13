package org.bunnys.bunnynexus.freebies;

import com.mongodb.ErrorCategory;
import com.mongodb.MongoWriteException;
import com.mongodb.client.MongoCollection;
import com.mongodb.client.MongoDatabase;
import com.mongodb.client.model.*;
import org.bson.Document;
import java.time.Duration;
import java.time.Instant;
import java.util.*;
import static com.mongodb.client.model.Filters.*;
import static com.mongodb.client.model.Updates.*;

/**
 * Users who asked for personal DM alerts ({@code FreebieDmSubscribers}): {@code _id} is the user ID, plus
 * {@code sections} (section codes), {@code state}, {@code slot}, timestamps, the daily counter and two random
 * values ({@code sub}, {@code rev}). Nothing else about the user is stored.
 *
 * <p>The subscriber cap is enforced by slots: a new subscriber takes the lowest free {@code slot} below the cap,
 * and a unique index on {@code slot} lets at most one document hold each, so concurrent subscribes can never
 * exceed the cap and nothing can drift. Lowering the cap later leaves existing subscribers alone. A new
 * subscription is {@code PENDING} (holding its slot) until the consent DM is accepted, then {@code ACTIVE}.
 */
public final class FreebieDmSubscribers {
    public static final String COLLECTION = "FreebieDmSubscribers";
    /** A consent DM that never got an answer (crash, timeout) frees its slot after this. */
    static final Duration PENDING_FOR = Duration.ofMinutes(10);

    enum Reserve { RESERVED, FULL, DISABLED, BUSY }

    private final MongoCollection<Document> rows;

    FreebieDmSubscribers(MongoDatabase db) { rows = db.getCollection(COLLECTION); }

    void installIndexes() {
        rows.createIndex(Indexes.ascending("slot"), new IndexOptions().name("dm_slot").unique(true));
        rows.createIndex(Indexes.ascending("state", "sections"), new IndexOptions().name("dm_sections"));
        rows.createIndex(Indexes.ascending("state", "pendingUntil"), new IndexOptions().name("dm_pending"));
    }

    /**
     * One person's row. {@code sub} is random and belongs to this one subscription; {@code rev} is random and new with
     * every change. Rows from before both have neither and go by their times.
     */
    record Row(String userId, boolean active, Set<FreebieSection> sections, String sub, String rev, Instant activatedAt, Instant updatedAt,
               Instant pendingUntil, String dayKey, Integer dayCount, Set<FreebieDmNews.Extra> extras) {
        Row(String userId, boolean active, Set<FreebieSection> sections, String sub, String rev, Instant activatedAt, Instant updatedAt,
            Instant pendingUntil, String dayKey, Integer dayCount) {
            this(userId, active, sections, sub, rev, activatedAt, updatedAt, pendingUntil, dayKey, dayCount, Set.of());
        }

        static Row of(Document d) {
            return new Row(d.getString("_id"), "ACTIVE".equals(d.getString("state")), FreebieDmSubscribers.sections(d), d.getString("sub"),
                    d.getString("rev"), at(d, "activatedAt"), at(d, "updatedAt"), at(d, "pendingUntil"), d.getString("dayKey"), d.getInteger("dayCount"),
                    FreebieDmNews.Extra.ids(d.getList("extras", String.class, List.of())));
        }

        private static Instant at(Document d, String field) { return d.getDate(field) == null ? null : d.getDate(field).toInstant(); }

        /** Which subscription this is: never the same after turning off and on again. */
        String identity() { return sub != null ? sub : "since:" + (activatedAt == null ? "" : activatedAt.toEpochMilli()); }

        /** What the person is looking at: changes with every change and is never the same again. */
        String version() {
            String all = String.join("|", identity(), String.valueOf(rev), String.valueOf(active), String.valueOf(updatedAt), codes(sections).toString())
                    + (extras.isEmpty() ? "" : "|" + FreebieDmNews.Extra.encode(extras));
            try {
                return HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256")
                        .digest(all.getBytes(java.nio.charset.StandardCharsets.UTF_8)), 0, 16);
            } catch (java.security.NoSuchAlgorithmException e) { throw new IllegalStateException(e); }
        }

        /** Today's count, as {@link #countToday} keeps it; nothing counted yet is 0. */
        OptionalInt sentToday(Instant now) {
            if (dayKey == null && dayCount == null) return OptionalInt.of(0);
            if (dayKey == null || dayCount == null) return OptionalInt.empty();
            return OptionalInt.of(dayKey.equals(FreebieDm.day(now)) ? dayCount : 0);
        }

        /** Whether a DM planned for subscription {@code planned} (before that was recorded: at {@code plannedAt}) is this one's. */
        boolean planned(String planned, Instant plannedAt) {
            if (planned != null) return planned.equals(identity());
            return activatedAt == null || plannedAt == null || !plannedAt.isBefore(activatedAt);
        }

        private org.bson.conversions.Bson same() {
            return and(eq("_id", userId), eq("state", active ? "ACTIVE" : "PENDING"), eq("sub", sub), eq("rev", rev),
                    eq("updatedAt", updatedAt == null ? null : Date.from(updatedAt)),
                    eq("activatedAt", activatedAt == null ? null : Date.from(activatedAt)));
        }
    }

    /** @param sub the new subscription's own id; null unless {@code RESERVED} */
    record Held(Reserve result, String sub) {}

    /** A subscriber and which subscription of theirs is meant. */
    record Follower(String userId, String sub) {}

    /** The person's subscription or unfinished setup; a setup past its time counts as none. */
    Optional<Row> find(String userId, Instant now) {
        return Optional.ofNullable(rows.find(and(eq("_id", userId), or(eq("state", "ACTIVE"), gt("pendingUntil", Date.from(now))))).first()).map(Row::of);
    }

    /** No slot below {@code cap} is free. */
    boolean full(int cap) { return rows.countDocuments(lt("slot", cap)) >= cap; }

    /** Replaces the sections of exactly the subscription {@code seen} is; false when it changed or is gone. */
    boolean edit(Row seen, Set<FreebieSection> sections, Instant now) { return edit(seen, sections, null, now); }

    /** Replaces the sections, and the extra alerts unless {@code extras} is null, of exactly the subscription {@code seen} is. */
    boolean edit(Row seen, Set<FreebieSection> sections, Set<FreebieDmNews.Extra> extras, Instant now) {
        var changes = new ArrayList<>(List.of(set("sections", codes(sections)), set("updatedAt", Date.from(now)), set("rev", FreebieDmGate.random())));
        if (extras != null) changes.add(set("extras", ids(extras)));
        return rows.updateOne(seen.same(), combine(changes)).getMatchedCount() == 1;
    }

    static List<String> ids(Set<FreebieDmNews.Extra> extras) {
        return Arrays.stream(FreebieDmNews.Extra.values()).filter(extras::contains).map(e -> e.id).toList();
    }

    /**
     * Someone not subscribed gets a slot held for the consent DM ({@code RESERVED}), unless every slot below
     * {@code cap} is taken ({@code FULL}). Never touches a subscription that is there ({@code BUSY}).
     */
    Held reserve(String userId, Set<FreebieSection> sections, int cap, Instant now) { return reserve(userId, sections, Set.of(), cap, now); }

    Held reserve(String userId, Set<FreebieSection> sections, Set<FreebieDmNews.Extra> extras, int cap, Instant now) {
        if (cap <= 0) return new Held(Reserve.DISABLED, null);
        // An abandoned consent attempt (crash, timeout) no longer holds its slot.
        rows.deleteOne(and(eq("_id", userId), eq("state", "PENDING"), lte("pendingUntil", Date.from(now))));
        for (int attempt = 0; attempt < 20; attempt++) {
            if (rows.countDocuments(eq("_id", userId)) > 0) return new Held(Reserve.BUSY, null);
            Set<Integer> taken = rows.distinct("slot", lt("slot", cap), Integer.class).into(new HashSet<>());
            if (taken.size() >= cap) return new Held(Reserve.FULL, null);
            int slot = 0;
            while (taken.contains(slot)) slot++;
            String sub = FreebieDmGate.random();
            try {
                rows.insertOne(new Document("_id", userId).append("schemaVersion", 1).append("state", "PENDING")
                        .append("slot", slot).append("sections", codes(sections)).append("extras", ids(extras)).append("sub", sub).append("rev", FreebieDmGate.random())
                        .append("createdAt", Date.from(now)).append("updatedAt", Date.from(now))
                        .append("pendingUntil", Date.from(now.plus(PENDING_FOR))));
                return new Held(Reserve.RESERVED, sub);
            } catch (MongoWriteException conflict) {
                if (ErrorCategory.fromErrorCode(conflict.getCode()) != ErrorCategory.DUPLICATE_KEY) throw conflict;
                // Either this user (another click) or someone else took that slot first; look again.
            }
        }
        return new Held(Reserve.FULL, null);
    }

    /** The consent DM was accepted: the subscription becomes real. */
    boolean activate(String userId, String sub, Instant now) {
        return rows.updateOne(and(eq("_id", userId), eq("state", "PENDING"), eq("sub", sub)),
                combine(set("state", "ACTIVE"), set("activatedAt", Date.from(now)), set("updatedAt", Date.from(now)),
                        set("rev", FreebieDmGate.random()), unset("pendingUntil"))).getModifiedCount() == 1;
    }

    /** The consent DM failed: free the slot again. */
    boolean release(String userId, String sub) {
        return rows.deleteOne(and(eq("_id", userId), eq("state", "PENDING"), eq("sub", sub))).getDeletedCount() == 1;
    }

    /** Consent attempts that never finished (crash between reserve and answer) free their slots. */
    long expirePending(Instant now) {
        return rows.deleteMany(and(eq("state", "PENDING"), lte("pendingUntil", Date.from(now)))).getDeletedCount();
    }

    /** Removes exactly this user's subscription. */
    public boolean unsubscribe(String userId) {
        return rows.deleteOne(eq("_id", userId)).getDeletedCount() == 1;
    }

    public Optional<Set<FreebieSection>> sections(String userId) {
        var d = rows.find(and(eq("_id", userId), eq("state", "ACTIVE"))).first();
        return d == null ? Optional.empty() : Optional.of(sections(d));
    }

    /** The subscription a DM was planned for, if it is still that one; not a later one of the same person. */
    Optional<Row> planned(FreebieDmJobs.Job job) {
        return Optional.ofNullable(rows.find(and(eq("_id", job.userId()), eq("state", "ACTIVE"))).first()).map(Row::of)
                .filter(row -> row.planned(job.sub(), job.createdAt()));
    }

    /** Discord will never deliver to this person: removes exactly this subscription. */
    boolean drop(Row row) {
        return rows.deleteOne(and(eq("_id", row.userId()), eq("sub", row.sub()),
                eq("activatedAt", row.activatedAt() == null ? null : Date.from(row.activatedAt())))).getDeletedCount() == 1;
    }

    /** Active subscribers following {@code section}. */
    List<Follower> following(FreebieSection section) {
        // A console is also followed through the old Console code, until the split has rewritten that row.
        var codes = section.console() ? List.of(String.valueOf(section.code()), String.valueOf(FreebieSection.LEGACY_CONSOLE)) : List.of(String.valueOf(section.code()));
        return rows.find(and(eq("state", "ACTIVE"), in("sections", codes)))
                .sort(Sorts.ascending("_id")).map(d -> { Row r = Row.of(d); return new Follower(r.userId(), r.identity()); }).into(new ArrayList<>());
    }

    /** Active subscribers who ticked the extra alert {@code extra}. */
    List<Follower> following(FreebieDmNews.Extra extra) {
        return rows.find(and(eq("state", "ACTIVE"), eq("extras", extra.id)))
                .sort(Sorts.ascending("_id")).map(d -> { Row r = Row.of(d); return new Follower(r.userId(), r.identity()); }).into(new ArrayList<>());
    }

    /** Those of {@code followers} whose same subscription is still there. */
    Set<Follower> active(Collection<Follower> followers) {
        Set<Follower> wanted = new HashSet<>(followers);
        return rows.find(and(in("_id", followers.stream().map(Follower::userId).toList()), eq("state", "ACTIVE")))
                .map(d -> { Row r = Row.of(d); return new Follower(r.userId(), r.identity()); }).into(new ArrayList<>())
                .stream().filter(wanted::contains).collect(java.util.stream.Collectors.toSet());
    }

    long active() { return rows.countDocuments(eq("state", "ACTIVE")); }

    /**
     * Counts one game DM against today's limit; false when the user already had {@link FreebieDm#DAILY_CAP} today
     * or is no longer subscribed. Two conditional updates on the subscriber document, never a read-then-write.
     */
    boolean countToday(String userId, Instant now) {
        String today = FreebieDm.day(now);
        if (rows.updateOne(and(eq("_id", userId), eq("state", "ACTIVE"), eq("dayKey", today), lt("dayCount", FreebieDm.DAILY_CAP)),
                combine(inc("dayCount", 1), inc("sentTotal", 1))).getModifiedCount() == 1) return true;
        return rows.updateOne(and(eq("_id", userId), eq("state", "ACTIVE"), ne("dayKey", today)),
                combine(set("dayKey", today), set("dayCount", 1), inc("sentTotal", 1))).getModifiedCount() == 1;
    }

    static Set<FreebieSection> sections(Document d) {
        Set<FreebieSection> sections = EnumSet.noneOf(FreebieSection.class);
        for (String code : d.getList("sections", String.class, List.of())) sections.addAll(FreebieSection.decode(code));
        return sections;
    }

    private static List<String> codes(Set<FreebieSection> sections) {
        return Arrays.stream(FreebieSection.values()).filter(sections::contains).map(s -> String.valueOf(s.code())).toList();
    }
}
