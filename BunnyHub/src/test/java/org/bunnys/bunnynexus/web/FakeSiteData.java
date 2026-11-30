package org.bunnys.bunnynexus.web;

import org.bunnys.bunnynexus.deals.DealStore;
import org.bunnys.bunnynexus.freebies.FreebieStore;

import java.net.URI;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/** Fixed site data for page and API tests (section 13). */
final class FakeSiteData implements SiteData {
    final Clock clock;
    List<PublicFreebie> free = new ArrayList<>();
    List<PublicDeal> deals = new ArrayList<>();
    Stats stats = new Stats(1234, 18, "$312");
    Optional<Instant> freeUpdatedAt;
    Optional<Instant> dealsUpdatedAt;
    Optional<String> invite = Optional.of("https://discord.com/oauth2/authorize?client_id=1&scope=bot");
    long version = 1;

    FakeSiteData(Clock clock) {
        this.clock = clock;
        this.freeUpdatedAt = Optional.of(clock.instant().minusSeconds(180));
        this.dealsUpdatedAt = Optional.of(clock.instant().minusSeconds(3600));
    }

    static PublicFreebie game(String id, String title, FreebieStore store, String image, String claim, Instant ends) {
        return new PublicFreebie(id, title, store, "PC", Optional.of("$19.99"), Optional.ofNullable(ends), false,
                Optional.ofNullable(image).map(URI::create), URI.create(claim), Optional.of(URI.create("https://www.gamerpower.com/" + id.replace(':', '-'))));
    }

    static PublicDeal deal(String id, String title, DealStore store, String url) {
        return new PublicDeal(id, title, store, 1499, 5999, 75, "93% positive", Optional.empty(), URI.create(url), false);
    }

    @Override public long version() { return version; }
    @Override public List<PublicFreebie> free() { return free; }
    @Override public List<PublicDeal> deals(Optional<DealStore> store) {
        return store.map(s -> deals.stream().filter(d -> d.store() == s).toList()).orElse(deals);
    }
    @Override public Stats stats() { return stats; }
    @Override public Optional<Instant> freeUpdatedAt() { return freeUpdatedAt; }
    @Override public Optional<Instant> dealsUpdatedAt() { return dealsUpdatedAt; }
    @Override public Optional<String> inviteUrl() { return invite; }
    @Override public Instant now() { return clock.instant(); }
}
