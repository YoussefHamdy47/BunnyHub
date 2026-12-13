package org.bunnys.bunnynexus.accounts;

import com.mongodb.MongoException;
import com.mongodb.client.MongoCollection;
import com.mongodb.client.MongoDatabase;
import org.bson.Document;
import org.bson.codecs.configuration.CodecRegistries;
import org.bson.codecs.pojo.PojoCodecProvider;
import org.bson.conversions.Bson;
import org.bunnys.bunnynexus.freebies.LocalReplicaSet;
import org.bunnys.database.models.timers.TimerData;
import org.bunnys.handler.database.DB;
import org.bunnys.handler.database.MongoManager;
import org.bunnys.handler.utils.InteractionErrors;
import org.junit.jupiter.api.*;
import org.mockito.AdditionalAnswers;

import java.time.*;
import java.util.*;

import static com.mongodb.client.model.Filters.eq;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

/** Deleting and downloading one person's data, on a database filled with every collection. Test-owned data only. */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class UserDataIT {
    static final String ME = "400000000000000001", OTHER = "400000000000000002", THIRD = "500000000000000009";
    static final String SERVER = "123456789012345678";
    static final Date AT = Date.from(Instant.parse("2026-12-01T12:00:00Z"));
    LocalReplicaSet replica;
    MongoDatabase db;
    final WebSessionsIT.Moving clock = new WebSessionsIT.Moving();
    WebSessions sessions;
    final List<String> local = new ArrayList<>();

    @BeforeAll void start() throws Exception { replica = new LocalReplicaSet(); }
    @AfterAll void stop() { DB.init(null); if (replica != null) replica.close(); }

    @BeforeEach void fresh() {
        db = replica.client.getDatabase("userdata_" + UUID.randomUUID().toString().replace("-", ""));
        sessions = new WebSessions(db.getCollection(WebSessions.COLLECTION), clock);
        local.clear();
        fill(ME, "x", "123456789012345670");
        fill(OTHER, "y", "123456789012345671");
    }

    void put(String collection, Document d) { db.getCollection(collection).insertOne(d); }

    /** One record in every place a person's id is kept. */
    void fill(String user, String key, String board) {
        put("FreebieDmSubscribers", new Document("_id", user).append("state", "ACTIVE").append("sections", List.of("p")).append("slot", user.equals(ME) ? 0 : 1)
                .append("createdAt", AT));
        put("FreebieDmJobs", new Document("_id", "g:1|" + user).append("offerId", "g:1").append("userId", user).append("state", "SENDING").append("leaseToken", "SECRET-LEASE"));
        put("FreebieDmJobs", new Document("_id", "g:2|" + user).append("offerId", "g:2").append("userId", user).append("state", "SENT").append("messageId", "9"));
        put("FreebieLifecycleJobs", new Document("_id", "edit|dm|g:2|" + user).append("recipientId", user).append("state", "PENDING").append("token", "SECRET-TOKEN"));
        put("BunnyUsers", new Document("userID", user).append("Rank", 3).append("Subjects", List.of(new Document("subjectCode", "CS-101").append("grade", "A"))));
        put("TimerData", new Document("account", new Document("userID", user).append("lifetimeTime", 12.5)).append("sessionData",
                new Document("sessionStartTime", AT).append("channelID", "c").append("messageID", "m")).append("revision", 4L));
        put("SemesterHistory", new Document("userID", user).append("archivedAt", AT).append("semester", new Document("semesterName", "Fall")));
        put("SemesterHistory", new Document("userID", user).append("archivedAt", AT).append("semester", new Document("semesterName", "Spring")));
        put("UserAdPrefs", new Document("_id", user).append("promos", new Document("ad", 1)));
        sessions.create(user, "Bunny " + user, Optional.empty(), List.of());
        put("WebAudit", new Document("guildId", SERVER).append("userId", user).append("name", "Bunny " + user).append("action", "free-games.save")
                .append("summary", "Saved.").append("at", AT));
        put("FreebieSubscriptions", new Document("_id", "s" + key).append("guildId", SERVER).append("channelId", "c").append("store", "epic").append("updatedBy", user));
        put("DealBoards", new Document("_id", board).append("on", true).append("setBy", user));
        put("ProductUpdatePrefs", new Document("_id", board).append("off", true).append("offBy", user));
        put("FreebieNotices", new Document("_id", board).append("noticeState", "SENT").append("noticeRecipientId", user));
        put("FreebieControl", new Document("_id", "global" + key).append("paused", false).append("updatedBy", user));
        put("FreebieOffers", new Document("_id", "g:" + key).append("decidedBy", user).append("state", "APPROVED")
                .append("sourceActors", new Document("a", user).append("b", THIRD)));
        put("FreebieBroadcasts", new Document("_id", "b" + key).append("actor", user).append("cancelledBy", user));
        put("FreebieReleases", new Document("_id", "r" + key).append("preview", new Document("token", "t").append("actor", user))
                .append("snapshots", List.of(new Document("actor", user).append("version", 1), new Document("actor", THIRD).append("version", 2))));
        put("FreebieDeliveries", new Document("_id", "d" + key).append("guildId", SERVER).append("retryPreviewActor", user)
                .append("retryAudit", List.of(new Document("actor", user), new Document("actor", THIRD))));
    }

    UserData data(MongoDatabase on) {
        return new UserData(on, sessions, user -> {
            local.add("forget " + user);
            return () -> local.add("closed " + user);
        }, clock);
    }

    /** Every document of the database that holds {@code text}. */
    List<String> holding(String text) {
        List<String> all = new ArrayList<>();
        for (String name : db.listCollectionNames())
            for (Document d : db.getCollection(name).find()) if (d.toJson().contains(text)) all.add(name + " " + d.toJson());
        Collections.sort(all);
        return all;
    }

    Document one(String collection, String id) { return db.getCollection(collection).find(eq("_id", id)).first(); }

    @Test void theListsNameEveryCollectionThatHoldsAUserId() {
        Set<String> listed = new TreeSet<>(List.of(WebSessions.COLLECTION)), filled = new TreeSet<>();
        UserData.OWN.forEach(o -> listed.add(o.collection()));
        UserData.MENTIONS.forEach(m -> listed.add(m.collection()));
        db.listCollectionNames().into(filled);
        assertEquals(filled, listed, "a place this test doesn't fill isn't proven");
    }

    @Test void nothingOfThePersonIsLeftAndEveryoneElseIsUntouched() {
        List<String> others = holding(OTHER);
        long third = holding(THIRD).size();
        var done = data(db).delete(ME);
        assertEquals(new UserData.Deleted(true, true, 2, true, 1, 2, done.renamed(), 0), done);
        assertEquals(UserData.MENTIONS.size(), done.renamed());
        assertEquals(List.of(), holding(ME), "no record anywhere names the person");
        assertEquals(others, holding(OTHER), "other people's records are exactly the same");
        assertEquals(third, holding(THIRD).size(), "another person in the same record stays");
        assertEquals(List.of("forget " + ME, "closed " + ME), local);

        var audit = db.getCollection("WebAudit").find(eq("userId", UserData.DELETED_USER)).first();
        assertEquals("Deleted user", audit.getString("name"));
        assertEquals("Saved.", audit.getString("summary"));
        assertEquals("Deleted user", one("FreebieSubscriptions", "sx").getString("updatedBy"));
        assertEquals("epic", one("FreebieSubscriptions", "sx").getString("store"), "server settings stay");
        assertTrue(one("DealBoards", "123456789012345670").getBoolean("on"));
        assertEquals("Deleted user", one("FreebieOffers", "g:x").getString("decidedBy"));
        assertEquals(new Document("a", "Deleted user").append("b", THIRD), one("FreebieOffers", "g:x").get("sourceActors"));
        var snapshots = one("FreebieReleases", "rx").getList("snapshots", Document.class);
        assertEquals(List.of("Deleted user", THIRD), snapshots.stream().map(s -> s.getString("actor")).toList());
        assertFalse(one("FreebieNotices", "123456789012345670").containsKey("noticeRecipientId"));
    }

    @Test void deletingAgainIsHarmless() {
        data(db).delete(ME);
        assertEquals(new UserData.Deleted(false, false, 0, false, 0, 0, 0, 0), data(db).delete(ME));
    }

    @Test void aPartialFailureIsNeverReportedAsDoneAndKeepsTheLoginForARetry() {
        for (String broken : List.of("FreebieDmSubscribers", "FreebieDmJobs", "SemesterHistory", "UserAdPrefs", "WebAudit", "FreebieReleases")) {
            fresh();
            MongoDatabase half = with(broken, call -> { throw new MongoException("down"); });
            assertThrows(UserData.Incomplete.class, () -> data(half).delete(ME), broken);
            assertEquals(1, db.getCollection(WebSessions.COLLECTION).countDocuments(eq("userId", ME)), "still logged in, to try again: " + broken);
            assertFalse(local.contains("closed " + ME), broken);
            data(db).delete(ME);
            assertEquals(List.of(), holding(ME), broken);
        }
    }

    /** The database, with every write to one collection answered by {@code write}. */
    MongoDatabase with(String collection, org.mockito.stubbing.Answer<?> write) {
        @SuppressWarnings("unchecked") MongoCollection<Document> changed = mock(MongoCollection.class, AdditionalAnswers.delegatesTo(db.getCollection(collection)));
        doAnswer(write).when(changed).deleteMany(any());
        doAnswer(write).when(changed).updateMany(any(), any(Bson.class));
        doAnswer(write).when(changed).updateMany(any(Bson.class), any(Bson.class), any());
        MongoDatabase all = mock(MongoDatabase.class, AdditionalAnswers.delegatesTo(db));
        doReturn(changed).when(all).getCollection(collection);
        return all;
    }

    @Test void whatComesBackDuringTheDeletionIsFoundAndNotReportedAsDone() {
        var real = db.getCollection("UserAdPrefs");
        MongoDatabase racing = with("UserAdPrefs", call -> {
            var result = real.deleteMany(call.<Bson>getArgument(0));
            real.insertOne(new Document("_id", ME));
            return result;
        });
        assertThrows(UserData.Incomplete.class, () -> data(racing).delete(ME));
        data(db).delete(ME);
        assertEquals(List.of(), holding(ME));
    }

    /** A change that was past every check before the sessions ended writes the id again: the look after that takes it out. */
    @Test void whatIsWrittenWhileTheSessionsEndIsTakenOutToo() {
        sessions = new WebSessions(db.getCollection(WebSessions.COLLECTION), clock) {
            @Override public long deleteAll(String userId) {
                db.getCollection("FreebieSubscriptions").updateOne(eq("_id", "sx"), new Document("$set", new Document("updatedBy", userId)));
                put("WebAudit", new Document("guildId", SERVER).append("userId", userId).append("name", "Bunny " + userId).append("at", AT));
                return super.deleteAll(userId);
            }
        };
        data(db).delete(ME);
        assertEquals(List.of(), holding(ME));
    }

    /** Both orders, for a change on the website and a Discord command, through the lane they share. */
    @Test void aChangeBesideADeletionNeverRestoresTheId() throws Exception {
        for (boolean changeFirst : new boolean[]{true, false}) {
            fresh();
            try (var executor = new org.bunnys.handler.InteractionExecutor("lane", 4, 20)) {
                var started = new java.util.concurrent.CountDownLatch(1);
                var go = new java.util.concurrent.CountDownLatch(1);
                Runnable change = () -> db.getCollection("DealBoards").updateOne(eq("_id", "123456789012345670"),
                        new Document("$set", new Document("setBy", ME)));
                Runnable held = () -> {
                    started.countDown();
                    try { go.await(5, java.util.concurrent.TimeUnit.SECONDS); } catch (InterruptedException e) { throw new IllegalStateException(e); }
                };
                var done = new java.util.concurrent.CountDownLatch(1);
                if (changeFirst) {
                    executor.submit(ME, () -> { held.run(); change.run(); });
                    started.await();
                    executor.submitLast(ME, () -> { data(db).delete(ME); done.countDown(); });
                } else {
                    executor.submitLast(ME, () -> { held.run(); data(db).delete(ME); done.countDown(); });
                    started.await();
                }
                assertThrows(java.util.concurrent.RejectedExecutionException.class, () -> executor.submit(ME, change), "asked for during the deletion");
                go.countDown();
                assertTrue(done.await(10, java.util.concurrent.TimeUnit.SECONDS));
            }
            assertEquals(List.of(), holding(ME), "change first: " + changeFirst);
        }
    }

    @Test void aRunningTimerCannotComeBackAfterItsDeletion() {
        MongoDatabase typed = db.withCodecRegistry(CodecRegistries.fromRegistries(com.mongodb.MongoClientSettings.getDefaultCodecRegistry(),
                CodecRegistries.fromProviders(PojoCodecProvider.builder().automatic(true).build())));
        MongoManager manager = mock(MongoManager.class);
        when(manager.getDatabase()).thenReturn(typed);
        when(manager.getCollection(any(), any())).thenAnswer(call -> typed.getCollection(call.getArgument(1), call.<Class<?>>getArgument(0)));
        DB.init(manager);
        TimerData running = DB.findOne(TimerData.class, "TimerData", eq("account.userID", ME));
        data(db).delete(ME);
        running.getSessionData().setSessionTopic("CS-101");
        assertThrows(InteractionErrors.StateFailure.class, () -> DB.save(TimerData.class, "TimerData", eq("account.userID", ME), running));
        assertEquals(List.of(), holding(ME));
    }

    @Test void theDownloadHoldsEverythingOfThePersonNothingOfOthersAndNoKeys() throws Exception {
        String hash = db.getCollection(WebSessions.COLLECTION).find(eq("userId", ME)).first().getString("_id");
        var export = data(db).export(ME, "Bunny");
        assertEquals(List.of("exportedAt", "user", "dmAlerts", "dmMessages", "dmMessageEdits", "studyAccount", "studyTimer", "pastSemesters",
                "promoPreferences", "sessions", "serverChanges", "otherRecords"), List.copyOf(export.keySet()));
        String json = new com.fasterxml.jackson.databind.ObjectMapper().writeValueAsString(export);
        assertFalse(json.contains(OTHER), "only their own data");
        assertFalse(json.contains(THIRD), "nobody else's id");
        assertFalse(json.contains(hash) || json.contains("SECRET"), "no hashes, tokens or lease keys");
        for (String part : List.of("CS-101", "Fall", "Spring", "Saved.", SERVER, "g:2", "Bunny " + ME)) assertTrue(json.contains(part), part);
        assertEquals(2, ((List<?>) export.get("pastSemesters")).size());
        assertEquals(UserData.MENTIONS.size() - 1, ((List<?>) export.get("otherRecords")).size());
        var empty = data(db).export("400000000000000003", "Nobody");
        assertNull(empty.get("studyTimer"));
        assertEquals(List.of(), empty.get("sessions"));
    }
}
