package org.bunnys.bunnynexus.freebies;

import org.bson.Document;
import org.bunnys.bunnynexus.accounts.UserData;
import org.bunnys.bunnynexus.accounts.WebSessions;
import org.junit.jupiter.api.*;

import java.time.*;
import java.util.*;
import java.util.concurrent.*;

import static com.mongodb.client.model.Filters.*;
import static org.junit.jupiter.api.Assertions.*;

/** A person deletes their data while a DM to them is planned, sent or edited: nothing comes back. Test-owned data only. */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class FreebieDmDeletionIT {
    static final String ME = "400000000000000001", OTHER = "400000000000000002", OFFER = "gamerpower:1", DM_CHANNEL = "500000000000000001";
    static final FreebieSection SECTION = FreebieSection.values()[0];
    LocalReplicaSet replica;
    final Instant now = Instant.parse("2026-12-01T12:00:00Z");

    @BeforeAll void start() throws Exception { replica = new LocalReplicaSet(); }
    @AfterAll void stop() { if (replica != null) replica.close(); }

    record World(com.mongodb.client.MongoDatabase db, FreebieRepository repository, UserData data) {
        void subscribe(String user, int slot) {
            db.getCollection(FreebieDmSubscribers.COLLECTION).insertOne(new Document("_id", user).append("state", "ACTIVE").append("slot", slot)
                    .append("sections", List.of(String.valueOf(SECTION.code()))));
        }

        long rows() {
            return db.getCollection(FreebieDmJobs.COLLECTION).countDocuments(eq("userId", ME))
                    + db.getCollection(FreebieLifecycleStore.COLLECTION).countDocuments(eq("recipientId", ME))
                    + db.getCollection(FreebieDmSubscribers.COLLECTION).countDocuments(eq("_id", ME));
        }
    }

    World world() {
        var db = replica.client.getDatabase("dm_deletion_" + UUID.randomUUID().toString().replace("-", ""));
        var repository = new FreebieRepository(db);
        repository.dmJobs().installIndexes();
        repository.dmSubscribers().installIndexes();
        repository.lifecycle().installIndexes();
        var w = new World(db, repository, new UserData(db, new WebSessions(db.getCollection(WebSessions.COLLECTION), Clock.systemUTC()),
                UserData.Local.NONE, Clock.systemUTC()));
        w.subscribe(ME, 0);
        w.subscribe(OTHER, 1);
        return w;
    }

    /** What fan-out does for one offer (FreebieSystem.fanOut). */
    void fanOut(World w, String offer) {
        var following = w.repository().dmSubscribers().following(SECTION);
        w.repository().dmJobs().plan(offer, following, now);
        w.repository().dmJobs().dropUnsubscribed(offer, following, w.repository().dmSubscribers());
    }

    @Test void aListReadBeforeTheDeletionCannotPlanADmAfterIt() {
        var w = world();
        var following = w.repository().dmSubscribers().following(SECTION);
        assertTrue(following.contains(DmTests.follower(ME)));
        w.data().delete(ME);
        w.repository().dmJobs().plan(OFFER, following, now);
        assertEquals(1, w.repository().dmJobs().dropUnsubscribed(OFFER, following, w.repository().dmSubscribers()));
        assertEquals(0, w.rows());
        assertEquals(1, w.db().getCollection(FreebieDmJobs.COLLECTION).countDocuments(eq("userId", OTHER)), "the other person's DM stays");
    }

    @Test void aDmBeingSentIsNotSubmittedAndItsOutcomeWritesNothing() {
        var w = world();
        fanOut(w, OFFER);
        FreebieDmJobs.Job job = null;
        for (int i = 0; i < 2; i++) {
            var claimed = w.repository().dmJobs().claim(now, Duration.ofMinutes(3)).orElseThrow();
            if (claimed.userId().equals(ME)) job = claimed;
        }
        assertNotNull(job);
        w.data().delete(ME);
        assertFalse(w.repository().dmSubscribers().countToday(ME, now));
        assertFalse(w.repository().dmJobs().submitting(job, DM_CHANNEL, now), "stops before Discord is asked");
        assertFalse(w.repository().dmJobs().sent(job, "1", now));
        assertFalse(w.repository().dmJobs().retry(job, now, true, "x", now));
        assertFalse(w.repository().dmJobs().failed(job, "x", now));
        assertEquals(0, w.rows());
    }

    @Test void aConsentDmStillOnItsWayDoesNotSubscribe() {
        var w = world();
        String person = "400000000000000003";
        var held = w.repository().dmSubscribers().reserve(person, EnumSet.of(SECTION), 50, now);
        assertEquals(FreebieDmSubscribers.Reserve.RESERVED, held.result());
        w.data().delete(person);
        assertFalse(w.repository().dmSubscribers().activate(person, held.sub(), now));
        assertEquals(0, w.db().getCollection(FreebieDmSubscribers.COLLECTION).countDocuments(eq("_id", person)));
    }

    @Test void planningAndDeletingAtTheSameMomentLeavesNothing() throws Exception {
        try (var pool = Executors.newFixedThreadPool(3)) {
            for (int round = 0; round < 25; round++) {
                var w = world();
                for (int i = 0; i < 20; i++)
                    w.db().getCollection(FreebieDmJobs.COLLECTION).insertOne(new Document("_id", OFFER + i + "|" + ME).append("offerId", OFFER)
                            .append("userId", ME).append("channelId", DM_CHANNEL).append("messageId", "7").append("state", "SENT"));
                var gate = new CountDownLatch(1);
                Callable<Void> plan = () -> { gate.await(); for (int i = 0; i < 5; i++) fanOut(w, OFFER + "-" + i); return null; };
                Callable<Void> edits = () -> { gate.await(); for (int i = 0; i < 5; i++) w.repository().lifecycle().planEdits(OFFER, false, now); return null; };
                Callable<Boolean> delete = () -> {
                    gate.await();
                    try { w.data().delete(ME); return true; }
                    catch (UserData.Incomplete notYet) { return false; }
                };
                var planned = List.of(pool.submit(plan), pool.submit(edits));
                var deleted = pool.submit(delete);
                gate.countDown();
                for (var p : planned) p.get(30, TimeUnit.SECONDS);
                if (!deleted.get(30, TimeUnit.SECONDS)) w.data().delete(ME);
                assertEquals(0, w.rows(), "round " + round);
            }
        }
    }
}
