package org.bunnys.bunnynexus.freebies;

import com.mongodb.client.MongoDatabase;
import org.bson.Document;
import org.junit.jupiter.api.*;

import java.time.Duration;
import java.time.Instant;
import java.util.*;

import static org.junit.jupiter.api.Assertions.*;

/** Real MongoDB: a Leaving wave or a PS Plus month reaches each person once, and only those who ticked it. */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class FreebieDmNewsIT {
    final Instant now = Instant.parse("2026-12-05T12:00:00Z");
    LocalReplicaSet replica;
    FreebieRepository repository;

    @BeforeAll void start() throws Exception { replica = new LocalReplicaSet(); }
    @AfterAll void stop() { if (replica != null) replica.close(); }

    @BeforeEach void fresh() {
        MongoDatabase db = replica.client.getDatabase("dmnews_it_" + UUID.randomUUID().toString().replace("-", ""));
        repository = new FreebieRepository(db);
        repository.installIndexes();
        db.getCollection(FreebieDmSubscribers.COLLECTION).insertMany(List.of(
                person("400000000000000001", List.of("x"), List.of("gamepass-leaving")),
                person("400000000000000002", List.of("x"), List.of()),
                person("400000000000000003", List.of("c"), List.of()),
                person("400000000000000004", List.of("m"), List.of("psplus-monthly"))));
    }

    Document person(String id, List<String> sections, List<String> extras) {
        return new Document("_id", id).append("state", "ACTIVE").append("sections", sections).append("extras", extras)
                .append("sub", "sub-" + id).append("slot", Integer.parseInt(id.substring(id.length() - 1))).append("rev", "r").append("activatedAt", Date.from(now.minus(Duration.ofDays(1))));
    }

    List<String> users(List<FreebieDmSubscribers.Follower> followers) { return followers.stream().map(FreebieDmSubscribers.Follower::userId).toList(); }

    @Test void aLeavingWaveIsQueuedOnceAndOnlyForThoseWhoTickedIt() {
        var followers = repository.dmSubscribers().following(FreebieDmNews.Extra.GAME_PASS_LEAVING);
        assertEquals(List.of("400000000000000001"), users(followers), "Xbox alone is not the Leaving alert");
        String id = FreebieDmNews.extraId(FreebieDmNews.Extra.GAME_PASS_LEAVING, "wave1");
        assertEquals(1, repository.dmJobs().plan(id, followers, now));
        assertEquals(0, repository.dmJobs().plan(id, followers, now.plusSeconds(900)), "the same wave seen again is not sent again");
        assertEquals(1, repository.dmJobs().plan(FreebieDmNews.extraId(FreebieDmNews.Extra.GAME_PASS_LEAVING, "wave2"), followers, now),
                "a new wave is a new DM");
    }

    @Test void thePsPlusMonthIsQueuedOnce() {
        var followers = repository.dmSubscribers().following(FreebieDmNews.Extra.PS_PLUS_MONTHLY);
        assertEquals(List.of("400000000000000004"), users(followers), "an extra works without its console section");
        String month = FreebieDmNews.extraId(FreebieDmNews.Extra.PS_PLUS_MONTHLY, "2026-12");
        assertEquals(1, repository.dmJobs().plan(month, followers, now));
        assertEquals(0, repository.dmJobs().plan(month, followers, now));
    }

    @Test void switchNewsReachesSwitchFollowersIncludingOldConsoleOnes() {
        assertEquals(List.of("400000000000000003"), users(repository.dmSubscribers().following(FreebieSection.SWITCH)),
                "an unmigrated Console setting still counts as Switch");
        assertEquals(List.of("400000000000000001", "400000000000000002", "400000000000000003"),
                users(repository.dmSubscribers().following(FreebieSection.XBOX)));
    }

    @Test void newsDataIsRecordedOnce() {
        var store = repository.dmNews();
        var first = new FreebieDmNews.News(FreebieDmNews.switchId("abc"), Optional.empty(), FreebieSection.SWITCH, true, now.plus(Duration.ofDays(3)), "switch", "abc");
        store.create(first, now);
        store.create(new FreebieDmNews.News(first.id(), Optional.empty(), FreebieSection.SWITCH, false, now.plus(Duration.ofDays(9)), "switch", "other"), now);
        var saved = store.find(first.id()).orElseThrow();
        assertTrue(saved.counted());
        assertEquals("abc", saved.ref());
    }
}
