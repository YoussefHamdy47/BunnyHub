package org.bunnys.bunnynexus.settings;

import org.bson.Document;
import org.bunnys.bunnynexus.freebies.LocalReplicaSet;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

/** Sections 6.4 and 16: WebAudit's indexes, 180-day TTL, last-10 order and stored fields against a real mongod. */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class WebAuditIT {
    LocalReplicaSet replica;

    @BeforeAll void start() throws Exception { replica = new LocalReplicaSet(); }
    @AfterAll void stop() { if (replica != null) replica.close(); }

    @Test void theLastTenChangesNewestFirstWithNoIpOrToken() {
        var collection = replica.client.getDatabase("webaudit_it_" + UUID.randomUUID().toString().replace("-", "")).getCollection(WebAudit.COLLECTION);
        WebAudit.ensureIndexes(collection);
        WebAudit.ensureIndexes(collection);
        var log = WebAudit.mongo(collection);
        Instant at = Instant.parse("2026-12-01T12:00:00Z");
        for (int i = 0; i < 12; i++)
            log.record("100000000000000001", new WebAudit.Change(at.plus(Duration.ofMinutes(i)), "300000000000000001", "Bunny", "free-games.save", "change " + i));
        log.record("100000000000000002", new WebAudit.Change(at, "300000000000000001", "Bunny", "deals-board.off", "x".repeat(400)));

        var recent = log.recent("100000000000000001");
        assertEquals(WebAudit.SHOWN, recent.size());
        assertEquals("change 11", recent.getFirst().summary());
        assertEquals("change 2", recent.getLast().summary());
        assertEquals(WebAudit.MAX_SUMMARY, log.recent("100000000000000002").getFirst().summary().length(), "long summaries are cut");

        Document stored = collection.find().first();
        assertEquals(Set.of("_id", "guildId", "userId", "name", "action", "summary", "at"), stored.keySet());

        List<Document> indexes = collection.listIndexes().into(new ArrayList<>());
        Document ttl = indexes.stream().filter(i -> "ttl_at".equals(i.getString("name"))).findFirst().orElseThrow();
        assertEquals(WebAudit.KEEP.toSeconds(), ((Number) ttl.get("expireAfterSeconds")).longValue());
        assertTrue(indexes.stream().anyMatch(i -> "guild_at".equals(i.getString("name"))));
    }
}
