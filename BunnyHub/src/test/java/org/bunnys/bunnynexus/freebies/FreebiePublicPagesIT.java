package org.bunnys.bunnynexus.freebies;

import com.mongodb.client.MongoCollection;
import com.mongodb.client.model.Filters;
import com.mongodb.client.model.Updates;
import org.bson.Document;
import org.junit.jupiter.api.*;

import java.time.Instant;
import java.util.*;

import static org.junit.jupiter.api.Assertions.*;

/** Contract v6 storage: page IDs given once and never changed, clashes, which offers have a page, and goneAt. */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class FreebiePublicPagesIT {
    LocalReplicaSet replica;
    FreebieRepository repository;
    MongoCollection<Document> offers;
    final Instant now = Instant.parse("2026-09-25T12:00:00Z");

    @BeforeAll void start() throws Exception { replica = new LocalReplicaSet(); }
    @AfterAll void stop() { if (replica != null) replica.close(); }
    @BeforeEach void fresh() {
        var db = replica.client.getDatabase("pages_it_" + UUID.randomUUID().toString().replace("-", ""));
        repository = new FreebieRepository(db);
        repository.installIndexes();
        offers = db.getCollection(FreebieRepository.OFFERS);
    }

    private String approved(String id) {
        assertTrue(repository.recordSeen(FreebieRepositoryIT.candidate(id, "PC, Epic Games Store"), now));
        repository.transition(FreebieOffer.idFor(id), FreebieOffer.State.PENDING, FreebieOffer.State.APPROVED, "333644367539470337", now).orElseThrow();
        return FreebieOffer.idFor(id);
    }

    private String publicId(String offerId) { return offers.find(Filters.eq("_id", offerId)).first().getString("publicId"); }

    @Test void approvedOffersGetAnIdOnceAndKeepIt() {
        String a = approved("1");
        assertTrue(repository.recordSeen(FreebieRepositoryIT.candidate("2", "PC, Steam"), now)); // pending: no page
        assertEquals(1, repository.assignPublicIds(200));
        assertEquals(PublicIds.candidate(a, 0), publicId(a));
        assertNull(publicId(FreebieOffer.idFor("2")));
        // The name changes; the ID doesn't, and a second pass gives nothing.
        offers.updateOne(Filters.eq("_id", a), Updates.set("title", "Renamed"));
        assertEquals(0, repository.assignPublicIds(200));
        assertEquals(PublicIds.candidate(a, 0), publicId(a));
        assertEquals(List.of(PublicIds.candidate(a, 0)), repository.livePublic(now, 50, false).stream().map(p -> p.publicId().orElseThrow()).toList());
    }

    @Test void aClashTakesTheNextDistinctValue() {
        String a = approved("1");
        // Another offer already holds the first candidate.
        offers.updateOne(Filters.eq("_id", approved("2")), Updates.set("publicId", PublicIds.candidate(a, 0)));
        assertEquals(1, repository.assignPublicIds(200));
        assertEquals(PublicIds.candidate(a, 1), publicId(a));
        assertNotEquals(publicId(a), publicId(FreebieOffer.idFor("2")));
    }

    @Test void onlyOwnerApprovedNotStoppedOffersHaveAPageEvenAfterTheyEnd() {
        String a = approved("1");
        repository.assignPublicIds(200);
        String id = publicId(a);
        assertTrue(repository.publicPage(id, now, false).isPresent());
        assertTrue(repository.publicPage("aaaaaaaaaa", now, false).isEmpty());
        assertTrue(repository.publicPage("../x", now, false).isEmpty());
        // Ended: the page stays.
        offers.updateOne(Filters.eq("_id", a), Updates.combine(Updates.set("gone", true), Updates.set("goneAt", Date.from(now))));
        var ended = repository.publicPage(id, now, false).orElseThrow();
        assertTrue(ended.offer().ended(now));
        assertEquals(Optional.of(now), ended.goneAt());
        // Stopped by the owner, pending again, or with no owner decision: gone.
        offers.updateOne(Filters.eq("_id", a), Updates.set("stoppedByOwner", true));
        assertTrue(repository.publicPage(id, now, false).isEmpty());
        offers.updateOne(Filters.eq("_id", a), Updates.combine(Updates.unset("stoppedByOwner"), Updates.unset("decidedBy")));
        assertTrue(repository.publicPage(id, now, false).isEmpty());
        offers.updateOne(Filters.eq("_id", a), Updates.combine(Updates.set("decidedBy", "333644367539470337"), Updates.set("state", "PENDING")));
        assertTrue(repository.publicPage(id, now, false).isEmpty());
        offers.updateOne(Filters.eq("_id", a), Updates.set("state", FreebieRetention.PURGED));
        assertTrue(repository.publicPage(id, now, false).isEmpty());
    }

    @Test void goneAtIsRecordedWithGoneAndClearedWhenSeenAgain() {
        String a = approved("1");
        assertTrue(repository.markMissing(Set.of()).isEmpty());
        assertEquals(1, repository.markMissing(Set.of()).size());
        var doc = offers.find(Filters.eq("_id", a)).first();
        assertTrue(doc.getBoolean("gone"));
        assertNotNull(doc.getDate("goneAt"));
        repository.recordSeen(FreebieRepositoryIT.candidate("1", "PC, Epic Games Store"), now);
        doc = offers.find(Filters.eq("_id", a)).first();
        assertFalse(doc.getBoolean("gone"));
        assertFalse(doc.containsKey("goneAt"));
    }
}
