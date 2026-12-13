package org.bunnys.bunnynexus.freebies;

import com.mongodb.client.MongoCollection;
import com.mongodb.client.MongoDatabase;
import org.bson.Document;
import org.junit.jupiter.api.*;

import java.time.Duration;
import java.time.Instant;
import java.util.Date;
import java.util.Optional;
import java.util.UUID;

import static com.mongodb.client.model.Filters.eq;
import static com.mongodb.client.model.Updates.*;
import static org.junit.jupiter.api.Assertions.*;

/** Real MongoDB: a game approved again after an earlier giveaway is saved as a repeat; the history outlives offers. */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class FreebieRepeatsIT {
    static final Instant NOW = FreebieHomeCaseIT.CAPTURED;
    LocalReplicaSet replica;
    MongoDatabase db;
    FreebieRepository repository;
    MongoCollection<Document> offers, history;
    String sker;

    @BeforeAll void start() throws Exception { replica = new LocalReplicaSet(); }
    @AfterAll void stop() { if (replica != null) replica.close(); }
    @BeforeEach void fresh() throws Exception {
        db = replica.client.getDatabase("repeat_it_" + UUID.randomUUID().toString().replace("-", ""));
        repository = new FreebieRepository(db); repository.installIndexes();
        offers = db.getCollection(FreebieRepository.OFFERS); history = db.getCollection(FreebieRepeats.HISTORY);
        var s = FreebieHomeCaseIT.epic("Sker Ritual");
        repository.recordSeen(s, NOW);
        sker = FreebieSourceStore.canonicalId(s);
    }

    void past(String id, String title, String store, Instant start, Instant end) {
        history.insertOne(new Document("_id", id).append("game", FreebieRepeats.game(title)).append("title", title).append("store", store)
                .append("startsAt", Date.from(start)).append("endsAt", Date.from(end)));
    }

    Optional<FreebieRepeat> saved() { return FreebieRepeat.read(offers.find(eq("_id", sker)).first()); }

    @Test void aGameFreeBeforeIsSavedAsARepeatWithTheLatestTime() {
        past("old-1", "Sker Ritual", "steam", NOW.minus(Duration.ofDays(400)), NOW.minus(Duration.ofDays(393)));
        past("old-2", "SKER RITUAL", "epic", NOW.minus(Duration.ofDays(120)), NOW.minus(Duration.ofDays(113)));
        assertTrue(repository.approve(sker, "owner", NOW, false).isPresent());
        var r = saved().orElseThrow();
        assertNull(offers.find(eq("_id", sker)).first().get("repeat", Document.class).get("times"), "no count is kept");
        assertEquals(FreebieStore.EPIC, r.store(), "the latest earlier one");
        assertEquals(Optional.of(NOW.minus(Duration.ofDays(113))), r.endedAt());
        assertEquals(Optional.of(r), repository.facts(sker).repeat(), "cards read it from the offer");
    }

    @Test void theOwnersReviewCardSeesTheRepeatBeforeApprovalWithoutSavingIt() {
        past("old", "Sker Ritual", "steam", NOW.minus(Duration.ofDays(400)), NOW.minus(Duration.ofDays(393)));
        assertEquals(Optional.of(FreebieStore.STEAM), repository.facts(sker).repeat().map(FreebieRepeat::store), "review card facts");
        assertNull(offers.find(eq("_id", sker)).first().get("repeat"), "only the approval saves it");
    }

    @Test void autoSentAndLegacyConfirmedApprovalsSaveTheRepeatToo() {
        past("old", "Sker Ritual", "steam", NOW.minus(Duration.ofDays(400)), NOW.minus(Duration.ofDays(393)));
        assertTrue(repository.transition(sker, FreebieOffer.State.PENDING, FreebieOffer.State.APPROVED, FreebieSystem.AUTO_ACTOR, NOW).isPresent());
        assertEquals(Optional.of(FreebieStore.STEAM), saved().map(FreebieRepeat::store));
        assertNotNull(history.find(eq("_id", sker)).first(), "and the game is remembered");
    }

    @Test void otherEditionsOverlappingGiveawaysAndLaterOnesAreNotRepeats() {
        Instant start = FreebieIdentity.start(offers.find(eq("_id", sker)).first()).orElse(NOW);
        past("deluxe", "Sker Ritual Deluxe Edition", "epic", NOW.minus(Duration.ofDays(200)), NOW.minus(Duration.ofDays(193)));
        past("same-time", "Sker Ritual", "steam", start.minus(Duration.ofDays(2)), start.plus(Duration.ofDays(5)));
        past("later", "Sker Ritual", "gog", start.plus(Duration.ofDays(30)), start.plus(Duration.ofDays(37)));
        assertTrue(repository.approve(sker, "owner", NOW, false).isPresent());
        assertEquals(Optional.empty(), saved());
        assertNull(offers.find(eq("_id", sker)).first().get("repeat"));
    }

    @Test void approvingRecordsTheGameAndTheHistoryOutlivesTheOffer() {
        assertTrue(repository.approve(sker, "owner", NOW, false).isPresent());
        Document row = history.find(eq("_id", sker)).first();
        assertNotNull(row, "approved games are remembered");
        assertEquals("sker ritual", row.getString("game"));
        assertEquals("epic", row.getString("store"));
        // Retention later removes the offer; the history row stays.
        offers.deleteOne(eq("_id", sker));
        assertEquals(1, history.countDocuments(eq("game", "sker ritual")));
    }

    @Test void backfillRemembersGamesApprovedBeforeTheHistoryExistedAndSkipsConsoleNews() {
        offers.updateOne(eq("_id", sker), combine(set("state", "APPROVED"), set("decidedBy", "owner"), set("decidedAt", Date.from(NOW))));
        offers.insertOne(new Document("_id", "news").append("title", "PS Plus Extra").append("store", FreebieStore.PS_PLUS.id())
                .append("state", "APPROVED").append("decidedBy", "owner"));
        repository.backfillHistory();
        repository.backfillHistory(); // Safe to repeat.
        assertNotNull(history.find(eq("_id", sker)).first());
        assertNull(history.find(eq("_id", "news")).first());
        assertEquals(1, history.countDocuments());
    }

    /**
     * Release check 2026-12: each start reads at most a batch, and only offers the history doesn't have yet. Before, every
     * start re-read the same first batch, so offers past it were never remembered and the same rows were read forever.
     */
    @Test void backfillMovesPastTheFirstBatchAndRereadsNothing() {
        var repeats = new FreebieRepeats(db);
        for (int i = 0; i < 5; i++)
            offers.insertOne(new Document("_id", "old-" + i).append("title", "Old Game " + i).append("store", FreebieStore.STEAM.id())
                    .append("state", "COMPLETED").append("decidedBy", "owner").append("decidedAt", Date.from(NOW)));
        assertEquals(2, repeats.backfill(2));
        assertEquals(2, repeats.backfill(2));
        assertEquals(1, repeats.backfill(2), "the last one");
        assertEquals(0, repeats.backfill(2), "nothing left to read");
        for (int i = 0; i < 5; i++) assertNotNull(history.find(eq("_id", "old-" + i)).first(), "old-" + i);
    }
}
