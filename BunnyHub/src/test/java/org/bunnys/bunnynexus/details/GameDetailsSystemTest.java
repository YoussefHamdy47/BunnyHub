package org.bunnys.bunnynexus.details;

import org.bunnys.bunnynexus.deals.Deal;
import org.bunnys.bunnynexus.deals.DealStore;
import org.bunnys.bunnynexus.freebies.FreebieOffer;
import org.bunnys.bunnynexus.freebies.FreebieStore;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.net.URI;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.*;

import static org.junit.jupiter.api.Assertions.*;

/** Section 6.6: refresh budget, staleness, failures keeping old data, the hourly retry, exact matches, reads that never fetch. */
class GameDetailsSystemTest {
    static final Instant T0 = Instant.parse("2026-11-30T12:00:00Z");

    static final class TestClock extends Clock {
        Instant now = T0;
        void advance(Duration d) { now = now.plus(d); }
        @Override public ZoneId getZone() { return ZoneOffset.UTC; }
        @Override public Clock withZone(ZoneId zone) { return this; }
        @Override public Instant instant() { return now; }
    }

    /** Answers from the real capture; counts calls; can fail on demand. */
    static final class FakeSteam implements GameDetailsSystem.Steam {
        final List<List<Long>> itemCalls = new ArrayList<>();
        final List<String> lookups = new ArrayList<>();
        final Map<String, OptionalLong> titles = new HashMap<>();
        boolean fail;
        int tagCalls;

        @Override public Map<Integer, String> tagNames() throws IOException {
            tagCalls++;
            if (fail) throw new IOException("down");
            return DetailsFixtures.tags();
        }
        @Override public byte[] items(Collection<Long> appIds) throws IOException {
            itemCalls.add(List.copyOf(appIds));
            if (fail) throw new IOException("down");
            return DetailsFixtures.items();
        }
        @Override public OptionalLong appIdFor(String title) throws IOException {
            lookups.add(title);
            if (fail) throw new IOException("down");
            return titles.getOrDefault(title, OptionalLong.empty());
        }
    }

    final TestClock clock = new TestClock();
    final DetailsStore.Memory store = new DetailsStore.Memory();
    final FakeSteam steam = new FakeSteam();
    final GameDetailsSystem system = new GameDetailsSystem(store, steam, clock);

    static GameDetailsSystem.Wanted steamGame(long app) { return new GameDetailsSystem.Wanted("steam:" + app, "Game " + app, OptionalLong.of(app), Optional.empty(), false); }

    @Test void liveSteamGamesAreFetchedInOneBatchAndListedWithGenres() {
        int used = system.refresh(List.of(steamGame(1145360), steamGame(620)));
        assertEquals(2, used);
        assertEquals(1, steam.itemCalls.size());
        assertEquals(List.of(1145360L, 620L), steam.itemCalls.getFirst());
        var ref = system.ref("steam:1145360").orElseThrow();
        assertEquals("steam:1145360", ref.detailsId());
        assertEquals(List.of("Indie", "Action", "RPG"), ref.genres());
        assertTrue(ref.genres().size() <= GameDetails.LIST_GENRES);
        assertEquals("Hades", system.find("steam:1145360").orElseThrow().title());
    }

    @Test void atMostFiftyPerRefreshNewFirst() {
        List<GameDetailsSystem.Wanted> many = new ArrayList<>();
        for (long app = 1; app <= 120; app++) many.add(steamGame(app));
        assertEquals(GameDetailsSystem.BUDGET, system.refresh(many));
        assertEquals(1, steam.itemCalls.size(), "one batched GetItems call");
        assertEquals(50, steam.itemCalls.getFirst().size());
    }

    @Test void freshDetailsAreNotFetchedAgainUntilSevenDays() {
        system.refresh(List.of(steamGame(1145360)));
        system.refresh(List.of(steamGame(1145360)));
        clock.advance(Duration.ofDays(6));
        system.refresh(List.of(steamGame(1145360)));
        assertEquals(1, steam.itemCalls.size());
        clock.advance(Duration.ofDays(1).plusSeconds(1));
        system.refresh(List.of(steamGame(1145360)));
        assertEquals(2, steam.itemCalls.size(), "stale after 7 days");
    }

    @Test void aFailureKeepsTheOldDetailsAndRetriesAtMostHourly() {
        system.refresh(List.of(steamGame(1145360)));
        clock.advance(Duration.ofDays(8));
        steam.fail = true;
        system.refresh(List.of(steamGame(1145360)));
        assertEquals("Hades", system.find("steam:1145360").orElseThrow().title(), "an outage never empties a page");
        assertTrue(system.ref("steam:1145360").isPresent());
        int calls = steam.itemCalls.size() + steam.tagCalls;
        clock.advance(Duration.ofMinutes(59));
        system.refresh(List.of(steamGame(1145360)));
        assertEquals(calls, steam.itemCalls.size() + steam.tagCalls, "no retry within the hour");
        steam.fail = false;
        clock.advance(Duration.ofMinutes(2));
        system.refresh(List.of(steamGame(1145360)));
        assertEquals(clock.now, store.entries.get("steam:1145360").fetchedAt().orElseThrow(), "refetched after the hour");
        assertTrue(store.entries.get("steam:1145360").failedAt().isEmpty());
    }

    @Test void aGameMissingFromSteamsAnswerIsAFailureNotAnEmptyPage() {
        system.refresh(List.of(steamGame(999_999)));
        assertTrue(system.find("steam:999999").isEmpty());
        assertTrue(store.entries.get("steam:999999").failedAt().isPresent());
        assertTrue(system.ref("steam:999999").isEmpty());
    }

    @Test void otherStoresBorrowSteamOnlyOnAnExactMatch() {
        steam.titles.put("Hades", OptionalLong.of(1145360));
        var epic = new GameDetailsSystem.Wanted("epic:hades", "Hades", OptionalLong.empty(), Optional.empty(), false);
        var unknown = new GameDetailsSystem.Wanted("gog:obscure", "Obscure Thing", OptionalLong.empty(), Optional.empty(), false);
        system.refresh(List.of(epic, unknown));
        assertEquals(List.of("Hades", "Obscure Thing"), steam.lookups);
        assertTrue(system.ref("epic:hades").isEmpty(), "matched now, fetched on the next refresh");
        system.refresh(List.of(epic, unknown));
        assertEquals("steam:1145360", system.ref("epic:hades").orElseThrow().detailsId());
        assertTrue(system.ref("gog:obscure").isEmpty(), "no exact match: no details");
        assertEquals(2, steam.lookups.size(), "lookups are kept a week");
        clock.advance(Duration.ofDays(7).plusSeconds(1));
        system.refresh(List.of(epic, unknown));
        assertEquals(4, steam.lookups.size());
    }

    @Test void aFreeGameWithoutASteamMatchUsesItsOwnFeed() {
        var offer = offer("epic:abc", FreebieStore.EPIC, "https://store.epicgames.com/p/abc", "https://cdn1.epicgames.com/abc.jpg",
                "<p>A <b>great</b> game.</p><script>x()</script>");
        var live = GameDetailsSystem.live(List.of(offer), List.of(), T0);
        system.refresh(live);
        var d = system.find("epic:abc").orElseThrow();
        assertEquals("epic", d.source());
        assertEquals("A great game.", d.shortDescription());
        assertEquals("https://cdn1.epicgames.com/abc.jpg", d.screenshots().getFirst().full());
        assertEquals("https://store.epicgames.com/p/abc", d.links().store());
        assertEquals("epic:abc", system.ref("epic:abc").orElseThrow().detailsId());
        var offAllowlist = offer("epic:def", FreebieStore.EPIC, "https://store.epicgames.com/p/def", "https://evil.example.com/def.jpg", "Text");
        system.refresh(GameDetailsSystem.live(List.of(offAllowlist), List.of(), T0));
        assertTrue(system.find("epic:def").orElseThrow().screenshots().isEmpty(), "art off the allowlist is dropped");
    }

    @Test void steamLinksGiveTheAppIdDirectly() {
        var gamerpower = offer("gamerpower:42", FreebieStore.STEAM, "https://store.steampowered.com/app/620/Portal_2/", null, "x");
        var deal = new Deal("steam:1145360", DealStore.STEAM, "Hades", URI.create("https://store.steampowered.com/app/1145360/"), 624, 2499, 75, 97, 1000, Optional.empty(), false);
        var gog = new Deal("gog:1", DealStore.GOG, "Some Game", URI.create("https://www.gog.com/game/x"), 100, 200, 50, 0, 0, Optional.empty(), false);
        var live = GameDetailsSystem.live(List.of(gamerpower), List.of(deal, gog), T0);
        assertEquals(OptionalLong.of(620), live.get(0).steamAppId());
        assertEquals(OptionalLong.of(1145360), live.get(1).steamAppId());
        assertTrue(live.get(2).steamAppId().isEmpty());
        assertTrue(live.get(2).own().isEmpty(), "a deal's feed has no description: no own details");
        system.refresh(live);
        assertEquals("steam:620", system.ref("gamerpower:42").orElseThrow().detailsId());
        assertEquals("steam:1145360", system.ref("steam:1145360").orElseThrow().detailsId());
    }

    @Test void idsFollowTheRegexOrAreSkipped() {
        assertEquals(Optional.of("other:gamerpower-42"), GameDetailsSystem.ownId(offer("gamerpower:42", FreebieStore.OTHER, "https://x.example.com/", null, "")));
        assertEquals(Optional.of("playstation:abc"), GameDetailsSystem.ownId(offer("console:abc", FreebieStore.PLAYSTATION, "https://x.example.com/", null, "")));
        assertEquals(Optional.of("epic:a-b"), GameDetailsSystem.ownId(offer("epic:a b", FreebieStore.EPIC, "https://x.example.com/", null, "")));
        assertTrue(GameDetailsSystem.ownId(offer("epic:" + "x".repeat(200), FreebieStore.EPIC, "https://x.example.com/", null, "")).isEmpty());
        assertTrue(system.find("../etc/passwd").isEmpty());
    }

    @Test void readsNeverFetch() {
        assertTrue(system.find("steam:1145360").isEmpty());
        assertTrue(steam.itemCalls.isEmpty() && steam.lookups.isEmpty() && steam.tagCalls == 0);
    }

    @Test void storedJsonRoundTrips() {
        var h = DetailsFixtures.hades();
        assertEquals(h, DetailsStore.fromJson(DetailsStore.toJson(h)).orElseThrow());
        assertTrue(DetailsStore.fromJson("{broken").isEmpty());
    }

    static FreebieOffer offer(String id, FreebieStore store, String claim, String image, String description) {
        return new FreebieOffer(id, "src", store, "PC", "Game " + id + " Giveaway", description, "steps", Optional.empty(),
                Optional.ofNullable(image).map(URI::create), URI.create(claim), URI.create(claim), Optional.of(T0.plus(Duration.ofDays(3))), T0,
                FreebieOffer.State.APPROVED, Optional.empty(), Optional.empty(), Optional.empty(), false, false, 1);
    }
}
