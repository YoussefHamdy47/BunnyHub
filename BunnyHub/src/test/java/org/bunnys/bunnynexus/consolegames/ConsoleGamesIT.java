package org.bunnys.bunnynexus.consolegames;

import com.mongodb.client.MongoCollection;
import org.bson.Document;
import org.bunnys.bunnynexus.consoles.ConsolePage;
import org.bunnys.bunnynexus.deals.Deal;
import org.bunnys.bunnynexus.deals.DealStore;
import org.bunnys.bunnynexus.freebies.LocalReplicaSet;
import org.bunnys.bunnynexus.freebies.PublicIds;
import org.bunnys.bunnynexus.health.SourceHealth;
import org.junit.jupiter.api.*;

import java.io.IOException;
import java.time.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;

import static com.mongodb.client.model.Filters.eq;
import static org.bunnys.bunnynexus.consolegames.ConsoleGameIndexTest.*;
import static org.junit.jupiter.api.Assertions.*;

@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class ConsoleGamesIT {
    LocalReplicaSet replica;
    MongoCollection<Document> games;
    ConsoleGameStore store;
    final MutableClock clock = new MutableClock(NOW);
    final AtomicInteger xboxReads = new AtomicInteger(), psReads = new AtomicInteger();
    boolean failing;
    ConsoleGamesSystem system;

    static final class MutableClock extends Clock {
        Instant now;
        MutableClock(Instant now) { this.now = now; }
        @Override public ZoneId getZone() { return ZoneOffset.UTC; }
        @Override public Clock withZone(ZoneId zone) { return this; }
        @Override public Instant instant() { return now; }
    }

    @BeforeAll void start() throws Exception { replica = new LocalReplicaSet(); }
    @AfterAll void stop() { if (replica != null) replica.close(); }

    @BeforeEach void fresh() throws Exception {
        var db = replica.client.getDatabase("console_games_" + UUID.randomUUID().toString().replace("-", ""));
        games = db.getCollection(ConsoleGameStore.COLLECTION);
        store = new ConsoleGameStore(games);
        store.ensureIndexes();
        clock.now = NOW; xboxReads.set(0); psReads.set(0); failing = false;
        byte[] xbox = ConsoleGameDetailsTest.resource("/consoles/catalog-2-products.json");
        byte[] ps = ConsoleGameDetailsTest.resource("/consoles/playstation-product-007.html");
        system = new ConsoleGamesSystem(store, new ConsoleGamesSystem.Stores() {
            @Override public byte[] xbox(List<String> ids) throws IOException {
                xboxReads.incrementAndGet();
                if (failing) throw new IOException("down");
                assertTrue(ids.size() <= ConsoleGamesSystem.XBOX_BATCH);
                return xbox;
            }
            @Override public byte[] playstation(String id) throws IOException {
                psReads.incrementAndGet();
                if (failing) throw new IOException("down");
                return ps;
            }
        }, clock);
    }

    static final String FIXTURE_XBOX = "9NV8BWGH15GN", FIXTURE_PS = "EP3969-PPSA11386_00-007FIRSTLIGHT000";

    static ConsolePage page(List<ConsolePage.Shelved> leaving) {
        return new ConsolePage(List.of(), leaving, List.of(), List.of(), Optional.empty(), List.of(), List.of());
    }
    static List<Deal> ps() { return List.of(deal(DealStore.PLAYSTATION, FIXTURE_PS, "007 First Light", 3999, 6999, 43, Optional.empty())); }

    @Test void listedGamesGetPagesAndDetailsAtMostDaily() {
        var page = page(List.of(shelf(gp(FIXTURE_XBOX, "Sniper"), Optional.of(LocalDate.parse("2026-12-15")))));
        assertEquals(2, system.refresh(Optional.of(page), Optional.of(ps()), Optional.of(List.of())));
        assertEquals(1, xboxReads.get());
        assertEquals(1, psReads.get());
        String xboxId = system.publicId("xbox:" + FIXTURE_XBOX).orElseThrow();
        assertTrue(PublicIds.FORMAT.matcher(xboxId).matches());
        var xbox = system.page(xboxId).orElseThrow();
        assertFalse(xbox.gone());
        assertTrue(xbox.details().isPresent());
        assertEquals(Optional.of("M"), xbox.esrb());
        assertEquals(Optional.of(LocalDate.parse("2026-12-15")), xbox.ways().getFirst().day());
        var psPage = system.page(system.publicId("playstation:" + FIXTURE_PS).orElseThrow()).orElseThrow();
        assertEquals(40327, psPage.rating().orElseThrow().count());

        clock.now = NOW.plus(Duration.ofHours(12));
        assertEquals(0, system.refresh(Optional.of(page), Optional.of(ps()), Optional.of(List.of())), "details are read at most daily");
        assertEquals(xboxId, system.publicId("xbox:" + FIXTURE_XBOX).orElseThrow(), "the page ID never changes");
        clock.now = NOW.plus(Duration.ofHours(25));
        assertEquals(2, system.refresh(Optional.of(page), Optional.of(ps()), Optional.of(List.of())));
    }

    @Test void aGameNoLongerListedKeepsItsPageMarkedGoneThenExpires() {
        var page = page(List.of(shelf(gp(FIXTURE_XBOX, "Sniper"), Optional.of(LocalDate.parse("2026-12-15")))));
        system.refresh(Optional.of(page), Optional.of(ps()), Optional.of(List.of()));
        String id = system.publicId("xbox:" + FIXTURE_XBOX).orElseThrow();

        clock.now = NOW.plus(Duration.ofDays(9));
        system.refresh(Optional.of(page(List.of())), Optional.of(ps()), Optional.of(List.of()));
        var gone = system.page(id).orElseThrow();
        assertEquals(Optional.of(clock.now), gone.goneAt());
        assertEquals(ConsoleWay.Kind.SUBSCRIPTION, gone.ways().getFirst().kind(), "its last ways stay, for \"No longer in Game Pass\"");
        assertEquals(Date.from(clock.now.plus(ConsoleGameStore.KEEP_GONE)), games.find(eq("_id", "xbox:" + FIXTURE_XBOX)).first().getDate("expiresAt"));
        assertTrue(system.publicId("xbox:" + FIXTURE_XBOX).isEmpty(), "no card links to it");
        int reads = xboxReads.get();
        clock.now = clock.now.plus(Duration.ofDays(2));
        system.refresh(Optional.of(page(List.of())), Optional.of(ps()), Optional.of(List.of()));
        assertEquals(reads, xboxReads.get(), "a gone game's details are not read again");

        system.refresh(Optional.of(page), Optional.of(ps()), Optional.of(List.of()));
        assertFalse(system.page(id).orElseThrow().gone(), "listed again: live, same page");
        assertNull(games.find(eq("_id", "xbox:" + FIXTURE_XBOX)).first().getDate("expiresAt"));
    }

    @Test void nothingIsMarkedGoneWhenItsSourcesWereNotRead() {
        var page = page(List.of(shelf(gp(FIXTURE_XBOX, "Sniper"), Optional.empty())));
        system.refresh(Optional.of(page), Optional.of(ps()), Optional.of(List.of()));
        system.refresh(Optional.of(page(List.of())), Optional.empty(), Optional.empty());
        assertFalse(store.byKey("xbox:" + FIXTURE_XBOX).orElseThrow().gone(), "deals not read");
        assertFalse(store.byKey("playstation:" + FIXTURE_PS).orElseThrow().gone());
        var stale = new SourceHealth.Status("gamepass", "Game Pass", Optional.of(NOW), true);
        system.refresh(Optional.of(new ConsolePage(List.of(), List.of(), List.of(), List.of(), Optional.empty(), List.of(), List.of(stale))),
                Optional.of(List.of()), Optional.of(List.of()));
        assertFalse(store.byKey("xbox:" + FIXTURE_XBOX).orElseThrow().gone(), "a stale source");
        assertEquals(0, system.refresh(Optional.empty(), Optional.of(List.of()), Optional.of(List.of())), "console news not started: nothing");
        assertFalse(store.byKey("xbox:" + FIXTURE_XBOX).orElseThrow().gone());
    }

    @Test void aFailedReadKeepsTheOldDetailsAndWaitsBeforeTryingAgain() {
        var page = page(List.of(shelf(gp(FIXTURE_XBOX, "Sniper"), Optional.empty())));
        system.refresh(Optional.of(page), Optional.of(ps()), Optional.of(List.of()));
        clock.now = NOW.plus(Duration.ofDays(2));
        failing = true;
        assertEquals(2, system.refresh(Optional.of(page), Optional.of(ps()), Optional.of(List.of())));
        assertTrue(store.byKey("xbox:" + FIXTURE_XBOX).orElseThrow().details().isPresent(), "old details stay");
        clock.now = clock.now.plus(Duration.ofHours(1));
        assertEquals(0, system.refresh(Optional.of(page), Optional.of(ps()), Optional.of(List.of())), "no retry within six hours");
        clock.now = clock.now.plus(Duration.ofHours(6));
        failing = false;
        assertEquals(2, system.refresh(Optional.of(page), Optional.of(ps()), Optional.of(List.of())));
    }

    @Test void aPsPlusGameLinksThroughItsMatchingDeal() {
        var tier = new ConsolePage.PsTier(ConsolePage.Tier.ESSENTIAL, "December", Optional.empty(), Optional.of(LocalDate.parse("2027-01-05")),
                java.net.URI.create("https://blog.playstation.com/e"), List.of(psGame("007 First Light™")));
        system.refresh(Optional.of(new ConsolePage(List.of(tier), List.of(), List.of(), List.of(), Optional.empty(), List.of(), List.of())),
                Optional.of(ps()), Optional.of(List.of()));
        String id = system.psPlusPublicId("007 FIRST LIGHT").orElseThrow();
        assertEquals(system.publicId("playstation:" + FIXTURE_PS), Optional.of(id));
        assertEquals(ConsoleWay.Kind.FREE, system.page(id).orElseThrow().ways().getFirst().kind());
        assertTrue(system.psPlusPublicId("Another Game").isEmpty());
    }

    @Test void pageIdsAreUnique() {
        games.insertOne(new Document("_id", "xbox:OTHER").append("platform", "xbox").append("publicId", PublicIds.candidate("console:xbox:" + FIXTURE_XBOX, 0)));
        system.refresh(Optional.of(page(List.of(shelf(gp(FIXTURE_XBOX, "Sniper"), Optional.empty())))), Optional.of(List.of()), Optional.of(List.of()));
        assertEquals(PublicIds.candidate("console:xbox:" + FIXTURE_XBOX, 1), system.publicId("xbox:" + FIXTURE_XBOX).orElseThrow(), "taken: the next candidate");
        assertTrue(system.page("not-an-id").isEmpty());
    }
}
