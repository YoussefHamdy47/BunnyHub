package org.bunnys.bunnynexus.freebies;

import java.net.URI;
import java.time.*;
import java.util.*;

/** Provider-neutral discovery. Provider adapters own validation; no candidate grants approval. */
interface FreebieFeed extends AutoCloseable {
    enum Provider {
        GAMERPOWER("gamerpower", "GamerPower"), EPIC("epic", "Epic Games"), STEAM("steam", "Steam"),
        /** Store keys Fanatical gives away ({@link FanaticalFeed}). */
        FANATICAL("fanatical", "Fanatical"),
        /** GOG's home page giveaway ({@link GogFeed}). */
        GOG("gog", "GOG"),
        /** Console games the owner added from a news tip ({@link ConsoleTips}); never polled, so never ended by absence. */
        CONSOLE("console", "Console store");
        final String id, label;
        Provider(String id, String label) { this.id = id; this.label = label; }
    }
    enum State { COMPLETE, PARTIAL, FAILED }
    record Candidate(Provider provider, String sourceId, FreebieStore store, String platforms, String title,
                     String description, String instructions, Optional<String> worth, Optional<URI> image,
                     URI claimPage, URI sourcePage, Optional<Instant> startsAt, Optional<Instant> endsAt,
                     String region, Optional<URI> storePage, Optional<String> seller) {
        public Candidate {
            Objects.requireNonNull(provider); Objects.requireNonNull(sourceId); Objects.requireNonNull(store);
            Objects.requireNonNull(startsAt); Objects.requireNonNull(endsAt); Objects.requireNonNull(region);
            Objects.requireNonNull(storePage); Objects.requireNonNull(seller);
        }
        /** Without a known seller (the store's publisher name, used to confirm a Steam rating match). */
        Candidate(Provider provider, String sourceId, FreebieStore store, String platforms, String title,
                  String description, String instructions, Optional<String> worth, Optional<URI> image,
                  URI claimPage, URI sourcePage, Optional<Instant> startsAt, Optional<Instant> endsAt,
                  String region, Optional<URI> storePage) {
            this(provider, sourceId, store, platforms, title, description, instructions, worth, image, claimPage, sourcePage,
                    startsAt, endsAt, region, storePage, Optional.empty());
        }
        Candidate(Provider provider, String sourceId, FreebieStore store, String platforms, String title,
                  String description, String instructions, Optional<String> worth, Optional<URI> image,
                  URI claimPage, URI sourcePage, Optional<Instant> startsAt, Optional<Instant> endsAt, String region) {
            this(provider, sourceId, store, platforms, title, description, instructions, worth, image, claimPage, sourcePage,
                    startsAt, endsAt, region, Optional.empty());
        }
        String identity() { return provider.id + ":" + sourceId; }
        /** A copy carrying a resolved official store page (GamerPower's redirect target), the only verified link to a product. */
        Candidate withStorePage(URI page) {
            return new Candidate(provider, sourceId, store, platforms, title, description, instructions, worth, image,
                    claimPage, sourcePage, startsAt, endsAt, region, Optional.of(page), seller);
        }
        /** The normalized Epic product slug from an official product link, when this report has one. */
        Optional<String> productSlug() {
            return storePage.flatMap(EpicLinks::productSlug).or(() -> EpicLinks.productSlug(claimPage))
                    .or(() -> EpicLinks.productSlug(sourcePage));
        }
        /** The exact catalog offer of an Epic promotions row ({@code namespace:offerId:start:end}). */
        Optional<EpicLinks.Offer> epicOffer() {
            // A vault promotion identifies a teaser, never a purchasable catalog offer.
            if (provider != Provider.EPIC || sourceId.startsWith("vault/")) return Optional.empty();
            String[] parts = sourceId.split(":", 3);
            try { return parts.length == 3 ? Optional.of(new EpicLinks.Offer(parts[0], parts[1])) : Optional.empty(); }
            catch (IllegalArgumentException invalid) { return Optional.empty(); }
        }
        static Candidate from(GamerPowerIntake.Candidate c) {
            return new Candidate(Provider.GAMERPOWER, c.sourceItemId(), FreebieStore.fromPlatforms(c.platforms()),
                    c.platforms(), c.title(), c.description(), c.instructions(), c.worth(), c.image(), c.claimLink(),
                    c.sourcePage(), Optional.empty(), FreebieOffer.endInstant(c), "Not specified by source");
        }
    }
    record Result(State state, List<Candidate> candidates, Optional<Duration> retryAfter, String problem) {
        public Result { candidates = List.copyOf(candidates); }
        boolean complete() { return state == State.COMPLETE; }
    }
    Provider provider();
    Result poll();
    @Override void close();
}

