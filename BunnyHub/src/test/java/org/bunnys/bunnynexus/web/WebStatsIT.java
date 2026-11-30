package org.bunnys.bunnynexus.web;

import com.mongodb.client.MongoCollection;
import org.bson.Document;
import org.bunnys.bunnynexus.freebies.LocalReplicaSet;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

/** Section 13: WebStats writes, index and TTL against a real mongod. */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class WebStatsIT {
    LocalReplicaSet replica;

    @BeforeAll void start() throws Exception { replica = new LocalReplicaSet(); }
    @AfterAll void stop() { if (replica != null) replica.close(); }

    @Test void countsAreAddedAndExpireAfter400Days() {
        MongoCollection<Document> collection = replica.client.getDatabase("webstats_it_" + UUID.randomUUID().toString().replace("-", ""))
                .getCollection(WebStats.COLLECTION);
        WebStats.ensureIndexes(collection);
        WebStats.ensureIndexes(collection);
        var stats = new WebStats(new MutableClock(Instant.parse("2026-11-28T12:34:00Z")));
        var sink = WebStats.mongo(collection);
        stats.accept(new Pipeline.Outcome(Router.RouteClass.PAGE, "/free-games", "/free-games",
                java.util.Map.of("ref", List.of("discord")), 200, 1, false));
        stats.click("free", "epic");
        stats.flush(sink);
        stats.accept(new Pipeline.Outcome(Router.RouteClass.PAGE, "/free-games", "/free-games", java.util.Map.of(), 304, 1, false));
        stats.flush(sink);

        Document page = collection.find(new Document("_id", "2026-11-28T12|/free-games")).first();
        assertNotNull(page);
        assertEquals(2L, ((Number) page.get("views")).longValue());
        assertEquals(1L, ((Number) page.get("refs", Document.class).get("discord")).longValue());
        assertEquals(Instant.parse("2026-11-28T12:00:00Z"), page.getDate("at").toInstant());
        Document click = collection.find(new Document("_id", "2026-11-28T12|/go/free/epic")).first();
        assertEquals(1L, ((Number) click.get("clicks")).longValue());
        assertNull(page.get("ip"));

        List<Document> indexes = collection.listIndexes().into(new ArrayList<>());
        Document ttl = indexes.stream().filter(i -> "ttl_at".equals(i.getString("name"))).findFirst().orElseThrow();
        assertEquals(WebStats.RETENTION.toSeconds(), ((Number) ttl.get("expireAfterSeconds")).longValue());
    }
}
