package org.bunnys.bunnynexus.accounts;

import com.mongodb.MongoException;
import com.mongodb.client.MongoDatabase;
import com.mongodb.client.model.Filters;
import com.mongodb.client.model.UpdateOptions;
import com.mongodb.client.model.Updates;
import org.bson.Document;
import org.bson.conversions.Bson;
import org.bson.types.ObjectId;
import org.bunnys.bunnynexus.freebies.FreebieSection;

import java.time.Clock;
import java.time.Instant;
import java.util.*;

import static com.mongodb.client.model.Filters.*;

/**
 * Everything the bot stores about one person: the overview, the download, and deleting it (docs/WEBSITE_DESIGN.md
 * section 12 and docs/DATA_INVENTORY.md).
 *
 * <p>What is only about the person is deleted: {@link #OWN}. Where the person's id is a note inside someone else's
 * record (who changed a server's settings, who approved a game) the id and name become {@link #DELETED_USER}:
 * {@link #MENTIONS}. A new collection that holds a user id belongs in one of the two lists; {@code UserDataIT} checks
 * them against a database filled with every one.
 *
 * <p>{@link #delete} is safe to repeat. It looks again afterwards and throws {@link Incomplete} while anything is left,
 * so a partial deletion is never reported as done; the sessions go last, so the person can try again.
 */
public class UserData {
    public static final String DELETED_USER = "Deleted user";
    public static final String KEPT = "Server settings you changed stay, because they belong to the server. Your ID and name in their "
            + "history become \"" + DELETED_USER + "\". Messages already sent in Discord stay there.";

    /** Documents about one person only, found by {@code field}. */
    record Own(String collection, String field) {}

    static final String SUBSCRIBERS = "FreebieDmSubscribers", DM_JOBS = "FreebieDmJobs", EDITS = "FreebieLifecycleJobs",
            USERS = "BunnyUsers", TIMERS = "TimerData", SEMESTERS = "SemesterHistory", PROMO = "UserAdPrefs";

    /** In this order: the subscription first, so nothing new is planned for the person while the rest goes. */
    static final List<Own> OWN = List.of(new Own(SUBSCRIBERS, "_id"), new Own(DM_JOBS, "userId"), new Own(EDITS, "recipientId"),
            new Own(USERS, "userID"), new Own(TIMERS, "account.userID"), new Own(SEMESTERS, "userID"), new Own(PROMO, "_id"));

    /** How a person's id sits in a record that isn't theirs. */
    enum Kind { FIELD, ARRAY, MAP, CLEAR }

    /**
     * @param field  the field; for {@link Kind#ARRAY} the array's name, its elements hold the id in {@code actor}; for
     *               {@link Kind#MAP} a map whose values are ids; {@link Kind#CLEAR} removes the field instead
     * @param server the field with the server's id, for the download; null when the record isn't a server's
     */
    record Mention(String collection, String field, Kind kind, String server, String what) {}

    static final List<Mention> MENTIONS = List.of(
            new Mention("WebAudit", "userId", Kind.FIELD, "guildId", "Changed a server's settings on the website"),
            new Mention("FreebieSubscriptions", "updatedBy", Kind.FIELD, "guildId", "Last changed a free-game channel"),
            new Mention("DealBoards", "setBy", Kind.FIELD, "_id", "Last changed a Deals Board"),
            new Mention("ProductUpdatePrefs", "offBy", Kind.FIELD, "_id", "Turned BunnyNexus updates on or off for a server"),
            new Mention("FreebieNotices", "noticeRecipientId", Kind.CLEAR, null, "Received a notice about a server's alerts"),
            new Mention("FreebieControl", "updatedBy", Kind.FIELD, null, "Paused or resumed sending"),
            new Mention("FreebieOffers", "decidedBy", Kind.FIELD, null, "Reviewed a game"),
            new Mention("FreebieOffers", "sourceActors", Kind.MAP, null, "Reviewed a game's source"),
            new Mention("FreebieBroadcasts", "actor", Kind.FIELD, null, "Wrote an announcement"),
            new Mention("FreebieBroadcasts", "cancelledBy", Kind.FIELD, null, "Cancelled an announcement"),
            new Mention("FreebieReleases", "preview.actor", Kind.FIELD, null, "Previewed a release"),
            new Mention("FreebieReleases", "snapshots", Kind.ARRAY, null, "Approved a release"),
            new Mention("FreebieDeliveries", "retryPreviewActor", Kind.FIELD, "guildId", "Previewed a retry"),
            new Mention("FreebieDeliveries", "retryAudit", Kind.ARRAY, "guildId", "Retried an alert"));

    /** Never in a download: keys of work in progress. */
    private static final Set<String> SECRET = Set.of("leaseToken", "leaseUntil", "token", "retryPreviewToken");

    /** Something of the person's is still stored (or could not be checked); trying again is safe. */
    public static final class Incomplete extends RuntimeException {
        public Incomplete(String message, Throwable cause) { super(message, cause, false, false); }
    }

    /** The person's things held in memory or shown in Discord. */
    public interface Local {
        Local NONE = userId -> () -> {};
        /** Called before anything is deleted; the result is run once everything is gone. */
        Runnable forget(String userId);
    }

    public record View(Optional<Set<FreebieSection>> dmAlerts, boolean timerAccount, long pastSemesters, boolean promoPrefs, long sessions) {}

    /** @param renamed records of servers (and the bot's own) that now say {@link #DELETED_USER} */
    public record Deleted(boolean dmAlerts, boolean timerAccount, long pastSemesters, boolean promoPrefs, long sessions, long dmMessages,
                          long renamed) {}

    private final MongoDatabase db;
    private final WebSessions sessions;
    private final Local local;
    private final Clock clock;

    public UserData(MongoDatabase db, WebSessions sessions, Local local, Clock clock) {
        this.db = db; this.sessions = sessions; this.local = local; this.clock = clock;
    }

    private long count(String collection, String field, String userId) {
        return db.getCollection(collection).countDocuments(eq(field, userId));
    }

    private Optional<Document> one(String collection, String field, String userId) {
        return Optional.ofNullable(db.getCollection(collection).find(eq(field, userId)).first());
    }

    public View view(String userId) {
        Optional<Set<FreebieSection>> alerts = one(SUBSCRIBERS, "_id", userId).filter(d -> "ACTIVE".equals(d.getString("state")))
                .map(d -> {
                    Set<FreebieSection> sections = EnumSet.noneOf(FreebieSection.class);
                    for (String code : d.getList("sections", String.class, List.of())) FreebieSection.byCode(code).ifPresent(sections::add);
                    return sections;
                });
        return new View(alerts, count(USERS, "userID", userId) + count(TIMERS, "account.userID", userId) > 0, count(SEMESTERS, "userID", userId),
                count(PROMO, "_id", userId) > 0, sessions.count(userId));
    }

    // ------------------------------------------------------------------ delete

    /**
     * Deletes and anonymises everything, checks that nothing is left, ends every session and looks again.
     *
     * @throws Incomplete when something is left, or MongoDB failed partway; nothing that was deleted comes back
     */
    public Deleted delete(String userId) {
        Map<String, Long> gone = new HashMap<>();
        long renamed = 0;
        try {
            Runnable after = local.forget(userId);
            boolean alerts = one(SUBSCRIBERS, "_id", userId).isPresent();
            // A DM or an ended card being planned this moment can add a row behind us; its planner checks for that, and
            // the second pass covers what a look in between found.
            renamed += clear(userId, gone);
            after.run();
            long ended = sessions.deleteAll(userId);
            // Once more: a change that was already past its checks when the sessions ended.
            if (!left(userId).isEmpty()) renamed += clear(userId, gone);
            if (sessions.count(userId) > 0) throw new Incomplete("Left: " + WebSessions.COLLECTION, null);
            return new Deleted(alerts, gone.get(USERS) + gone.get(TIMERS) > 0, gone.get(SEMESTERS), gone.get(PROMO) > 0, ended, gone.get(DM_JOBS),
                    renamed);
        } catch (MongoException | StoreUnavailable failure) {
            throw new Incomplete("The database failed partway.", failure);
        }
    }

    /** Deletes and anonymises, looking twice. Returns how many records were anonymised. */
    private long clear(String userId, Map<String, Long> gone) {
        long renamed = 0;
        for (int pass = 0; pass < 2; pass++) {
            for (Own own : OWN)
                gone.merge(own.collection(), db.getCollection(own.collection()).deleteMany(eq(own.field(), userId)).getDeletedCount(), Long::sum);
            for (Mention mention : MENTIONS) renamed += anonymise(mention, userId);
            if (left(userId).isEmpty()) return renamed;
        }
        throw new Incomplete("Left: " + String.join(", ", left(userId)), null);
    }

    /** The collections that still hold this person's id, sessions aside. */
    List<String> left(String userId) {
        Set<String> left = new TreeSet<>();
        for (Own own : OWN) if (count(own.collection(), own.field(), userId) > 0) left.add(own.collection());
        for (Mention mention : MENTIONS)
            if (db.getCollection(mention.collection()).countDocuments(holds(mention, userId)) > 0) left.add(mention.collection());
        return List.copyOf(left);
    }

    static Bson holds(Mention mention, String userId) {
        return switch (mention.kind()) {
            case FIELD, CLEAR -> eq(mention.field(), userId);
            case ARRAY -> eq(mention.field() + ".actor", userId);
            case MAP -> expr(new Document("$in", List.of(userId, values("$" + mention.field()))));
        };
    }

    private static Document values(String map) {
        return new Document("$map", new Document("input", new Document("$objectToArray", new Document("$ifNull", List.of(map, new Document()))))
                .append("as", "e").append("in", "$$e.v"));
    }

    private long anonymise(Mention m, String userId) {
        var records = db.getCollection(m.collection());
        Bson mine = holds(m, userId);
        return switch (m.kind()) {
            case FIELD -> records.updateMany(mine, m.collection().equals("WebAudit")
                    ? Updates.combine(Updates.set("userId", DELETED_USER), Updates.set("name", DELETED_USER)) : Updates.set(m.field(), DELETED_USER)).getModifiedCount();
            case CLEAR -> records.updateMany(mine, Updates.unset(m.field())).getModifiedCount();
            case ARRAY -> records.updateMany(mine, Updates.set(m.field() + ".$[e].actor", DELETED_USER),
                    new UpdateOptions().arrayFilters(List.of(Filters.eq("e.actor", userId)))).getModifiedCount();
            case MAP -> records.updateMany(mine, List.of(new Document("$set", new Document(m.field(), new Document("$arrayToObject",
                    new Document("$map", new Document("input", new Document("$objectToArray", "$" + m.field())).append("as", "e")
                            .append("in", new Document("k", "$$e.k").append("v", new Document("$cond",
                                    List.of(new Document("$eq", List.of("$$e.v", userId)), DELETED_USER, "$$e.v"))))))))))
                    .getModifiedCount();
        };
    }

    // ------------------------------------------------------------------ download

    /** Everything stored about this person, as plain values for JSON. No session ids (they are hashes), tokens or lease keys. */
    public Map<String, Object> export(String userId, String name) {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("exportedAt", clock.instant().toString());
        Map<String, Object> user = new LinkedHashMap<>();
        user.put("id", userId);
        user.put("name", name);
        out.put("user", user);
        out.put("dmAlerts", one(SUBSCRIBERS, "_id", userId).map(UserData::plain).orElse(null));
        out.put("dmMessages", all(DM_JOBS, "userId", userId));
        out.put("dmMessageEdits", all(EDITS, "recipientId", userId));
        out.put("studyAccount", one(USERS, "userID", userId).map(UserData::plain).orElse(null));
        out.put("studyTimer", one(TIMERS, "account.userID", userId).map(UserData::plain).orElse(null));
        out.put("pastSemesters", all(SEMESTERS, "userID", userId));
        out.put("promoPreferences", one(PROMO, "_id", userId).map(UserData::plain).orElse(null));
        List<Object> logins = new ArrayList<>();
        for (Document d : db.getCollection(WebSessions.COLLECTION).find(eq("userId", userId))) logins.add(plain(d));
        out.put("sessions", logins);
        List<Object> changes = new ArrayList<>(), mentions = new ArrayList<>();
        for (Mention m : MENTIONS)
            for (Document d : db.getCollection(m.collection()).find(holds(m, userId))) {
                if (m.collection().equals("WebAudit")) { changes.add(plain(d)); continue; }
                Map<String, Object> row = new LinkedHashMap<>();
                row.put("what", m.what());
                row.put("serverId", m.server() == null ? null : d.getString(m.server()));
                mentions.add(row);
            }
        out.put("serverChanges", changes);
        out.put("otherRecords", mentions);
        return out;
    }

    private List<Object> all(String collection, String field, String userId) {
        List<Object> out = new ArrayList<>();
        for (Document d : db.getCollection(collection).find(eq(field, userId))) out.add(plain(d));
        return out;
    }

    private static Map<String, Object> plain(Document document) {
        Map<String, Object> out = new LinkedHashMap<>();
        document.forEach((key, value) -> {
            // _id is the person's own id, a database key or a session's hash; none of them says anything new.
            if (!key.equals("_id") && !SECRET.contains(key)) out.put(key, value(value));
        });
        return out;
    }

    private static Object value(Object value) {
        return switch (value) {
            case null -> null;
            case Document d -> plain(d);
            case Collection<?> list -> list.stream().map(UserData::value).toList();
            case Date d -> Instant.ofEpochMilli(d.getTime()).toString();
            case ObjectId id -> id.toHexString();
            case Number n -> n;
            case Boolean b -> b;
            default -> value.toString();
        };
    }
}
