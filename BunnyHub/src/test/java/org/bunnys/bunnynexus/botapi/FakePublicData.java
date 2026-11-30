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
final class FakePublicData implements PublicData {
    static final Instant NOW = Instant.parse("2026-11-30T12:00:00Z");

    List<PublicFreebie> free = new ArrayList<>();
    List<PublicDeal> deals = new ArrayList<>();
    Stats stats = new Stats(1234, 18, "$312");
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
                celeste.endEstimated(), celeste.image(), celeste.claim(), celeste.horror(), Optional.of("epic:celeste"), List.of()));
        data.free.add(game("gamerpower:1", "Dark Halls", FreebieStore.STEAM, null, "https://store.steampowered.com/app/1",
                null, true));
        data.free.add(game("gamerpower:2", "Pocket Racer", FreebieStore.ANDROID, "https://img.example.com/racer.png",
                "https://play.google.com/store/apps/details?id=racer", Instant.parse("2026-12-02T00:00:00Z"), false));
        data.deals.add(new PublicDeal("steam:1145360", "Hades", DealStore.STEAM, 624, 2499, 75, "97% positive", Optional.empty(),
                URI.create("https://store.steampowered.com/app/1145360/"), Optional.of("steam:1145360"), List.of("Indie", "Action")));
        data.deals.add(deal("steam:620", "Portal 2", DealStore.STEAM, "https://store.steampowered.com/app/620"));
        GameDetails hades = org.bunnys.bunnynexus.details.DetailsFixtures.hades();
        data.details.put(hades.id(), hades);
        data.deals.add(new PublicDeal("gog:1207658924", "The Witcher 3", DealStore.GOG, 999, 3999, 75, "rated 4.8/5",
                Optional.of(Instant.parse("2026-12-07T00:00:00Z")), URI.create("https://www.gog.com/game/the_witcher_3")));
        return data;
    }

    @Override public List<PublicFreebie> free() { return free; }
    @Override public Optional<Instant> freeUpdatedAt() { return freeUpdatedAt; }
    @Override public List<PublicDeal> deals(Optional<DealStore> store) {
        return store.map(s -> deals.stream().filter(d -> d.store() == s).toList()).orElse(deals);
    }
    @Override public Optional<Instant> dealsUpdatedAt() { return dealsUpdatedAt; }
    @Override public Stats stats() { return stats; }
    @Override public Optional<GameDetails> details(String detailsId) { return Optional.ofNullable(details.get(detailsId)); }
}
