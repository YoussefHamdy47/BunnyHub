package org.bunnys.bunnynexus.accounts;

import com.mongodb.client.MongoCollection;
import org.bson.Document;
import org.bunnys.bunnynexus.freebies.LocalReplicaSet;
import org.junit.jupiter.api.*;

import java.time.*;
import java.util.*;

import static org.junit.jupiter.api.Assertions.*;

/** Section 16: WebSessions against a real mongod: TTL index, hash-only storage, idle and absolute expiry, logout everywhere. */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class WebSessionsIT {
    LocalReplicaSet replica;

    @BeforeAll void start() throws Exception { replica = new LocalReplicaSet(); }
    @AfterAll void stop() { if (replica != null) replica.close(); }

    static final class Moving extends Clock {
        Instant now = Instant.parse("2026-12-01T12:00:00Z");
        @Override public ZoneId getZone() { return ZoneOffset.UTC; }
        @Override public Clock withZone(ZoneId zone) { return this; }
        @Override public Instant instant() { return now; }
    }

    MongoCollection<Document> collection() {
        var c = replica.client.getDatabase("websessions_it_" + UUID.randomUUID().toString().replace("-", "")).getCollection(WebSessions.COLLECTION);
        WebSessions.ensureIndexes(c);
        WebSessions.ensureIndexes(c);
        return c;
    }

    static final List<WebSessions.GuildRef> GUILDS = List.of(new WebSessions.GuildRef("100000000000000001", "Test", Optional.empty(), true));

    @Test void permissionIsStoredAndOlderSessionsShowManageServer() {
        var c = collection();
        var clock = new Moving();
        var created = new WebSessions(c, clock).create("1", "Bunny", Optional.empty(), List.of(
                new WebSessions.GuildRef("100000000000000001", "Owned", Optional.empty(), true, WebSessions.Permission.OWNER),
                new WebSessions.GuildRef("100000000000000002", "Admin", Optional.empty(), false, WebSessions.Permission.ADMINISTRATOR)));
        java.util.function.Supplier<List<String>> read = () -> new WebSessions(c, clock).find(created.token()).orElseThrow()
                .guilds().stream().map(g -> g.permission().id()).toList();
        assertEquals(List.of("owner", "administrator"), read.get());
        c.updateMany(new Document(), new Document("$unset", new Document("guilds.$[].permission", "")));
        assertEquals(List.of("owner", "manage_server"), read.get(), "a session from before v3 stays logged in");
    }

    @Test void indexesAndHashOnlyStorage() {
        var c = collection();
        var clock = new Moving();
        var created = new WebSessions(c, clock).create("1", "Bunny", Optional.empty(), GUILDS);
        Document ttl = c.listIndexes().into(new ArrayList<>()).stream().filter(i -> "ttl_expiresAt".equals(i.getString("name"))).findFirst().orElseThrow();
        assertEquals(0, ((Number) ttl.get("expireAfterSeconds")).intValue());
        assertTrue(c.listIndexes().into(new ArrayList<>()).stream().anyMatch(i -> "userId".equals(i.getString("name"))));
        Document stored = c.find().first();
        assertEquals(WebSessions.hash(created.token()), stored.getString("_id"));
        assertFalse(stored.toJson().contains(created.token()), "the token itself is never stored");
        assertEquals(Date.from(clock.now.plus(WebSessions.IDLE)), stored.getDate("expiresAt"));
    }

    @Test void loginsAreOnlyTheCallersOwnNewestFirstAndCapped() {
        var c = collection();
        var clock = new Moving();
        var store = new WebSessions(c, clock);
        store.create("2", "Someone else", Optional.empty(), GUILDS);
        var oldest = store.create("1", "Bunny", Optional.empty(), GUILDS);
        Instant first = clock.now;
        for (int i = 0; i < WebSessions.LOGINS_SHOWN + 5; i++) {
            clock.now = clock.now.plusSeconds(60);
            store.create("1", "Bunny", Optional.empty(), GUILDS);
        }
        var logins = store.logins("1", WebSessions.hash(oldest.token()));
        assertEquals(WebSessions.LOGINS_SHOWN, logins.size(), "capped");
        assertEquals(logins.stream().sorted(Comparator.comparing(WebSessions.Login::loggedInAt).reversed()).toList(), logins, "newest first");
        assertEquals(clock.now, logins.getFirst().loggedInAt());
        assertEquals(new WebSessions.Login(first, first, true), logins.getLast(), "this browser is always listed, however old");
        assertEquals(1, logins.stream().filter(WebSessions.Login::current).count());
        assertEquals(1, store.logins("2", "nothing").size(), "nobody else's");
        assertEquals(Set.of("loggedInAt", "lastSeen", "current"), new HashSet<>(Arrays.stream(WebSessions.Login.class.getRecordComponents())
                .map(java.lang.reflect.RecordComponent::getName).toList()), "no IDs, tokens or hashes");
        clock.now = clock.now.plus(WebSessions.IDLE).plusSeconds(1);
        assertEquals(List.of(), store.logins("1", WebSessions.hash(oldest.token())), "ended logins aren't listed");
    }

    @Test void idleSessionsEndAfterThreeDays() {
        var clock = new Moving();
        var c = collection();
        var created = new WebSessions(c, clock).create("1", "Bunny", Optional.empty(), GUILDS);
        clock.now = clock.now.plus(WebSessions.IDLE).minusSeconds(1);
        assertTrue(new WebSessions(c, clock).find(created.token()).isPresent(), "just inside the idle window; this use extends it");
        clock.now = clock.now.plus(WebSessions.IDLE);
        assertTrue(new WebSessions(c, clock).find(created.token()).isEmpty(), "three idle days (day 6, before the 7-day end)");
    }

    @Test void noSessionOutlivesSevenDays() {
        var clock = new Moving();
        var c = collection();
        var created = new WebSessions(c, clock).create("1", "Bunny", Optional.empty(), GUILDS);
        for (int day = 1; day < 7; day++) {
            clock.now = clock.now.plus(Duration.ofDays(1));
            assertTrue(new WebSessions(c, clock).find(created.token()).isPresent(), "day " + day);
        }
        clock.now = clock.now.plus(Duration.ofDays(1));
        assertTrue(new WebSessions(c, clock).find(created.token()).isEmpty(), "seven days even when used daily");
        assertTrue(c.find().first().getDate("expiresAt").toInstant().compareTo(Instant.parse("2026-12-08T12:00:00Z")) <= 0,
                "the TTL field never passes the absolute end");
    }

    @Test void seenAtIsWrittenAtMostEveryTenMinutes() {
        var clock = new Moving();
        var c = collection();
        var sessions = new WebSessions(c, clock);
        var created = sessions.create("1", "Bunny", Optional.empty(), GUILDS);
        Date first = c.find().first().getDate("seenAt");
        clock.now = clock.now.plus(Duration.ofMinutes(9));
        new WebSessions(c, clock).find(created.token());
        assertEquals(first, c.find().first().getDate("seenAt"));
        clock.now = clock.now.plus(Duration.ofMinutes(2));
        new WebSessions(c, clock).find(created.token());
        assertNotEquals(first, c.find().first().getDate("seenAt"));
    }

    @Test void logoutAndLogoutEverywhereClearTheCacheToo() {
        var clock = new Moving();
        var c = collection();
        var sessions = new WebSessions(c, clock);
        var a = sessions.create("1", "Bunny", Optional.empty(), GUILDS);
        var b = sessions.create("1", "Bunny", Optional.empty(), GUILDS);
        var other = sessions.create("2", "Someone", Optional.empty(), GUILDS);
        assertTrue(sessions.find(a.token()).isPresent());
        assertTrue(sessions.delete(a.token()));
        assertTrue(sessions.find(a.token()).isEmpty(), "gone at once, though it was cached");
        assertTrue(sessions.find(b.token()).isPresent());
        assertEquals(1, sessions.deleteAll("1"));
        assertTrue(sessions.find(b.token()).isEmpty());
        assertTrue(sessions.find(other.token()).isPresent(), "another user's session stays");
        assertTrue(sessions.find("C".repeat(43)).isEmpty());
        assertTrue(sessions.find("not a token").isEmpty());
    }
}
