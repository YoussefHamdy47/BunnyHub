package org.bunnys.bunnynexus.accounts;

import com.mongodb.client.MongoDatabase;
import org.bson.Document;
import org.bunnys.bunnynexus.freebies.LocalReplicaSet;
import org.junit.jupiter.api.*;

import java.time.*;
import java.util.*;

import static com.mongodb.client.model.Filters.eq;
import static org.junit.jupiter.api.Assertions.*;

/** Removing a server's records when the bot left it, at once and by the sweep. Test-owned data only. */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class ServerDataIT {
    static final String APP = "300000000000000001", OTHER_APP = "300000000000000002";
    static final String GONE = "123456789012345678", STAYS = "123456789012345679", CHANNEL = "200000000000000001", OTHER_CHANNEL = "200000000000000002";
    LocalReplicaSet replica;
    MongoDatabase db;
    final Instant day = Instant.parse("2026-12-01T12:00:00Z");

    @BeforeAll void start() throws Exception { replica = new LocalReplicaSet(); }
    @AfterAll void stop() { if (replica != null) replica.close(); }

    @BeforeEach void fresh() {
        db = replica.client.getDatabase("serverdata_" + UUID.randomUUID().toString().replace("-", ""));
        fill(GONE, CHANNEL);
        fill(STAYS, OTHER_CHANNEL);
    }

    void fill(String guild, String channel) {
        for (var h : ServerData.HOLDERS) {
            boolean byId = h.field().equals("_id"), ping = h.collection().equals("FreebieChannelPings");
            var d = new Document("_id", byId ? guild : ping ? channel : h.collection() + guild);
            if (!byId) d.append(h.field(), guild);
            db.getCollection(h.collection()).insertOne(ping ? d : d.append("channelId", channel));
        }
        db.getCollection("FreebieNotices").insertOne(new Document("_id", guild).append("noticeState", "SENT"));
        db.getCollection(ServerData.WINDOWS).insertOne(new Document("_id", channel).append("key", "drop|" + channel));
        db.getCollection(ServerData.CONSOLE_POSTS).insertOne(new Document("_id", "post" + channel.charAt(17))
                .append("delivered", List.of(CHANNEL, OTHER_CHANNEL)).append("failures", new Document(channel, 2)));
    }

    List<String> naming(String id) {
        List<String> all = new ArrayList<>();
        for (String name : db.listCollectionNames())
            for (Document d : db.getCollection(name).find()) if (d.toJson().contains(id)) all.add(name);
        return all;
    }

    @Test void everythingOfTheServerGoesAndOtherServersStay() {
        int server = naming(STAYS).size(), channel = naming(OTHER_CHANNEL).size();
        assertTrue(new ServerData(db).delete(GONE) >= ServerData.HOLDERS.size() + 2);
        assertEquals(List.of(), naming(GONE));
        assertEquals(List.of(), naming(CHANNEL), "records that know only the channel too");
        assertEquals(server, naming(STAYS).size());
        assertEquals(channel, naming(OTHER_CHANNEL).size());
        assertEquals(0, new ServerData(db).delete(GONE), "again is harmless");
    }

    ServerData.Swept sweep(int plusDays, Set<String> present, Set<String> unavailable) {
        return sweep(plusDays, APP, present, unavailable);
    }

    ServerData.Swept sweep(int plusDays, String app, Set<String> present, Set<String> unavailable) {
        return new ServerData(db).sweep(day.plus(Duration.ofDays(plusDays)), app, seen(present::size, present::contains, unavailable::contains));
    }

    static ServerData.Seen seen(java.util.function.LongSupplier servers, java.util.function.Predicate<String> present, java.util.function.Predicate<String> unavailable) {
        return new ServerData.Seen() {
            @Override public long servers() { return servers.getAsLong(); }
            @Override public boolean present(String id) { return present.test(id); }
            @Override public boolean unavailable(String id) { return unavailable.test(id); }
        };
    }

    /** {@code n} more servers with records. */
    Set<String> more(int n) {
        Set<String> ids = new TreeSet<>();
        for (int i = 0; i < n; i++) ids.add("1300000000000000" + (100 + i));
        ids.forEach(id -> db.getCollection("DealBoards").insertOne(new Document("_id", id)));
        return ids;
    }

    @Test void aBotThatSeesNoServersCountsAndRemovesNothing() {
        for (int d = 0; d < 20; d++) {
            var swept = sweep(d, Set.of(), Set.of());
            assertEquals(List.of(), swept.removed());
            assertTrue(swept.braked().isPresent());
        }
        assertEquals(0, db.getCollection(ServerData.MISSING).countDocuments());
        assertFalse(naming(GONE).isEmpty());
    }

    @Test void theWrongTokenNeitherCountsNorDeletes() {
        assertFalse(new ServerData(db).belongsTo(APP), "nobody's yet");
        for (int d = 0; d < 6; d++) sweep(d, Set.of(STAYS), Set.of());
        assertTrue(new ServerData(db).belongsTo(APP));
        assertFalse(new ServerData(db).belongsTo(OTHER_APP));
        for (int d = 6; d < 20; d++) {
            var swept = sweep(d, OTHER_APP, Set.of(STAYS), Set.of());
            assertEquals(List.of(), swept.removed());
            assertTrue(swept.braked().isPresent());
        }
        var row = db.getCollection(ServerData.MISSING).find(eq("_id", GONE)).first();
        assertEquals(6, row.getInteger("days"), "its days are not counted");
        assertEquals(APP, row.getString("app"));
        assertFalse(naming(GONE).isEmpty());
        for (int d = 20; d < 26; d++) assertEquals(List.of(), sweep(d, Set.of(STAYS), Set.of()).removed(), "the days start over");
        assertEquals(List.of(GONE), sweep(26, Set.of(STAYS), Set.of()).removed());
    }

    @Test void aCountOfAnotherBotIsNotOurs() {
        sweep(0, Set.of(STAYS), Set.of());
        db.getCollection(ServerData.MISSING).updateOne(eq("_id", GONE), new Document("$set", new Document("app", OTHER_APP).append("days", 50)));
        assertEquals(List.of(), sweep(1, Set.of(STAYS), Set.of()).removed());
        assertEquals(1, db.getCollection(ServerData.MISSING).find(eq("_id", GONE)).first().getInteger("days"));
    }

    @Test void aPartialOutageStopsEverythingAndTheDaysStartOver() {
        Set<String> up = more(18);
        up.add(STAYS);
        for (int d = 0; d < 6; d++) assertEquals(Optional.empty(), sweep(d, up, Set.of()).braked());
        // 5 of 20 don't answer; that some of them are called unavailable makes no difference.
        Set<String> half = new TreeSet<>(up);
        half.removeAll(List.copyOf(up).subList(0, 4));
        assertTrue(sweep(6, half, Set.copyOf(List.copyOf(up).subList(0, 2))).braked().isPresent());
        assertFalse(naming(GONE).isEmpty());
        for (int d = 7; d < 13; d++) assertEquals(List.of(), sweep(d, up, Set.of()).removed());
        assertEquals(List.of(GONE), sweep(13, up, Set.of()).removed(), "a genuine removal");
        assertEquals(19, db.getCollection("DealBoards").countDocuments());
    }

    @Test void theBrakeNeedsMoreThanThreeAndMoreThanAFifth() {
        Set<String> up = more(18);
        up.add(STAYS);
        up.removeAll(List.copyOf(up).subList(0, 3));
        assertEquals(Optional.empty(), sweep(0, up, Set.of()).braked(), "4 of 20 is a fifth");
        db.getCollection("DealBoards").drop();
        more(2);
        assertEquals(Optional.empty(), sweep(1, Set.of(STAYS), Set.of()).braked(), "3 of 4");
    }

    @Test void itIsCheckedAgainBeforeEveryRemoval() {
        Set<String> up = more(18);
        for (int d = 0; d < 6; d++) sweep(d, up, Set.of());
        // Both fixture servers are due. The bot loses sight of everything after the first removal.
        var swept = new ServerData(db).sweep(day.plus(Duration.ofDays(6)), APP,
                seen(() -> db.getCollection("DealBoards").countDocuments(eq("_id", GONE)) == 0 ? 0 : 18, up::contains, id -> false));
        assertEquals(List.of(GONE), swept.removed());
        assertEquals(Optional.of("the bot sees no servers"), swept.braked());
        assertFalse(naming(STAYS).isEmpty());
    }

    @Test void sevenDaysInARowRemoveItAndSeveralLooksADayCountOnce() {
        for (int d = 0; d < 6; d++) {
            assertEquals(List.of(), sweep(d, Set.of(STAYS), Set.of()).removed(), "day " + d);
            assertEquals(List.of(), sweep(d, Set.of(STAYS), Set.of()).removed(), "the same day again");
        }
        assertEquals(List.of(GONE), sweep(6, Set.of(STAYS), Set.of()).removed());
        assertEquals(List.of(), naming(GONE));
        assertFalse(naming(STAYS).isEmpty());
    }

    @Test void aDayItWasBackOrUnavailableOrNotLookedAtStartsOver() {
        for (int d = 0; d < 5; d++) sweep(d, Set.of(STAYS), Set.of());
        sweep(5, Set.of(STAYS, GONE), Set.of());
        for (int d = 6; d < 12; d++) assertEquals(List.of(), sweep(d, Set.of(STAYS), Set.of()).removed());
        sweep(12, Set.of(STAYS), Set.of(GONE));
        for (int d = 13; d < 19; d++) assertEquals(List.of(), sweep(d, Set.of(STAYS), Set.of()).removed());
        // Day 19 isn't looked at (the bot was offline).
        for (int d = 20; d < 26; d++) assertEquals(List.of(), sweep(d, Set.of(STAYS), Set.of()).removed());
        assertFalse(naming(GONE).isEmpty());
        assertEquals(List.of(GONE), sweep(26, Set.of(STAYS), Set.of()).removed());
    }

    @Test void anUnavailableServerIsNeverRemoved() {
        for (int d = 0; d < 30; d++) assertEquals(List.of(), sweep(d, Set.of(STAYS), Set.of(GONE)).removed());
        assertFalse(naming(GONE).isEmpty());
    }

    @Test void oneRunRemovesOnlySoMany() {
        // 26 of 151 are missing: under a fifth.
        Set<String> up = more(149);
        List<String> left = List.copyOf(up).subList(0, 25);
        up.removeAll(left);
        up.add(STAYS);
        for (int d = 0; d < 6; d++) sweep(d, up, Set.of());
        assertEquals(ServerData.PER_RUN, sweep(6, up, Set.of()).removed().size());
        assertEquals(ServerData.PER_RUN, sweep(6, up, Set.of()).removed().size());
        assertEquals(6, sweep(6, up, Set.of()).removed().size());
        assertEquals(125, db.getCollection("DealBoards").countDocuments());
    }

    @Test void aServerThatCameBackJustBeforeItsRemovalStays() {
        for (int d = 0; d < 6; d++) sweep(d, Set.of(STAYS), Set.of());
        var looks = new int[1];
        var swept = new ServerData(db).sweep(day.plus(Duration.ofDays(6)), APP, seen(() -> 1, id -> id.equals(STAYS) || looks[0]++ > 1, id -> false));
        assertEquals(List.of(), swept.removed());
        assertFalse(naming(GONE).isEmpty());
        assertEquals(1, db.getCollection(ServerData.MISSING).countDocuments(eq("_id", GONE)));
    }
}
