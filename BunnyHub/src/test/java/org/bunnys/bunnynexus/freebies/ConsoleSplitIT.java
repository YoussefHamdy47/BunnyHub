package org.bunnys.bunnynexus.freebies;

import com.mongodb.client.MongoDatabase;
import org.bson.Document;
import org.junit.jupiter.api.*;

import java.time.Instant;
import java.util.*;

import static com.mongodb.client.model.Filters.eq;
import static org.junit.jupiter.api.Assertions.*;

/** Real MongoDB: the one-time Console split, dry and real, each run twice. */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class ConsoleSplitIT {
    static final String ALL = "100000000000000001", ONLY_XBOX = "100000000000000002", PS_ONLY = "100000000000000003";
    static final String CH_ALL = "200000000000000001", CH_XBOX = "200000000000000002", CH_PS = "200000000000000003";
    final Instant now = Instant.parse("2026-12-05T12:00:00Z");
    LocalReplicaSet replica;
    MongoDatabase db;

    @BeforeAll void start() throws Exception { replica = new LocalReplicaSet(); }
    @AfterAll void stop() { if (replica != null) replica.close(); }

    @BeforeEach void seed() {
        db = replica.client.getDatabase("split_it_" + UUID.randomUUID().toString().replace("-", ""));
        var subs = db.getCollection(FreebieSubscriptions.COLLECTION);
        // A server with every console post, a server with only Game Pass, a server with only PS Plus.
        subs.insertMany(List.of(row(ALL, CH_ALL, FreebieStore.CONSOLE_ITEMS, "300000000000000001"), row(ALL, CH_ALL, FreebieStore.PS_PLUS, "300000000000000001"),
                row(ALL, CH_ALL, FreebieStore.GAME_PASS, "300000000000000001"), row(ONLY_XBOX, CH_XBOX, FreebieStore.GAME_PASS, null),
                row(PS_ONLY, CH_PS, FreebieStore.PS_PLUS, "300000000000000003")));
        var dms = db.getCollection(FreebieDmSubscribers.COLLECTION);
        dms.insertMany(List.of(new Document("_id", "400000000000000001").append("state", "ACTIVE").append("sections", List.of("m", "c")).append("rev", "old"),
                new Document("_id", "400000000000000002").append("state", "ACTIVE").append("sections", List.of("i")).append("rev", "keep")));
        db.getCollection("DealBoards").insertMany(List.of(new Document("_id", ALL).append("pingRole", "500000000000000001"),
                new Document("_id", ONLY_XBOX).append("pingRole", null)));
    }

    static Document row(String guild, String channel, FreebieStore store, String role) {
        var d = new Document("_id", FreebieSubscriptions.id(guild, channel, store)).append("schemaVersion", 1).append("guildId", guild)
                .append("channelId", channel).append("store", store.id()).append("reminderHours", 6).append("reminderPing", true);
        if (role != null) d.append("roleId", role);
        return d;
    }

    Set<String> stores(String guild) {
        Set<String> out = new TreeSet<>();
        for (Document d : db.getCollection(FreebieSubscriptions.COLLECTION).find(eq("guildId", guild))) out.add(d.getString("store"));
        return out;
    }

    Document dm(String id) { return db.getCollection(FreebieDmSubscribers.COLLECTION).find(eq("_id", id)).first(); }

    @Test void aDryRunCountsTwiceAndWritesNothing() {
        for (int i = 0; i < 2; i++) {
            var report = ConsoleSplit.run(db, true, now);
            assertTrue(report.dry());
            assertFalse(report.alreadyDone());
            assertEquals(1, report.itemRows());
            assertEquals(2, report.psPlusRows());
            assertEquals(1, report.dmRows());
            assertEquals(1, report.dealBoards());
        }
        assertEquals(Set.of("console-items", "psplus", "gamepass"), stores(ALL));
        assertEquals(List.of("m", "c"), dm("400000000000000001").getList("sections", String.class));
        assertEquals("old", dm("400000000000000001").getString("rev"));
        assertEquals(0, db.getCollection(ConsoleSplit.FLAG_COLLECTION).countDocuments());
        assertNull(db.getCollection("DealBoards").find(eq("_id", ALL)).first().get("consoleRoles"));
    }

    @Test void aRealRunSplitsOnceAndTheSecondRunDoesNothing() {
        var first = ConsoleSplit.run(db, false, now);
        assertEquals(3, first.itemRowsAdded());
        assertEquals(2, first.catalogRowsAdded());
        assertEquals(Set.of("ps-items", "xbox-items", "switch-items", "psplus", "psplus-catalog", "gamepass"), stores(ALL));
        // The new rows carry the old channel, role and reminder settings.
        var copied = db.getCollection(FreebieSubscriptions.COLLECTION).find(eq("_id", FreebieSubscriptions.id(ALL, CH_ALL, FreebieStore.XBOX_ITEMS))).first();
        assertEquals("300000000000000001", copied.getString("roleId"));
        assertEquals(6, copied.getInteger("reminderHours"));
        assertTrue(copied.getBoolean("reminderPing"));

        String rev = dm("400000000000000001").getString("rev");
        var second = ConsoleSplit.run(db, false, now.plusSeconds(60));
        assertTrue(second.alreadyDone());
        assertEquals(Set.of("ps-items", "xbox-items", "switch-items", "psplus", "psplus-catalog", "gamepass"), stores(ALL));
        assertEquals(rev, dm("400000000000000001").getString("rev"), "the second run changes nothing");
        assertTrue(ConsoleSplit.run(db, true, now).alreadyDone(), "a dry run after the real one sees it done");
    }

    @Test void serversWithOnlySomeConsolesKeepExactlyThose() {
        ConsoleSplit.run(db, false, now);
        ConsoleSplit.run(db, false, now);
        assertEquals(Set.of("gamepass"), stores(ONLY_XBOX), "no PlayStation or Switch posts, so no new pings");
        assertEquals(Set.of("psplus", "psplus-catalog"), stores(PS_ONLY), "PS Plus keeps its catalog posts, nothing else");
        var catalog = db.getCollection(FreebieSubscriptions.COLLECTION).find(eq("_id", FreebieSubscriptions.id(PS_ONLY, CH_PS, FreebieStore.PS_PLUS_CATALOG))).first();
        assertEquals("300000000000000003", catalog.getString("roleId"), "the same role as the PS Plus row");
    }

    @Test void consoleInDmsBecomesTheThreeConsolesWithANewVersion() {
        ConsoleSplit.run(db, false, now);
        var moved = dm("400000000000000001");
        assertEquals(List.of("m", "s", "x", "n"), moved.getList("sections", String.class));
        assertNotEquals("old", moved.getString("rev"), "a page open on the old settings must reload");
        assertEquals(EnumSet.of(FreebieSection.MAJOR_PC, FreebieSection.PLAYSTATION, FreebieSection.XBOX, FreebieSection.SWITCH),
                FreebieSection.decode(String.join("", moved.getList("sections", String.class))));
        var untouched = dm("400000000000000002");
        assertEquals(List.of("i"), untouched.getList("sections", String.class));
        assertEquals("keep", untouched.getString("rev"));
    }

    @Test void eachConsolesDealRoleStartsAsTheOldRole() {
        ConsoleSplit.run(db, false, now);
        var board = db.getCollection("DealBoards").find(eq("_id", ALL)).first();
        assertEquals(new Document("playstation", "500000000000000001").append("xbox", "500000000000000001").append("nintendo", "500000000000000001"),
                board.get("consoleRoles", Document.class));
        assertNull(db.getCollection("DealBoards").find(eq("_id", ONLY_XBOX)).first().get("consoleRoles"), "no role, nothing to copy");
    }

    /** Release check 2026-12: a split that fails at boot (database unreachable) is retried later in the same process. */
    @Test void aSplitThatFailedAtStartupIsTriedAgainUntilItIsDone() {
        ConsoleSplit.forgetForTests();
        try (var down = com.mongodb.client.MongoClients.create("mongodb://127.0.0.1:1/?serverSelectionTimeoutMS=300&connectTimeoutMS=300")) {
            var unreachable = down.getDatabase("nowhere");
            assertTrue(ConsoleSplit.atStartup(unreachable).isEmpty(), "the boot attempt fails");
            assertFalse(ConsoleSplit.ensure(unreachable), "still not done while the database is away");
            assertEquals(Set.of("console-items", "psplus", "gamepass"), stores(ALL), "nothing changed yet");

            assertTrue(ConsoleSplit.ensure(db), "the retry splits once the database answers");
            assertEquals(Set.of("ps-items", "xbox-items", "switch-items", "psplus", "psplus-catalog", "gamepass"), stores(ALL));
            assertTrue(ConsoleSplit.ensure(unreachable), "once done, the database isn't asked again");
        } finally {
            ConsoleSplit.forgetForTests();
        }
    }
}
