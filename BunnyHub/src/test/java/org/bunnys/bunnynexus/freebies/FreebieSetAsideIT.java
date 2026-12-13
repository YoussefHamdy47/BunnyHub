package org.bunnys.bunnynexus.freebies;

import com.mongodb.client.MongoCollection;
import com.mongodb.client.MongoDatabase;
import org.bson.Document;
import org.junit.jupiter.api.*;

import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.*;
import java.util.*;

import static com.mongodb.client.model.Filters.eq;
import static com.mongodb.client.model.Updates.*;
import static org.junit.jupiter.api.Assertions.*;

/**
 * An offer never disappears silently: a report either reaches a review card (its own, a question card, or the card of
 * the live offer it joins) or the log says why, once. The first test is the Mafia Hotel case: a GamerPower giveaway
 * that dropped off the feed for two polls before its review card was posted was expired with no card and no log, and
 * every later sighting was taken as "already known".
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class FreebieSetAsideIT {
    LocalReplicaSet replica;
    MongoDatabase db;
    FreebieRepository repository;
    MongoCollection<Document> offers;
    final Instant now = EpicIntakeTest.NOW;
    final List<String> logged = new ArrayList<>();

    @BeforeAll void start() throws Exception { replica = new LocalReplicaSet(); }
    @AfterAll void stop() {
        FreebieSetAside.log = org.bunnys.utils.BunnyLog::warning;
        if (replica != null) replica.close();
    }
    @BeforeEach void fresh() {
        db = replica.client.getDatabase("set_aside_" + UUID.randomUUID().toString().replace("-", ""));
        repository = new FreebieRepository(db); repository.installIndexes(); offers = db.getCollection(FreebieRepository.OFFERS);
        logged.clear(); FreebieSetAside.forget(); FreebieSetAside.log = logged::add;
    }

    FreebieFeed.Candidate epic() throws Exception { return EpicIntakeTest.candidate(); }

    /** GamerPower's report of the same Epic game, giveaway 3825. {@code epicPage}: its link resolved to the Epic page. */
    FreebieFeed.Candidate gamerPower(boolean epicPage) throws Exception {
        var e = epic();
        var c = new FreebieFeed.Candidate(FreebieFeed.Provider.GAMERPOWER, "3825", e.store(), e.platforms(), e.title(),
                "description", "claim", Optional.empty(), Optional.empty(), URI.create("https://www.gamerpower.com/open/mafia-hotel"),
                URI.create("https://www.gamerpower.com/mafia-hotel"), Optional.empty(), e.endsAt(), "Not specified by source");
        return epicPage ? c.withStorePage(URI.create("https://store.epicgames.com/en-US/p/" + e.productSlug().orElseThrow())) : c;
    }

    /** What FreebieSystem.ended does to a pending offer the feed stopped listing (a complete feed, missing twice). */
    void droppedOffTheFeedBeforeReview(String id) {
        repository.markMissing(Set.of());
        var gone = repository.markMissing(Set.of());
        assertEquals(List.of(id), gone.stream().map(FreebieOffer::id).toList());
        repository.transition(id, FreebieOffer.State.PENDING, FreebieOffer.State.EXPIRED, null, now);
    }

    String state(String id) { return offers.find(eq("_id", id)).first().getString("state"); }

    @Test void aGiveawayThatDroppedOffTheFeedBeforeReviewGoesBackToReviewWhenListedAgain() throws Exception {
        assertTrue(repository.recordSeen(gamerPower(false), now));
        droppedOffTheFeedBeforeReview("gamerpower:3825");
        assertEquals("EXPIRED", state("gamerpower:3825"));

        assertTrue(repository.recordSeen(gamerPower(false), now), "listed again: counted as new for review");
        assertEquals("PENDING", state("gamerpower:3825"));
        var claim = repository.reviews().claim(now);
        assertEquals(Optional.of("gamerpower:3825"), claim.map(c -> c.offer().id()), "its review card is posted");
        assertTrue(logged.stream().anyMatch(l -> l.contains("Back in review") && l.contains("gamerpower:3825")), logged.toString());

        assertFalse(repository.recordSeen(gamerPower(false), now), "seen again while in review: nothing new");
    }

    @Test void aGiveawayTheOwnerHadAlreadyDecidedStaysDecidedAndIsLoggedOnce() throws Exception {
        for (String state : List.of("REJECTED", "STOPPED")) {
            fresh();
            repository.recordSeen(gamerPower(false), now);
            offers.updateOne(eq("_id", "gamerpower:3825"), combine(set("state", state), set("decidedBy", "owner"), set("stoppedByOwner", true)));
            assertFalse(repository.recordSeen(gamerPower(false), now));
            assertFalse(repository.recordSeen(gamerPower(false), now));
            assertEquals(state, state("gamerpower:3825"));
            assertEquals(1, logged.size(), "once per offer and reason, not once per poll: " + logged);
            assertTrue(logged.getFirst().startsWith("[Freebies] Set aside, no review card: ") && logged.getFirst().contains("gamerpower:3825"), logged.getFirst());
        }
    }

    @Test void aGiveawayListedAfterItsEndIsLoggedNotReopened() throws Exception {
        repository.recordSeen(gamerPower(false), now);
        repository.transition("gamerpower:3825", FreebieOffer.State.PENDING, FreebieOffer.State.EXPIRED, null, now);
        Instant later = epic().endsAt().orElseThrow().plusSeconds(60);
        assertFalse(repository.recordSeen(gamerPower(false), later));
        assertEquals("EXPIRED", state("gamerpower:3825"));
        assertTrue(logged.getFirst().contains("after its end date"), logged.toString());
    }

    @Test void aPurgedRecordListedAgainIsLogged() throws Exception {
        repository.recordSeen(gamerPower(false), now);
        offers.updateOne(eq("_id", "gamerpower:3825"), set("state", "PURGED"));
        assertFalse(repository.recordSeen(gamerPower(false), now));
        assertTrue(logged.getFirst().contains("purged"), logged.toString());
    }

    @Test void aReportOfTheSameEpicPageAsAnExpiredOfferAsksTheOwnerInsteadOfJoiningSilently() throws Exception {
        assertTrue(gamerPower(true).productSlug().isPresent());
        repository.recordSeen(epic(), now);
        String epicId = offers.find().first().getString("_id");
        offers.updateOne(eq("_id", epicId), set("state", "EXPIRED"));
        assertFalse(repository.recordSeen(gamerPower(true), now));
        var parent = offers.find(eq("_id", epicId)).first();
        assertFalse(parent.getList("sourceQuestionsPending", String.class, List.of()).isEmpty(),
                "an owner question card is due, so the report is not set aside without a card");
        assertEquals(1, repository.sources().unannounced(5).size());
    }

    @Test void aReportOfTheSameEpicPageAsALiveOfferStillJoinsIt() throws Exception {
        repository.recordSeen(epic(), now);
        assertFalse(repository.recordSeen(gamerPower(true), now));
        var parent = offers.find().first();
        assertTrue(parent.getList("sourceAliases", String.class).contains("gamerpower:3825"), "joined the live offer and its card");
        assertTrue(parent.getList("sourceQuestionsPending", String.class, List.of()).isEmpty());
        assertTrue(logged.isEmpty());
    }

    @Test void listingsThatAreNotGamesAreLoggedOnceByIdAndKind() throws Exception {
        String row;
        try (var stream = getClass().getResourceAsStream("/gamerpower/candidate.json")) {
            row = new String(stream.readAllBytes(), StandardCharsets.UTF_8).strip();
        }
        row = row.substring(1, row.length() - 1);
        String dlc = row.replace("\"id\": 123", "\"id\": 777").replace("\"Game\"", "\"DLC\"");
        byte[] body = ("[" + row + "," + dlc + "]").getBytes(StandardCharsets.UTF_8);
        var intake = new GamerPowerIntake();
        assertEquals(1, intake.decode(200, body, now).candidates().size());
        intake.decode(200, body, now);
        assertEquals(List.of("[Freebies] Set aside, no review card: GamerPower 1 listing(s) that are not games: 777 (DLC)"), logged);
    }
}
