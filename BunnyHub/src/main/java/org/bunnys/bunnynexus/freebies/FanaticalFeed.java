package org.bunnys.bunnynexus.freebies;

import java.io.IOException;
import java.time.Clock;
import java.time.Instant;
import java.util.*;

/**
 * Fanatical's own store as a source ({@link FanaticalIntake}). Each check reads the two listings "only if changed"
 * and supplements them with bounded community tips. Refresh product verdicts periodically for stock and start
 * changes even when the listings never change. Blocking: call from the discovery thread only.
 */
final class FanaticalFeed implements FreebieFeed {
    private final Clock clock;
    private final ConsoleTips.Http http;
    private final FreebieHttp.Calls calls;
    private Set<String> promoted = Set.of(), bannered = Set.of();
    private Set<String> tips = Set.of();
    private Instant refreshAt = Instant.MIN;
    /** The last verdict per named game: its candidate while it is a live giveaway. */
    private final Map<String, Optional<Candidate>> verdicts = new HashMap<>();

    FanaticalFeed(Clock clock) {
        this(clock, new FreebieHttp.Calls());
    }

    private FanaticalFeed(Clock clock, FreebieHttp.Calls calls) {
        this(clock, StoreFetch.create(Set.of(FanaticalIntake.HOST, FanaticalIntake.TIPS.getHost()), FanaticalIntake.MAX_BYTES, calls), calls);
    }

    FanaticalFeed(Clock clock, ConsoleTips.Http http, FreebieHttp.Calls calls) {
        this.clock = clock; this.http = http; this.calls = calls;
    }

    @Override public Provider provider() { return Provider.FANATICAL; }

    @Override public Result poll() {
        Instant now = clock.instant();
        try {
            boolean changed = !now.isBefore(refreshAt);
            var promotions = http.ifChanged(FanaticalIntake.PROMOTIONS);
            if (promotions.isPresent()) {
                var slugs = FanaticalIntake.promoted(promotions.get());
                if (slugs.isEmpty()) { http.rollback(); return failed("invalid Fanatical promotions response"); }
                changed |= !slugs.get().equals(promoted);
                promoted = Set.copyOf(slugs.get());
            }
            var site = http.ifChanged(FanaticalIntake.SITE);
            if (site.isPresent()) {
                var slugs = FanaticalIntake.bannered(site.get());
                if (slugs.isEmpty()) { http.rollback(); return failed("invalid Fanatical site response"); }
                changed |= !slugs.get().equals(bannered);
                bannered = Set.copyOf(slugs.get());
            }
            Set<String> named = new LinkedHashSet<>(bannered);
            named.addAll(promoted);
            try {
                http.ifChanged(FanaticalIntake.TIPS).ifPresent(body -> tips = FanaticalIntake.tips(body));
            } catch (IOException | IllegalArgumentException unavailable) {
                // Keep the previous hints and verify them against Fanatical even when Steam Community is down.
            }
            // A busy feed may push a still-live game off the first page.
            verdicts.forEach((slug, result) -> {
                if (result.flatMap(Candidate::endsAt).filter(now::isBefore).isPresent()) named.add(slug);
            });
            named.addAll(tips);
            boolean complete = named.size() <= FanaticalIntake.MAX_GAMES;
            List<String> games = named.stream().limit(FanaticalIntake.MAX_GAMES).toList();
            verdicts.keySet().retainAll(games);
            List<Candidate> candidates = new ArrayList<>();
            int unreadable = 0;
            for (String slug : games) {
                var known = verdicts.get(slug);
                boolean stale = known == null || changed || known.flatMap(Candidate::endsAt).map(end -> !now.isBefore(end)).orElse(false);
                if (stale) {
                    try { known = FanaticalIntake.candidate(http.get(FanaticalIntake.product(slug)), slug, now); }
                    catch (IllegalArgumentException | IOException unreadablePage) {
                        if (promoted.contains(slug) || bannered.contains(slug) || (known != null && known.isPresent())) unreadable++;
                        continue;
                    }
                    verdicts.put(slug, known);
                }
                known.ifPresent(candidates::add);
            }
            http.commit();
            if (changed && unreadable == 0) refreshAt = now.plusSeconds(600);
            if (unreadable > 0 || !complete)
                return new Result(State.PARTIAL, candidates, Optional.empty(), unreadable > 0
                        ? "partial feed: " + unreadable + " Fanatical game page(s) unreadable" : "partial feed: more Fanatical games than one check reads");
            return new Result(State.COMPLETE, candidates, Optional.empty(), "");
        } catch (IOException failure) {
            http.rollback();
            return failed("network: " + failure.getClass().getSimpleName());
        } catch (RuntimeException invalid) {
            http.rollback();
            return failed("invalid Fanatical response");
        }
    }

    private static Result failed(String problem) { return new Result(State.FAILED, List.of(), Optional.empty(), problem); }

    @Override public void close() { calls.close(); }
}
