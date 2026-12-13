package org.bunnys.bunnynexus.botapi;

import org.bunnys.bunnynexus.deals.DealStore;
import org.bunnys.bunnynexus.freebies.FreebieStore;

import java.net.URI;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Map;
import org.bunnys.bunnynexus.details.GameDetails;
import java.util.List;
import java.util.Optional;

/** Fixed public data for endpoint and contract tests (section 16). */
class FakePublicData implements PublicData {
    static final Instant NOW = Instant.parse("2026-11-30T12:00:00Z");

    List<PublicFreebie> free = new ArrayList<>();
    List<PublicDeal> deals = new ArrayList<>();
    Stats stats = new Stats(1234, 98765, 18, "$312");
    Optional<Instant> freeUpdatedAt = Optional.of(NOW.minusSeconds(180));
    Optional<Instant> dealsUpdatedAt = Optional.of(NOW.minusSeconds(3600));
    final Map<String, GameDetails> details = new HashMap<>();

    static PublicFreebie game(String id, String title, FreebieStore store, String image, String claim, Instant ends, boolean horror) {
        return new PublicFreebie(id, title, store, "PC", Optional.of("$19.99"), Optional.ofNullable(ends), false,
                Optional.ofNullable(image).map(URI::create), URI.create(claim), horror);
    }

    static PublicDeal deal(String id, String title, DealStore store, String url) {
        return new PublicDeal(id, title, store, 1499, 5999, 75, "93% positive", Optional.empty(), URI.create(url));
    }

    /** The state every contract fixture is written from. */
    static FakePublicData standard() {
        var data = new FakePublicData();
        var celeste = game("epic:celeste", "Celeste", FreebieStore.EPIC, "https://cdn1.epicgames.com/celeste.jpg",
                "https://store.epicgames.com/p/celeste", Instant.parse("2026-12-05T16:00:00Z"), false);
        data.free.add(new PublicFreebie(celeste.id(), celeste.title(), celeste.store(), celeste.platforms(), celeste.worth(), celeste.endsAt(),
                celeste.endEstimated(), celeste.image(), celeste.claim(), celeste.horror(), Optional.of("epic:celeste"), List.of(),
                new Extra(Optional.of(120345L), "Celeste (Epic Games)", "Help Madeline survive her inner demons on her journey to the top of Celeste Mountain.",
                        List.of("CN", "RU"), List.of(), Optional.of(URI.create("https://store.epicgames.com/purchase?offers=1-ns-offer")),
                        Optional.of(Instant.parse("2026-11-28T16:05:00Z")), false, false, "Epic Games",
                        Optional.of(new org.bunnys.bunnynexus.ratings.GameRating(504230, 97, 120345, "Overwhelmingly Positive")),
                        List.of(new org.bunnys.bunnynexus.freebies.PublicOffer.Mobile(FreebieStore.ANDROID, "Android", URI.create("https://store.epicgames.com/en-US/p/celeste-android"),
                                Instant.parse("2026-12-05T16:00:00Z"), List.of(), List.of("US", "CA"))),
                        List.of("https://shared.akamai.steamstatic.com/store_item_assets/steam/apps/504230/capsule_616x353.jpg",
                                "https://shared.akamai.steamstatic.com/store_item_assets/steam/apps/504230/library_hero_2x.jpg")),
                // Free before (contract v7): the latest time on Steam, in March 2025.
                new Page(Optional.of(CELESTE), Access.FREE, Optional.empty(), false, Optional.of(new org.bunnys.bunnynexus.freebies.FreebieRepeat(
                        FreebieStore.STEAM, Optional.of(Instant.parse("2025-03-13T15:00:00Z")), Optional.empty())))));
        // The same game free on Steam too: Celeste's page lists it under "others".
        data.free.add(game("steam:504230", "Celeste", FreebieStore.STEAM, null, "https://store.steampowered.com/app/504230",
                Instant.parse("2026-12-04T17:00:00Z"), false).with(new Page(Optional.of("cstm4eam2b"), Access.FREE, Optional.empty(), false)));
        data.free.add(game("gamerpower:1", "Dark Halls", FreebieStore.STEAM, null, "https://store.steampowered.com/app/1",
                null, true).with(new Page(Optional.of("dkha2lsxyz"), Access.FREE, Optional.of("mature"), false)));
        data.free.add(game("gamerpower:2", "Pocket Racer", FreebieStore.ANDROID, "https://img.example.com/racer.png",
                "https://play.google.com/store/apps/details?id=racer", Instant.parse("2026-12-02T00:00:00Z"), false)
                .with(new Page(Optional.empty(), Access.FREE, Optional.empty(), false)));
        // Console: nothing in its text says what it needs, so no "Free" label.
        data.free.add(game("gamerpower:3", "Neon Drift", FreebieStore.PLAYSTATION, null, "https://store.playstation.com/en-us/product/neon",
                Instant.parse("2026-12-06T00:00:00Z"), false).with(new Page(Optional.of("n3ondr6ftq"), Access.UNKNOWN, Optional.empty(), false)));
        data.free.add(game("gamerpower:4", "Sky Arena", FreebieStore.PLAYSTATION, null, "https://store.playstation.com/en-us/product/sky",
                Instant.parse("2026-12-06T00:00:00Z"), false).with(new Page(Optional.of("skyar3nazq"),
                new Access("subscription", Optional.of(new Service("psplus", "PS Plus")), Optional.empty()), Optional.of("adult"), false)));
        // Ended, so only its page shows it: the source stopped listing it on 2 December.
        var oldQuest = game("gamerpower:9", "Old Quest", FreebieStore.GOG, "https://images.gog-statics.com/oldquest.jpg",
                "https://www.gog.com/game/old_quest", Instant.parse("2026-12-03T00:00:00Z"), false)
                .with(new Page(Optional.of(OLD_QUEST), Access.FREE, Optional.empty(), false));
        data.pages.put(OLD_QUEST, new FreePage(oldQuest, true, Optional.of(Instant.parse("2026-12-02T09:30:00Z")), "key"));
        data.deals.add(new PublicDeal("steam:1145360", "Hades", DealStore.STEAM, 624, 2499, 75, "97% positive", Optional.empty(),
                URI.create("https://store.steampowered.com/app/1145360/"), Optional.of("steam:1145360"), List.of("Indie", "Action"),
                Optional.of("https://shared.akamai.steamstatic.com/store_item_assets/steam/apps/1145360/capsule_616x353.jpg"), Optional.of(288223L)));
        data.deals.add(deal("steam:620", "Portal 2", DealStore.STEAM, "https://store.steampowered.com/app/620"));
        GameDetails hades = org.bunnys.bunnynexus.details.DetailsFixtures.hades();
        data.details.put(hades.id(), hades);
        data.deals.add(new PublicDeal("gog:1207658924", "The Witcher 3", DealStore.GOG, 999, 3999, 75, "rated 4.8/5",
                Optional.of(Instant.parse("2026-12-07T00:00:00Z")), URI.create("https://www.gog.com/game/the_witcher_3")));
        // Contract v8: a console deal for the Console page.
        data.deals.add(new PublicDeal("playstation:UP0006-PPSA01284_00-ITTAKESTWO000000", "It Takes Two", DealStore.PLAYSTATION, 1599, 3999, 60,
                "rated 4.8/5", Optional.of(Instant.parse("2026-12-17T08:00:00Z")),
                URI.create("https://store.playstation.com/en-us/product/UP0006-PPSA01284_00-ITTAKESTWO000000")));
        return data;
    }

    static final String CELESTE = "k7xq2mfa4b", OLD_QUEST = "o2dqu3stab";

    // ---- contract v9: console game pages ----
    static final String XBOX_LEAVING = "xboxleave2", PS_PLUS_GAME = "dbxenovrs2", PS_DEAL = "ittakestwo", GONE = "gonegame23", ADULT = "psadult234";
    final Map<String, String> consoleIds = new HashMap<>(Map.of("xbox:9NBLGGH4R315", XBOX_LEAVING,
            "playstation:UP0006-PPSA01284_00-ITTAKESTWO000000", PS_DEAL));
    final Map<String, String> psPlusIds = new HashMap<>(Map.of("dragon ball xenoverse 2", PS_PLUS_GAME));
    final Map<String, org.bunnys.bunnynexus.consolegames.ConsoleGameStore.Game> consoleGames = consoleGames();

    static byte[] resource(String path) {
        try (var in = FakePublicData.class.getResourceAsStream(path)) { return in.readAllBytes(); }
        catch (java.io.IOException e) { throw new IllegalStateException(e); }
    }

    /**
     * One page of each kind: an Xbox game leaving Game Pass and on sale, with the store's details, trailer and rating;
     * a PS Plus monthly game with bare details (no trailer, rating or screenshots); a PS deal with no details read yet;
     * a game gone from Game Pass; an adults-only game.
     */
    static Map<String, org.bunnys.bunnynexus.consolegames.ConsoleGameStore.Game> consoleGames() {
        var gamePass = org.bunnys.bunnynexus.consolegames.ConsoleWay.GAME_PASS;
        var xbox = org.bunnys.bunnynexus.consolegames.ConsoleGameDetails.xbox(resource("/consoles/catalog-2-products.json"), "9NV8BWGH15GN", NOW).orElseThrow();
        var ps = org.bunnys.bunnynexus.consolegames.ConsoleGameDetails.playstation(resource("/consoles/playstation-product-007.html"),
                "EP3969-PPSA11386_00-007FIRSTLIGHT000", NOW).orElseThrow();
        var X = org.bunnys.bunnynexus.consolegames.ConsoleGameIndex.Platform.XBOX;
        var P = org.bunnys.bunnynexus.consolegames.ConsoleGameIndex.Platform.PLAYSTATION;
        var bare = new GameDetails("playstation:EP0700-CUSA05350_00-DBXENOVERSE20000", "Dragon Ball Xenoverse 2", "playstation", NOW, null,
                List.of("Build your own warrior and travel through time."), List.of("Fighting"), List.of(), List.of(), List.of("Bandai Namco"),
                "2016-10-25", null, List.of("ps4"), List.of(), null, null, new GameDetails.Mature(false, false, false, null),
                new GameDetails.Languages(List.of(), 0), null, new GameDetails.Links("https://store.playstation.com/en-us/product/EP0700-CUSA05350_00-DBXENOVERSE20000"), List.of());
        Map<String, org.bunnys.bunnynexus.consolegames.ConsoleGameStore.Game> out = new HashMap<>();
        out.put(XBOX_LEAVING, new org.bunnys.bunnynexus.consolegames.ConsoleGameStore.Game("xbox:9NBLGGH4R315", X, "9NBLGGH4R315", XBOX_LEAVING,
                "Sniper Ghost Warrior Contracts 2", Optional.of("https://store-images.s-microsoft.com/image/apps.sniper"),
                Optional.of("https://www.xbox.com/en-US/games/store/x/9NBLGGH4R315"),
                List.of(org.bunnys.bunnynexus.consolegames.ConsoleWay.subscription(gamePass, Optional.of(java.time.LocalDate.parse("2026-12-15"))),
                        org.bunnys.bunnynexus.consolegames.ConsoleWay.deal(1199, 3999, 70, Optional.of(Instant.parse("2026-12-10T08:00:00Z")))),
                Optional.empty(), Optional.of(xbox.details()), xbox.rating().or(() -> Optional.of(new org.bunnys.bunnynexus.consolegames.ConsoleGameDetails.Rating(4.3, 2817))),
                xbox.esrb()));
        out.put(PS_PLUS_GAME, new org.bunnys.bunnynexus.consolegames.ConsoleGameStore.Game("playstation:EP0700-CUSA05350_00-DBXENOVERSE20000", P,
                "EP0700-CUSA05350_00-DBXENOVERSE20000", PS_PLUS_GAME, "Dragon Ball Xenoverse 2", Optional.empty(),
                Optional.of("https://store.playstation.com/en-us/product/EP0700-CUSA05350_00-DBXENOVERSE20000"),
                List.of(org.bunnys.bunnynexus.consolegames.ConsoleWay.free(new org.bunnys.bunnynexus.consolegames.ConsoleWay.Service("ps-plus-essential", "PS Plus Essential"),
                        Optional.of(java.time.LocalDate.parse("2027-01-05")))),
                Optional.empty(), Optional.of(bare), Optional.empty(), Optional.of("T")));
        out.put(PS_DEAL, new org.bunnys.bunnynexus.consolegames.ConsoleGameStore.Game("playstation:UP0006-PPSA01284_00-ITTAKESTWO000000", P,
                "UP0006-PPSA01284_00-ITTAKESTWO000000", PS_DEAL, "It Takes Two", Optional.empty(),
                Optional.of("https://store.playstation.com/en-us/product/UP0006-PPSA01284_00-ITTAKESTWO000000"),
                List.of(org.bunnys.bunnynexus.consolegames.ConsoleWay.deal(1599, 3999, 60, Optional.of(Instant.parse("2026-12-17T08:00:00Z")))),
                Optional.empty(), Optional.empty(), Optional.empty(), Optional.empty()));
        out.put(GONE, new org.bunnys.bunnynexus.consolegames.ConsoleGameStore.Game("xbox:9PJ06TZX4NMH", X, "9PJ06TZX4NMH", GONE, "Starfield",
                Optional.empty(), Optional.of("https://www.xbox.com/en-US/games/store/x/9PJ06TZX4NMH"),
                List.of(org.bunnys.bunnynexus.consolegames.ConsoleWay.subscription(gamePass, Optional.of(java.time.LocalDate.parse("2026-11-30")))),
                Optional.of(Instant.parse("2026-11-30T09:00:00Z")), Optional.empty(), Optional.empty(), Optional.empty()));
        out.put(ADULT, new org.bunnys.bunnynexus.consolegames.ConsoleGameStore.Game("playstation:EP3969-PPSA11386_00-007FIRSTLIGHT000", P,
                "EP3969-PPSA11386_00-007FIRSTLIGHT000", ADULT, "Adults Only Example", Optional.empty(),
                Optional.of("https://store.playstation.com/en-us/product/EP3969-PPSA11386_00-007FIRSTLIGHT000"),
                List.of(org.bunnys.bunnynexus.consolegames.ConsoleWay.deal(2999, 5999, 50, Optional.empty())),
                Optional.empty(), Optional.of(ps.details()), ps.rating(), Optional.of("AO")));
        return out;
    }

    @Override public Optional<String> consoleGameId(String key) { return Optional.ofNullable(consoleIds.get(key)); }
    @Override public Optional<String> psPlusGameId(String name) {
        return Optional.ofNullable(psPlusIds.get(org.bunnys.bunnynexus.consolegames.ConsoleGameIndex.normalize(name)));
    }
    @Override public Optional<org.bunnys.bunnynexus.consolegames.ConsoleGameStore.Game> consoleGame(String publicId) {
        return Optional.ofNullable(consoleGames.get(publicId));
    }
    /** Pages by public ID; every game in {@link #free} with one has a live page. */
    final Map<String, FreePage> pages = new HashMap<>();
    @Override public Optional<FreePage> freePage(String publicId) {
        return Optional.ofNullable(pages.get(publicId)).or(() -> free.stream().filter(f -> f.page().publicId().filter(publicId::equals).isPresent())
                .findFirst().map(f -> new FreePage(f, false, Optional.empty(), PublicMapping.kind(f))));
    }

    /** PS Plus for December and one Game Pass addition. */
    static org.bunnys.bunnynexus.consoles.ConsoleCurrent console(boolean hostile) {
        String art = hostile ? "https://evil.example.com/x.jpg" : "https://blog.playstation.com/uploads/2026/11/ps-plus-december.jpg";
        return new org.bunnys.bunnynexus.consoles.ConsoleCurrent(
                Optional.of(new org.bunnys.bunnynexus.consoles.ConsoleCurrent.PsPlus("December", Optional.of(java.time.LocalDate.of(2026, 12, 1)),
                        Optional.of(java.time.LocalDate.of(2027, 1, 4)), URI.create("https://blog.playstation.com/2026/11/25/playstation-plus-monthly-games-december/"),
                        Optional.of(art), List.of(new org.bunnys.bunnynexus.consoles.ConsoleCurrent.Game("Dragon Ball Xenoverse 2", List.of("PS5", "PS4"),
                        Optional.of(art), Optional.of("Build the ultimate fighter."), "https://store.playstation.com/en-us/search/Dragon%20Ball%20Xenoverse%202")))),
                List.of(new org.bunnys.bunnynexus.consoles.ConsoleCurrent.Added("9NBLGGH1Z7TW", "Ori and the Will of the Wisps",
                        Optional.of("https://store-images.s-microsoft.com/image/apps.1.jpg?w=800"), Optional.of("Platformer"), 5123,
                        "https://www.xbox.com/en-US/games/store/x/9NBLGGH1Z7TW", Instant.parse("2026-11-27T10:00:00Z"))));
    }

    Optional<org.bunnys.bunnynexus.consoles.ConsoleCurrent> console = Optional.of(console(false));
    @Override public Optional<org.bunnys.bunnynexus.consoles.ConsoleCurrent> console() { return console; }
    @Override public Optional<Instant> consoleUpdatedAt() { return console.map(c -> NOW.minusSeconds(120)); }

    /** The Console page (contract v8): every section filled once. */
    static org.bunnys.bunnynexus.consoles.ConsolePage samplePage() {
        String ps = "https://blog.playstation.com/uploads/2026/11/ps-plus-december.jpg";
        var monthly = new org.bunnys.bunnynexus.consoles.ConsolePage.PsTier(org.bunnys.bunnynexus.consoles.ConsolePage.Tier.ESSENTIAL, "December",
                Optional.of(java.time.LocalDate.of(2026, 12, 1)), Optional.of(java.time.LocalDate.of(2027, 1, 4)),
                URI.create("https://blog.playstation.com/2026/11/25/playstation-plus-monthly-games-december/"),
                List.of(new org.bunnys.bunnynexus.consoles.ConsoleCurrent.Game("Dragon Ball Xenoverse 2", List.of("PS5", "PS4"), Optional.of(ps),
                        Optional.of("Build the ultimate fighter."), "https://store.playstation.com/en-us/search/Dragon%20Ball%20Xenoverse%202")));
        var catalog = new org.bunnys.bunnynexus.consoles.ConsolePage.PsTier(org.bunnys.bunnynexus.consoles.ConsolePage.Tier.EXTRA, "December",
                Optional.of(java.time.LocalDate.of(2026, 12, 15)), Optional.empty(),
                URI.create("https://blog.playstation.com/2026/12/09/playstation-plus-game-catalog-december/"),
                List.of(new org.bunnys.bunnynexus.consoles.ConsoleCurrent.Game("Hogwarts Legacy", List.of("PS5"), Optional.empty(), Optional.empty(),
                        "https://store.playstation.com/en-us/search/Hogwarts%20Legacy")));
        var art = Optional.of("https://store-images.s-microsoft.com/image/apps.2.jpg?w=800");
        var leaving = new org.bunnys.bunnynexus.consoles.ConsolePage.Shelved(new org.bunnys.bunnynexus.consoles.GamePass.Game("9NBLGGH4R315",
                "Final Fantasy\u2122", art, true, Optional.empty(), Optional.of("Role playing"), 4.5, 900, List.of(),
                Optional.of("https://store-images.s-microsoft.com/image/apps.2c.jpg?w=300")),
                Optional.of(java.time.LocalDate.of(2026, 12, 31)), Optional.empty());
        var leavingUndated = new org.bunnys.bunnynexus.consoles.ConsolePage.Shelved(new org.bunnys.bunnynexus.consoles.GamePass.Game("9PJ06TZX4NMH",
                "Symphonia", Optional.empty(), true, Optional.empty()), Optional.empty(), Optional.empty());
        var coming = new org.bunnys.bunnynexus.consoles.ConsolePage.Shelved(new org.bunnys.bunnynexus.consoles.GamePass.Game("9N8WTRRSQ5FK",
                "Schedule I", Optional.empty(), true, Optional.empty()), Optional.of(java.time.LocalDate.of(2026, 12, 10)), Optional.empty());
        var added = new org.bunnys.bunnynexus.consoles.ConsolePage.Shelved(new org.bunnys.bunnynexus.consoles.GamePass.Game("9NBLGGH1Z7TW",
                "Ori and the Will of the Wisps", Optional.of("https://store-images.s-microsoft.com/image/apps.1.jpg?w=800"), true, Optional.empty(),
                Optional.of("Platformer"), 4.8, 5123, List.of()), Optional.empty(), Optional.of(Instant.parse("2026-11-27T10:00:00Z")));
        var week = new org.bunnys.bunnynexus.consoles.FreePlayDays.Week(java.time.LocalDate.of(2026, 12, 3), java.time.LocalDate.of(2026, 12, 6),
                Optional.of(URI.create("https://news.xbox.com/en-us/2026/12/03/free-play-days-12-03-2026/")),
                Optional.of(URI.create("https://www.purexbox.com/news/2026/12/free-play-days-try-these-xbox-games-for-free-december-3-9")),
                Instant.parse("2026-12-03T16:00:00Z"), List.of(
                new org.bunnys.bunnynexus.consoles.XboxWire.Game("House Flipper 2", Instant.parse("2026-12-07T07:59:00Z"), false, Optional.of("Essential"),
                        Optional.of("9N67Z2D5PHW2"), Optional.of("https://store-images.s-microsoft.com/image/apps.3.jpg?w=800")),
                new org.bunnys.bunnynexus.consoles.XboxWire.Game("Diablo IV Season 16", Instant.parse("2026-12-08T18:00:00Z"), true, Optional.empty())));
        var item = new org.bunnys.bunnynexus.consoles.ConsoleItem("gamerpower:3412", "Destiny 2 Emblem Key", URI.create("https://www.gamerpower.com/destiny-2-emblem-key-giveaway"),
                List.of("PlayStation", "Xbox", "PC"), Optional.of(Instant.parse("2026-12-20T02:00:00Z")), Optional.of("https://www.gamerpower.com/offers/1/x.jpg"));
        return new org.bunnys.bunnynexus.consoles.ConsolePage(List.of(monthly, catalog), List.of(leaving, leavingUndated), List.of(coming), List.of(added),
                Optional.of(week), List.of(item), List.of(
                new org.bunnys.bunnynexus.health.SourceHealth.Status("ps_plus", "PS Plus (PlayStation Blog)", Optional.of(NOW.minusSeconds(300)), false),
                new org.bunnys.bunnynexus.health.SourceHealth.Status("pure_xbox", "Pure Xbox feed", Optional.of(NOW.minusSeconds(50_000)), true)));
    }

    Optional<org.bunnys.bunnynexus.consoles.ConsolePage> consolePage = Optional.of(samplePage());

    /** One approved Switch news item: our own title and label, never Nintendo Life's headline. */
    List<org.bunnys.bunnynexus.nintendo.SwitchNewsStore.Item> switchNews = List.of(new org.bunnys.bunnynexus.nintendo.SwitchNewsStore.Item(
            "3f2a9c1d7e5b4a60", "https://www.nintendolife.com/news/2026/12/example", URI.create("https://www.nintendolife.com/news/2026/12/example"),
            org.bunnys.bunnynexus.nintendo.SwitchNewsRules.Type.TRIAL, List.of("Mario Kart 8 Deluxe"),
            "Mario Kart 8 Deluxe: try it with Switch Online until {date}", "Try until {date}",
            Optional.of(java.time.LocalDate.parse("2026-12-14")), Instant.parse("2026-12-05T09:00:00Z"), Instant.parse("2026-12-05T09:10:00Z"),
            Instant.parse("2026-12-15T00:00:00Z"), org.bunnys.bunnynexus.nintendo.SwitchNewsStore.State.APPROVED,
            Optional.of("Mario Kart 8 Deluxe: try it with Switch Online until 14 December"), Optional.of("Try until 14 Dec"),
            Optional.of("100000000000000001"), true, false, Optional.empty(), Map.of(), Map.of()));
    @Override public List<org.bunnys.bunnynexus.nintendo.SwitchNewsStore.Item> switchNews() { return switchNews; }
    @Override public Optional<org.bunnys.bunnynexus.consoles.ConsolePage> consolePage() { return consolePage; }

    @Override public List<PublicFreebie> free() { return free; }
    @Override public Optional<Instant> freeUpdatedAt() { return freeUpdatedAt; }
    @Override public List<PublicDeal> deals(Optional<DealStore> store) {
        return store.map(s -> deals.stream().filter(d -> d.store() == s).toList()).orElse(deals);
    }
    @Override public Optional<Instant> dealsUpdatedAt() { return dealsUpdatedAt; }
    @Override public Stats stats() { return stats; }
    @Override public Optional<GameDetails> details(String detailsId) { return Optional.ofNullable(details.get(detailsId)); }
}
