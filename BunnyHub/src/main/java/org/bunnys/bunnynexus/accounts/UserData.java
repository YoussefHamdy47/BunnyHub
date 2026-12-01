package org.bunnys.bunnynexus.accounts;

import com.mongodb.client.MongoDatabase;
import org.bunnys.bunnynexus.freebies.FreebieDmService;
import org.bunnys.bunnynexus.freebies.FreebieSection;

import java.util.Optional;
import java.util.Set;
import java.util.function.Supplier;

import static com.mongodb.client.model.Filters.eq;

/**
 * Everything the bot stores about one person, and deleting it (docs/WEBSITE_DESIGN.md sections 12.1 and 12.2): free-game
 * DM alerts, study timer and GPA data, promo preferences, and website sessions. The changes they made to server settings
 * ({@code WebAudit}) stay until their 180-day TTL: they belong to that server's history. Bump reminders are for the bot's
 * developers only and are not a user feature (section 4.1).
 */
public final class UserData {
    static final String TIMER_USERS = "BunnyUsers", TIMERS = "TimerData", SEMESTERS = "SemesterHistory", PROMO = "UserAdPrefs";
    public static final String KEPT = "Changes you made to a server's settings stay in that server's history for 180 days.";

    public record View(Optional<Set<FreebieSection>> dmAlerts, boolean timerAccount, long pastSemesters, boolean promoPrefs, long sessions) {}

    public record Deleted(boolean dmAlerts, boolean timerAccount, long pastSemesters, boolean promoPrefs, long sessions) {}

    private final MongoDatabase db;
    private final WebSessions sessions;
    private final Supplier<Optional<FreebieDmService>> dms;

    public UserData(MongoDatabase db, WebSessions sessions, Supplier<Optional<FreebieDmService>> dms) {
        this.db = db; this.sessions = sessions; this.dms = dms;
    }

    private long count(String collection, String field, String userId) {
        return db.getCollection(collection).countDocuments(eq(field, userId));
    }

    /** Empty while free-game alerts are starting. */
    public Optional<View> view(String userId) {
        var dm = dms.get();
        if (dm.isEmpty()) return Optional.empty();
        boolean timer = count(TIMER_USERS, "userID", userId) + count(TIMERS, "account.userID", userId) > 0;
        return Optional.of(new View(dm.get().current(userId), timer, count(SEMESTERS, "userID", userId), count(PROMO, "_id", userId) > 0,
                sessions.count(userId)));
    }

    /** Deletes it all, the sessions last; empty (nothing deleted) while free-game alerts are starting. */
    public Optional<Deleted> delete(String userId) {
        var dm = dms.get();
        if (dm.isEmpty()) return Optional.empty();
        boolean alerts = dm.get().unsubscribe(userId);
        long timer = db.getCollection(TIMER_USERS).deleteMany(eq("userID", userId)).getDeletedCount()
                + db.getCollection(TIMERS).deleteMany(eq("account.userID", userId)).getDeletedCount();
        long semesters = db.getCollection(SEMESTERS).deleteMany(eq("userID", userId)).getDeletedCount();
        boolean promo = db.getCollection(PROMO).deleteMany(eq("_id", userId)).getDeletedCount() > 0;
        long gone = sessions.deleteAll(userId);
        return Optional.of(new Deleted(alerts, timer > 0, semesters, promo, gone));
    }
}
