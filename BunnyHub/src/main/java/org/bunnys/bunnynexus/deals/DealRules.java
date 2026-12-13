package org.bunnys.bunnynexus.deals;

import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * What counts as a deal, and the order deals are shown in. Pure: the same rows always give the same list. Every game
 * on sale is a deal, whatever its discount or rating (unrated games rank last); free games never are (they belong to
 * /free-games).
 */
final class DealRules {
    /**
     * How many players' reviews one critic review stands for when ranking: critics are few, but each played the whole
     * game. Without it, a game 40 critics scored 90 would rank below every Steam deal; with it, it ranks like one
     * 8,000 players rated 90%.
     */
    static final int CRITIC_WEIGHT = 200;

    private DealRules() {}

    /** On sale for real money: a price above zero and below the usual price. */
    static boolean qualifies(Deal deal) {
        return deal.saleCents() > 0 && deal.saleCents() < deal.normalCents();
    }

    /** Qualifying rows, one per game per store (a later, cheaper row replaces the earlier one), best first. All of them. */
    static List<Deal> rank(List<Deal> rows) {
        Map<String, Deal> games = new LinkedHashMap<>();
        for (Deal row : rows) {
            if (!qualifies(row)) continue;
            Deal shown = games.get(row.id());
            if (shown == null) {
                games.put(row.id(), row);
            } else if (row.saleCents() < shown.saleCents()) {
                games.put(row.id(), row);
            }
        }
        return byRelevance(List.copyOf(games.values()));
    }

    /**
     * How sure the store's reviews make us that the game is good: the lower bound of the 95% Wilson interval of its share
     * of positive reviews (Steam's percent positive, GOG's stars out of 5). Few reviews pull it down: 5 stars from
     * 2 reviews scores about 0.34, 4.7 stars from 100,000 about 0.94. Same scale for both stores.
     */
    static double score(Deal deal) {
        double positive = deal.rating() / (deal.store().stars ? 50.0 : 100.0);
        double n = audience(deal);
        if (n <= 0) return 0;
        double z = 1.96, z2 = z * z;
        double centre = positive + z2 / (2 * n);
        double spread = z * Math.sqrt(positive * (1 - positive) / n + z2 / (4 * n * n));
        return Math.max(0, (centre - spread) / (1 + z2 / n));
    }

    /** {@link #score} in whole points: games within a point of each other count as equally rated. */
    static int ratingPoints(Deal deal) { return (int) Math.floor(score(deal) * 100 + 1e-9); }

    /**
     * Points a tenfold larger audience is worth: a game with ten times the reviews ranks like one rated
     * {@value} points higher. Steam rounds percent positive, so past a few thousand reviews the rating alone cannot
     * tell a 98% indie game from a 92% one that a million people played. With this, Red Dead Redemption 2 (92%,
     * 875K reviews) leads TOEM (99%, 10K).
     */
    static final double POPULARITY = 8;

    /** {@link #score} in points plus {@link #POPULARITY} per tenfold reviews: well loved by many people ranks first. */
    static double relevance(Deal deal) {
        return score(deal) * 100 + POPULARITY * Math.log10(Math.max(1, audience(deal)));
    }

    /** Reviews counted as players' reviews: a critic review counts {@link #CRITIC_WEIGHT} times. */
    static double audience(Deal deal) { return deal.critics() ? (double) deal.reviews() * CRITIC_WEIGHT : deal.reviews(); }

    /** {@link #relevance} in whole points: games within a point of each other count as equal. */
    static int relevancePoints(Deal deal) { return (int) Math.floor(relevance(deal) + 1e-9); }

    /**
     * Best first: relevance (rating, confidence in it and how many people played, by the point), then the bigger
     * discount, then the lower price after the discount. The exact relevance and the ID only settle what is left, so
     * the order is stable whatever order the stores list games in.
     */
    static final Comparator<Deal> ORDER = Comparator.comparingInt(DealRules::relevancePoints).reversed()
            .thenComparing(Comparator.comparingInt(Deal::percentOff).reversed())
            .thenComparingLong(Deal::saleCents)
            .thenComparing(Comparator.comparingDouble(DealRules::relevance).reversed())
            .thenComparing(Deal::id);

    static List<Deal> byRelevance(List<Deal> deals) {
        return deals.stream().sorted(ORDER).toList();
    }
}
