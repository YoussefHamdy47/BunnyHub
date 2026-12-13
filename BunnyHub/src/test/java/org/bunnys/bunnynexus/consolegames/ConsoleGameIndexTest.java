package org.bunnys.bunnynexus.consolegames;

import org.bson.Document;
import org.bunnys.bunnynexus.consoles.*;
import org.bunnys.bunnynexus.deals.Deal;
import org.bunnys.bunnynexus.deals.DealStore;
import org.junit.jupiter.api.Test;

import java.net.URI;
import java.time.Instant;
import java.time.LocalDate;
import java.util.*;

import static org.junit.jupiter.api.Assertions.*;

class ConsoleGameIndexTest {
    static final Instant NOW = Instant.parse("2026-12-06T12:00:00Z");
    static final String XBOX_A = "9NBLGGH4R315", XBOX_B = "9PFWW1R3ZVG2", XBOX_C = "C3KLDKZBHNCZ", XBOX_D = "9N5JRWWGMS1R";
    static final String PS_A = "UP0001-PPSA01234_00-ASTROBOTGAME0000", PS_B = "EP0002-CUSA05678_00-SOMEOTHERGAME000";

    static GamePass.Game gp(String id, String title) {
        return new GamePass.Game(id, title, Optional.of("https://store-images.s-microsoft.com/image/apps." + id), true,
                Optional.empty(), Optional.empty(), 4.5, 100, List.of(), Optional.empty());
    }
    static ConsolePage.Shelved shelf(GamePass.Game g, Optional<LocalDate> d) { return new ConsolePage.Shelved(g, d, Optional.empty()); }
    static Deal deal(DealStore store, String id, String title, long sale, long normal, int pct, Optional<Instant> ends) {
        String prefix = store == DealStore.XBOX ? "xbox:" : "playstation:";
        return new Deal(prefix + id, store, title, URI.create("https://example.test/" + id), sale, normal, pct, 0, 0, ends, false,
                Optional.of("https://image.api.playstation.com/" + id + ".png"));
    }
    static ConsoleCurrent.Game psGame(String name) {
        return new ConsoleCurrent.Game(name, List.of("PS5"), Optional.of("https://blog.playstation.com/" + name + ".jpg"), Optional.empty(), "https://blog.playstation.com/x");
    }

    static ConsolePage page() {
        var leaving = List.of(shelf(gp(XBOX_A, "Leaving Game"), Optional.of(LocalDate.parse("2026-12-15"))));
        var coming = List.of(shelf(gp(XBOX_B, "Coming Game"), Optional.of(LocalDate.parse("2026-12-10"))));
        var added = List.of(shelf(gp(XBOX_C, "Added Game"), Optional.empty()), shelf(gp("not-an-id", "Bad Id"), Optional.empty()));
        var fpd = new FreePlayDays.Week(LocalDate.parse("2026-12-04"), LocalDate.parse("2026-12-07"), Optional.empty(), Optional.empty(), NOW,
                List.of(new XboxWire.Game("Trial Game", Instant.parse("2026-12-07T07:59:00Z"), true, Optional.of("Essential"), Optional.of(XBOX_D), Optional.empty()),
                        new XboxWire.Game("Trial No Id", Instant.parse("2026-12-07T07:59:00Z"), true, Optional.empty())));
        var tiers = List.of(
                new ConsolePage.PsTier(ConsolePage.Tier.ESSENTIAL, "December", Optional.of(LocalDate.parse("2026-12-02")),
                        Optional.of(LocalDate.parse("2027-01-05")), URI.create("https://blog.playstation.com/e"), List.of(psGame("Astro Bot™"), psGame("Unmatched"))),
                new ConsolePage.PsTier(ConsolePage.Tier.EXTRA, "December", Optional.empty(), Optional.empty(),
                        URI.create("https://blog.playstation.com/x"), List.of(psGame("Some Other Game"))));
        return new ConsolePage(tiers, leaving, coming, added, Optional.of(fpd), List.of(), List.of());
    }

    static Map<String, ConsoleGameIndex.Entry> build() {
        return ConsoleGameIndex.build(page(),
                List.of(deal(DealStore.PLAYSTATION, PS_A, "ASTRO BOT", 3999, 5999, 33, Optional.of(Instant.parse("2026-12-20T07:59:00Z"))),
                        deal(DealStore.PLAYSTATION, PS_B, "Some Other Game: Deluxe", 1000, 2000, 50, Optional.empty()),
                        deal(DealStore.PLAYSTATION, "bad", "Bad", 1, 2, 50, Optional.empty())),
                List.of(deal(DealStore.XBOX, XBOX_A, "Leaving Game", 500, 2000, 75, Optional.empty())));
    }

    @Test void everyWayToPlayIsListedWithItsDate() {
        var games = build();
        var leaving = games.get("xbox:" + XBOX_A);
        assertEquals(List.of(ConsoleWay.Kind.SUBSCRIPTION, ConsoleWay.Kind.DEAL), leaving.ways().stream().map(ConsoleWay::kind).toList());
        assertEquals(Optional.of(LocalDate.parse("2026-12-15")), leaving.ways().getFirst().day());
        assertEquals(Optional.of("https://example.test/" + XBOX_A), leaving.storeUrl(), "the deal's own store link");
        assertEquals(500, leaving.ways().get(1).saleCents());
        assertEquals(75, leaving.ways().get(1).percentOff());

        var coming = games.get("xbox:" + XBOX_B).ways().getFirst();
        assertEquals(ConsoleWay.Kind.COMING, coming.kind());
        assertEquals(Optional.of(LocalDate.parse("2026-12-10")), coming.day());

        var added = games.get("xbox:" + XBOX_C).ways().getFirst();
        assertEquals(ConsoleWay.Kind.SUBSCRIPTION, added.kind());
        assertEquals(Optional.empty(), added.day());
        assertEquals(Optional.of("https://www.xbox.com/en-US/games/store/x/" + XBOX_C), games.get("xbox:" + XBOX_C).storeUrl());

        var trial = games.get("xbox:" + XBOX_D).ways().getFirst();
        assertEquals(ConsoleWay.Kind.TRIAL, trial.kind());
        assertEquals(Optional.of(Instant.parse("2026-12-07T07:59:00Z")), trial.until());
        assertEquals(Optional.of(new ConsoleWay.Service("game-pass-essential", "Game Pass Essential")), trial.service());

        var astro = games.get("playstation:" + PS_A);
        assertEquals(List.of(ConsoleWay.Kind.FREE, ConsoleWay.Kind.DEAL), astro.ways().stream().map(ConsoleWay::kind).toList());
        assertEquals(Optional.of(new ConsoleWay.Service("ps-plus-essential", "PS Plus Essential")), astro.ways().getFirst().service());
        assertEquals(Optional.of(LocalDate.parse("2027-01-05")), astro.ways().getFirst().day(), "claim until");
        assertEquals(Optional.of(Instant.parse("2026-12-20T07:59:00Z")), astro.ways().get(1).until());
    }

    @Test void onlyStoreProductsGetPages() {
        var games = build();
        assertEquals(Set.of("xbox:" + XBOX_A, "xbox:" + XBOX_B, "xbox:" + XBOX_C, "xbox:" + XBOX_D, "playstation:" + PS_A, "playstation:" + PS_B),
                games.keySet(), "no bad IDs, no Free Play Days game without a product, no PS Plus game without a matching deal");
        var deluxe = games.get("playstation:" + PS_B);
        assertEquals(List.of(ConsoleWay.Kind.DEAL), deluxe.ways().stream().map(ConsoleWay::kind).toList(),
                "an edition with another name is not the PS Plus game");
    }

    @Test void titlesMatchAfterNormalizing() {
        assertEquals("astro bot", ConsoleGameIndex.normalize("ASTRO BOT™"));
        assertEquals("pokemon legends", ConsoleGameIndex.normalize("Pokémon: Legends"));
        assertEquals(ConsoleGameIndex.normalize("Marvel's Spider-Man 2"), ConsoleGameIndex.normalize("MARVEL’S SPIDER-MAN 2"));
    }

    @Test void waysRoundTripThroughTheDatabase() {
        for (var entry : build().values())
            for (var way : entry.ways()) {
                Document d = Document.parse(way.write().toJson());
                d.put("until", way.write().get("until"));
                assertEquals(Optional.of(way), ConsoleWay.read(d), way.toString());
            }
        assertEquals(Optional.empty(), ConsoleWay.read(new Document("kind", "nope")));
    }

    @Test void anExtraGameIsIncludedNotFree() {
        var page = page();
        var games = ConsoleGameIndex.build(page,
                List.of(deal(DealStore.PLAYSTATION, PS_B, "Some Other Game", 1000, 2000, 50, Optional.empty())), List.of());
        var ways = games.get("playstation:" + PS_B).ways();
        assertEquals(ConsoleWay.Kind.SUBSCRIPTION, ways.getFirst().kind());
        assertEquals("PS Plus Extra", ways.getFirst().service().orElseThrow().label());
        assertEquals(Optional.empty(), ways.getFirst().day());
    }
}
