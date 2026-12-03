package org.bunnys.bunnynexus.accounts;

import com.mongodb.ErrorCategory;
import com.mongodb.MongoWriteException;
import com.mongodb.client.MongoCollection;
import com.mongodb.client.MongoDatabase;
import com.mongodb.client.model.Filters;
import com.mongodb.client.model.UpdateOptions;
import com.mongodb.client.model.Updates;
import org.bson.Document;
import org.bson.conversions.Bson;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.*;
import java.util.regex.Pattern;

import static com.mongodb.client.model.Filters.*;

/**
 * Everything stored about one server, and removing it when the bot is no longer in it: at once when Discord says so, or
 * by {@link #sweep} for a removal that happened while the bot was offline (docs/WEBSITE_DESIGN.md section 12.2).
 */
public final class ServerData {
    /**
     * Servers the last sweeps didn't find: {@code _id} the server, {@code days} in a row, {@code day} the last of them,
     * {@code app} the bot that looked. One more document, {@link #OWNER}, holds the application these records belong to.
     */
    static final String MISSING = "MissingServers";
    static final String OWNER = "application";
    static final int DAYS = 7, PER_RUN = 10;
    /** The brake: more than this many missing, and more than this share of what is known, is an outage or the wrong bot. */
    static final int BRAKE_COUNT = 3, BRAKE_PERCENT = 20;
    private static final Pattern SNOWFLAKE = Pattern.compile("[0-9]{17,20}");

    record Holder(String collection, String field) {}

    static final List<Holder> HOLDERS = List.of(new Holder("FreebieSubscriptions", "guildId"), new Holder("FreebieRolePickers", "_id"),
            new Holder("FreebieChannelPings", "guildId"), new Holder("DealBoards", "_id"), new Holder("ProductUpdatePrefs", "_id"),
            new Holder("FreebieDeliveries", "guildId"), new Holder("FreebieLifecycleJobs", "guildId"),
            new Holder("FreebieAnnouncementPosts", "guildId"), new Holder("FreebiePublications", "guildId"),
            new Holder("FreebieBroadcastJobs", "guildId"), new Holder("FreebieNotices", "noticeGuildId"), new Holder("WebAudit", "guildId"));
    /** A server's own notice is kept under its id, next to ones keyed {@code change|...}. */
    private static final Holder NOTICE = new Holder("FreebieNotices", "_id");
    static final String WINDOWS = "FreebieDropWindows", CONSOLE_POSTS = "ConsoleNewsPosts";

    private final MongoDatabase db;

    public ServerData(MongoDatabase db) { this.db = db; }

    /** Removes everything about the server; safe to repeat. Returns how many records went. */
    public long delete(String guildId) {
        // Channel ids lead to the records that know only the channel, so they are read first.
        Set<String> channels = new HashSet<>();
        for (Holder h : HOLDERS)
            for (String field : List.of("channelId", "_id")) {
                if (field.equals("_id") && !h.collection().equals("FreebieChannelPings")) continue;
                db.getCollection(h.collection()).distinct(field, eq(h.field(), guildId), String.class).into(channels);
            }
        channels.remove(null);
        long gone = 0;
        if (!channels.isEmpty()) {
            gone += db.getCollection(WINDOWS).deleteMany(in("_id", channels)).getDeletedCount();
            var posts = db.getCollection(CONSOLE_POSTS);
            posts.updateMany(in("delivered", channels), Updates.pullAll("delivered", List.copyOf(channels)));
            for (String channel : channels) posts.updateMany(exists("failures." + channel), Updates.unset("failures." + channel));
        }
        for (Holder h : HOLDERS) gone += db.getCollection(h.collection()).deleteMany(eq(h.field(), guildId)).getDeletedCount();
        gone += db.getCollection(NOTICE.collection()).deleteMany(eq(NOTICE.field(), guildId)).getDeletedCount();
        db.getCollection(MISSING).deleteOne(eq("_id", guildId));
        return gone;
    }

    /** Every server something is stored about. */
    Set<String> known() {
        Set<String> ids = new TreeSet<>();
        for (Holder h : HOLDERS) db.getCollection(h.collection()).distinct(h.field(), String.class).into(ids);
        db.getCollection(NOTICE.collection()).distinct(NOTICE.field(), String.class).into(ids);
        ids.removeIf(id -> id == null || !SNOWFLAKE.matcher(id).matches());
        return ids;
    }

    /** @param braked why nothing (more) was removed */
    public record Swept(int missing, List<String> removed, Optional<String> braked) {}

    /** What the bot sees right now; asked again before every removal. */
    public interface Seen {
        /** How many servers the bot is in. */
        long servers();
        boolean present(String guildId);
        /** Discord reported an outage for it. */
        boolean unavailable(String guildId);
    }

    /** These records are this application's; false for another bot's, and before any sweep said whose they are. */
    public boolean belongsTo(String app) {
        Document owner = db.getCollection(MISSING).find(eq("_id", OWNER)).first();
        return owner != null && app.equals(owner.getString("app"));
    }

    /** Takes the records for this application when no other has. */
    private boolean claim(String app) {
        try {
            db.getCollection(MISSING).updateOne(eq("_id", OWNER), Updates.setOnInsert("app", app), new UpdateOptions().upsert(true));
        } catch (MongoWriteException raced) {
            if (raced.getError().getCategory() != ErrorCategory.DUPLICATE_KEY) throw raced;
        }
        return belongsTo(app);
    }

    /** Why nothing may be removed now. An unavailable server counts as missing here. */
    private static Optional<String> brake(Set<String> known, Seen seen) {
        if (seen.servers() == 0) return Optional.of("the bot sees no servers");
        long away = known.stream().filter(id -> !seen.present(id)).count();
        return away > BRAKE_COUNT && away * 100 > known.size() * (long) BRAKE_PERCENT
                ? Optional.of(away + " of " + known.size() + " known servers are missing") : Optional.empty();
    }

    /**
     * One day's look. A server counts as missing only when the bot doesn't see it and Discord doesn't say it is
     * unavailable; {@link #DAYS} days in a row, with a look on each, remove its records, at most {@link #PER_RUN} a run.
     * The caller runs this only once the bot is connected and has received its server list.
     *
     * <p>While the {@link #brake} holds, or when the records belong to another application, no day is counted and nothing
     * is removed; the days in a row then start over.
     *
     * @param app this bot's application id
     */
    public Swept sweep(Instant now, String app, Seen seen) {
        LocalDate today = now.atZone(ZoneOffset.UTC).toLocalDate();
        MongoCollection<Document> missing = db.getCollection(MISSING);
        Set<String> known = known(), gone = new TreeSet<>();
        Optional<String> braked = brake(known, seen);
        if (braked.isPresent()) return new Swept(0, List.of(), braked);
        if (!claim(app)) return new Swept(0, List.of(), Optional.of("the records belong to another application than " + app));
        for (String id : known) if (!seen.present(id) && !seen.unavailable(id)) gone.add(id);
        // Back, unavailable, or nothing stored any more: the days in a row start over. A count of another bot's is not ours.
        missing.deleteMany(and(ne("_id", OWNER), or(Filters.nin("_id", gone), ne("app", app))));
        for (String id : gone) {
            Document row = missing.find(eq("_id", id)).first();
            String last = row == null ? null : row.getString("day");
            if (today.toString().equals(last)) continue;
            boolean inARow = today.minusDays(1).toString().equals(last);
            Bson update = Updates.combine(Updates.set("app", app), Updates.set("day", today.toString()), Updates.set("days", inARow ? row.getInteger("days", 0) + 1 : 1));
            missing.updateOne(eq("_id", id), update, new UpdateOptions().upsert(true));
        }
        List<String> removed = new ArrayList<>();
        for (Document row : missing.find(and(gte("days", DAYS), eq("day", today.toString()), eq("app", app))).sort(new Document("_id", 1)).limit(PER_RUN).into(new ArrayList<>())) {
            String id = row.getString("_id");
            braked = brake(known, seen);
            if (braked.isPresent()) break;
            if (seen.present(id) || seen.unavailable(id)) continue;
            delete(id);
            known.remove(id);
            removed.add(id);
        }
        return new Swept(gone.size(), removed, braked);
    }
}
