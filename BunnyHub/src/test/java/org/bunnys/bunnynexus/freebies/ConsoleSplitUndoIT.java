package org.bunnys.bunnynexus.freebies;

import com.mongodb.client.MongoDatabase;
import org.bson.Document;
import org.junit.jupiter.api.*;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.TimeUnit;

import static com.mongodb.client.model.Filters.eq;
import static org.junit.jupiter.api.Assertions.*;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/**
 * Release check 2026-12, rollback: after the Console split ran, scripts/release/console-split-undo.js (mongosh) turns
 * the data back into what the code on main before the release reads correctly. That code knows only these store ids and
 * DM codes; any other store id it reads as the "Other" launcher, any other DM code it drops.
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class ConsoleSplitUndoIT {
    static final Set<String> OLD_STORES = Set.of("epic", "steam", "gog", "ubisoft", "ea", "battlenet", "itchio", "drm-free",
            "playstation", "xbox", "switch", "psplus", "gamepass", "console-items", "android", "ios", "other");
    static final Set<String> OLD_DM_CODES = Set.of("m", "i", "c", "p");
    static final Path SCRIPT = Path.of("scripts", "release", "console-split-undo.js");
    static final String ALL = ConsoleSplitIT.ALL, ONLY_XBOX = ConsoleSplitIT.ONLY_XBOX, PS_ONLY = ConsoleSplitIT.PS_ONLY;
    static final String CH_ALL = ConsoleSplitIT.CH_ALL, CH_XBOX = ConsoleSplitIT.CH_XBOX, CH_PS = ConsoleSplitIT.CH_PS;
    final Instant now = Instant.parse("2026-12-07T12:00:00Z");
    LocalReplicaSet replica;
    MongoDatabase db;
    String mongosh;

    @BeforeAll void start() throws Exception {
        mongosh = mongosh();
        assumeTrue(mongosh != null, "mongosh not found (set -Dbunny.test.mongosh)");
        assumeTrue(Files.isRegularFile(SCRIPT), "the undo script is not in this checkout");
        replica = new LocalReplicaSet();
    }
    @AfterAll void stop() { if (replica != null) replica.close(); }

    @BeforeEach void seed() {
        db = replica.client.getDatabase("undo_it_" + UUID.randomUUID().toString().replace("-", "").substring(0, 20));
        var subs = db.getCollection(FreebieSubscriptions.COLLECTION);
        subs.insertMany(List.of(ConsoleSplitIT.row(ALL, CH_ALL, FreebieStore.CONSOLE_ITEMS, "300000000000000001"),
                ConsoleSplitIT.row(ALL, CH_ALL, FreebieStore.PS_PLUS, "300000000000000001"),
                ConsoleSplitIT.row(ALL, CH_ALL, FreebieStore.GAME_PASS, "300000000000000001"),
                ConsoleSplitIT.row(ALL, CH_ALL, FreebieStore.PLAYSTATION, "300000000000000001"),
                ConsoleSplitIT.row(ALL, CH_ALL, FreebieStore.EPIC, null),
                ConsoleSplitIT.row(ONLY_XBOX, CH_XBOX, FreebieStore.GAME_PASS, null),
                ConsoleSplitIT.row(PS_ONLY, CH_PS, FreebieStore.PS_PLUS, "300000000000000003")));
        db.getCollection(FreebieDmSubscribers.COLLECTION).insertMany(List.of(
                new Document("_id", "400000000000000001").append("state", "ACTIVE").append("sections", List.of("m", "c")).append("rev", "old"),
                new Document("_id", "400000000000000002").append("state", "ACTIVE").append("sections", List.of("i")).append("rev", "keep"),
                new Document("_id", "400000000000000003").append("state", "ACTIVE").append("sections", List.of("c", "p")).append("rev", "old")));
        db.getCollection("DealBoards").insertOne(new Document("_id", ALL).append("pingRole", "500000000000000001"));
    }

    Map<String, Document> rows() {
        Map<String, Document> out = new TreeMap<>();
        for (Document d : db.getCollection(FreebieSubscriptions.COLLECTION).find()) out.put(d.getString("_id"), d);
        return out;
    }

    List<String> sections(String user) {
        return db.getCollection(FreebieDmSubscribers.COLLECTION).find(eq("_id", user)).first().getList("sections", String.class);
    }

    /** What the old code acts on: store, role and reminders of each row, by id. */
    static Map<String, List<Object>> meaning(Map<String, Document> rows) {
        Map<String, List<Object>> out = new TreeMap<>();
        rows.forEach((id, d) -> out.put(id, Arrays.asList(d.getString("guildId"), d.getString("channelId"), d.getString("store"),
                d.getString("roleId"), d.get("reminderHours"), d.get("reminderPing"))));
        return out;
    }

    void assertOldCodeReadsEverything() {
        for (Document d : rows().values()) assertTrue(OLD_STORES.contains(d.getString("store")), "unknown to the old code: " + d.getString("store"));
        for (Document d : db.getCollection(FreebieDmSubscribers.COLLECTION).find())
            assertTrue(OLD_DM_CODES.containsAll(d.getList("sections", String.class)), "unknown DM code in " + d.getList("sections", String.class));
    }

    @Test void undoAfterTheSplitGivesTheOldCodeItsDataBack() throws Exception {
        var before = meaning(rows());
        ConsoleSplit.run(db, false, now);
        assertFalse(rows().values().stream().allMatch(d -> OLD_STORES.contains(d.getString("store"))), "the split wrote new store ids");

        var dry = undo(false);
        assertTrue(dry.contains("DRY RUN"), dry);
        assertTrue(dry.contains("\"dmRowsWithConsoles\":2"), dry);
        assertTrue(db.getCollection(ConsoleSplit.FLAG_COLLECTION).countDocuments(eq("_id", ConsoleSplit.FLAG_ID)) == 1, "a dry run writes nothing");

        for (int run = 0; run < 2; run++) assertTrue(undo(true).contains("APPLIED"));
        assertOldCodeReadsEverything();
        assertEquals(before, meaning(rows()), "every row the old code had, with the same channel, role and reminders; nothing else");
        assertEquals(List.of("m", "c"), sections("400000000000000001"));
        assertEquals(List.of("i"), sections("400000000000000002"));
        assertEquals(List.of("c", "p"), sections("400000000000000003"));
        assertEquals(0, db.getCollection(ConsoleSplit.FLAG_COLLECTION).countDocuments(eq("_id", ConsoleSplit.FLAG_ID)));

        // Forward again later: the split runs once more and gives the same result as the first time.
        ConsoleSplit.run(db, false, now);
        assertTrue(rows().containsKey(FreebieSubscriptions.id(ALL, CH_ALL, FreebieStore.XBOX_ITEMS)));
        assertEquals(List.of("m", "s", "x", "n"), sections("400000000000000001"));
    }

    @Test void choicesMadeOnTheNewCodeBecomeTheNearestOldOnes() throws Exception {
        ConsoleSplit.run(db, false, now);
        var subs = db.getCollection(FreebieSubscriptions.COLLECTION);
        // While the new code ran: in-game items only for Xbox in a new channel, Leaving Game Pass, and a DM follower
        // who unticked Xbox.
        subs.insertOne(ConsoleSplitIT.row(ONLY_XBOX, CH_XBOX, FreebieStore.XBOX_ITEMS, "300000000000000009"));
        subs.insertOne(ConsoleSplitIT.row(ONLY_XBOX, CH_XBOX, FreebieStore.GAME_PASS_LEAVING, null));
        db.getCollection(FreebieDmSubscribers.COLLECTION).updateOne(eq("_id", "400000000000000003"),
                new Document("$set", new Document("sections", List.of("s", "n", "p"))));

        undo(true);
        assertOldCodeReadsEverything();
        var items = rows().get(FreebieSubscriptions.id(ONLY_XBOX, CH_XBOX, FreebieStore.CONSOLE_ITEMS));
        assertNotNull(items, "the old code's one in-game items choice, in that channel");
        assertEquals("300000000000000009", items.getString("roleId"));
        assertFalse(rows().containsKey(FreebieSubscriptions.id(ONLY_XBOX, CH_XBOX, FreebieStore.GAME_PASS_LEAVING)));
        assertEquals(List.of("c", "p"), sections("400000000000000003"), "any console is the old Console");
    }

    @Test void anUndoThatStoppedHalfwayIsFinishedByRunningItAgain() throws Exception {
        ConsoleSplit.run(db, false, now);
        var subs = db.getCollection(FreebieSubscriptions.COLLECTION);
        // As if the first run stopped after one row: the old row is back, the PlayStation one gone, Xbox and Switch still there.
        subs.insertOne(ConsoleSplitIT.row(ALL, CH_ALL, FreebieStore.CONSOLE_ITEMS, "300000000000000001"));
        subs.deleteOne(eq("_id", FreebieSubscriptions.id(ALL, CH_ALL, FreebieStore.PS_ITEMS)));

        undo(true);
        assertOldCodeReadsEverything();
        assertEquals(1, subs.countDocuments(eq("store", FreebieStore.CONSOLE_ITEMS.id())));
        assertEquals("300000000000000001", rows().get(FreebieSubscriptions.id(ALL, CH_ALL, FreebieStore.CONSOLE_ITEMS)).getString("roleId"));
    }

    /** The owner's production count script: counts what the first start will do and writes nothing at all. */
    @Test void theCountScriptOnlyCounts() throws Exception {
        Path counts = SCRIPT.resolveSibling("production-counts.js");
        String before = snapshot();
        var out = run(List.of(mongosh, replica.uri, "--quiet", "--eval", "var DB_NAME='" + db.getName() + "'", "--file",
                counts.toAbsolutePath().toString()));
        assertEquals(0, out.exit(), out.text());
        var report = Document.parse(out.text().strip().lines().reduce((a, b) -> b).orElseThrow());
        var split = report.get("consoleSplit", Document.class);
        assertEquals(1, split.getInteger("inGameItemsRows"));
        assertEquals(2, split.getInteger("psPlusRows"));
        assertEquals(2, split.getInteger("dmRowsWithConsole"));
        assertEquals(1, split.getInteger("dealBoardsWithPingRole"));
        assertEquals(3, report.get("sweep", Document.class).getInteger("serversWithRecords"));
        assertEquals(before, snapshot(), "nothing written");
        assertFalse(out.text().contains("300000000000000001"), "counts only, no ids");
        assertEquals(List.of(FreebieSubscriptions.COLLECTION, FreebieDmSubscribers.COLLECTION, "DealBoards").stream().sorted().toList(),
                db.listCollectionNames().into(new ArrayList<>()).stream().sorted().toList(), "no collection created");
    }

    String snapshot() {
        var text = new StringBuilder();
        for (String name : db.listCollectionNames().into(new TreeSet<>()))
            for (Document d : db.getCollection(name).find().sort(new Document("_id", 1))) text.append(name).append(d.toJson()).append('\n');
        return text.toString();
    }

    @Test void itRefusesWithoutADatabaseName() throws Exception {
        var out = run(List.of(mongosh, replica.uri, "--quiet", "--file", SCRIPT.toAbsolutePath().toString()));
        assertNotEquals(0, out.exit());
        assertTrue(out.text().contains("Set the database first"), out.text());
    }

    String undo(boolean apply) throws Exception {
        var out = run(List.of(mongosh, replica.uri, "--quiet", "--eval",
                "var DB_NAME='" + db.getName() + "'" + (apply ? ", APPLY=true" : ""), "--file", SCRIPT.toAbsolutePath().toString()));
        assertEquals(0, out.exit(), out.text());
        return out.text();
    }

    record Out(int exit, String text) {}

    static Out run(List<String> command) throws IOException, InterruptedException {
        var process = new ProcessBuilder(command).redirectErrorStream(true).start();
        byte[] text = process.getInputStream().readAllBytes();
        assertTrue(process.waitFor(60, TimeUnit.SECONDS), "mongosh finished");
        return new Out(process.exitValue(), new String(text, StandardCharsets.UTF_8));
    }

    static String mongosh() {
        String configured = System.getProperty("bunny.test.mongosh");
        if (configured != null) return Files.isRegularFile(Path.of(configured)) ? configured : null;
        for (String dir : System.getenv().getOrDefault("PATH", "").split(java.io.File.pathSeparator))
            for (String name : List.of("mongosh.exe", "mongosh"))
                if (!dir.isBlank() && Files.isRegularFile(Path.of(dir, name))) return Path.of(dir, name).toString();
        return null;
    }
}
