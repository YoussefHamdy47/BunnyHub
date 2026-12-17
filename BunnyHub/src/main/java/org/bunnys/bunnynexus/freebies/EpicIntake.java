package org.bunnys.bunnynexus.freebies;

import com.fasterxml.jackson.core.*;
import org.bson.Document;
import java.net.URI;
import java.time.*;
import java.util.*;

/** Strict parser for the public en-US/US promotions response captured on 2026-10-13. */
final class EpicIntake {
    /** The longest timed bonus accepted for an already-free game; Epic's giveaways run one to two weeks. */
    static final Duration BONUS_MAX = Duration.ofDays(31);
    static final URI ENDPOINT = URI.create("https://store-site-backend-static.ak.epicgames.com/freeGamesPromotions?locale=en-US&country=US&allowCountries=US");
    private static final JsonFactory JSON = JsonFactory.builder().enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION)
            .streamReadConstraints(StreamReadConstraints.builder().maxNestingDepth(24).maxStringLength(16384)
                    .maxNameLength(128).maxNumberLength(20).maxDocumentLength(GamerPowerIntake.MAX_BYTES)
                    .maxTokenCount(100000).build()).build();

    FreebieFeed.Result decode(byte[] bytes, Instant now) {
        if (bytes.length > GamerPowerIntake.MAX_BYTES) return failed();
        try {
            // Validate bounds, duplicate properties and a single JSON root before BSON's convenient tree reader.
            try (var parser = JSON.createParser(bytes)) {
                if (parser.nextToken() != JsonToken.START_OBJECT) return failed();
                parser.skipChildren();
                if (parser.nextToken() != null) return failed();
            }
            Document root = Document.parse(new String(bytes, java.nio.charset.StandardCharsets.UTF_8));
            // Epic often reports errors for a few items (a failed price lookup) next to valid data. The rows are still
            // usable, but such a response is never complete, so it can't be evidence that an offer ended.
            boolean degraded = root.containsKey("errors") || root.containsKey("extensions");
            Document search = doc(doc(root, "data"), "Catalog");
            search = doc(search, "searchStore");
            List<Document> rows = list(search, "elements");
            Document paging = doc(search, "paging");
            if (rows.size() > 500 || number(paging, "total") != rows.size() || number(paging, "count") < rows.size()) return failed();
            List<FreebieFeed.Candidate> candidates = new ArrayList<>();
            Set<String> ids = new HashSet<>(); int rejected = 0;
            for (Document row : rows) {
                try {
                    String identity = identifier(row, "namespace") + ":" + identifier(row, "id");
                    if (!ids.add(identity)) return failed();
                    candidate(row, now, identity).ifPresent(candidates::add);
                } catch (RuntimeException invalid) { rejected++; }
            }
            boolean complete = rejected == 0 && !degraded;
            return new FreebieFeed.Result(complete ? FreebieFeed.State.COMPLETE : FreebieFeed.State.PARTIAL, candidates, Optional.empty(),
                    complete ? "" : rejected > 0 ? "partial feed: " + rejected + " rejected item(s)" : "Epic reported errors for some items");
        } catch (Exception invalid) { return failed(); }
    }

    private Optional<FreebieFeed.Candidate> candidate(Document row, Instant now, String identity) {
        String type = text(row, "offerType", 64);
        // Epic reveals holiday games through a vault placeholder. Only the product slug points to the real game.
        boolean vault = type.equals("OTHERS") && row.containsKey("categories")
                && list(row, "categories").stream().anyMatch(c -> "freegames/vaulted".equals(c.get("path")));
        if (!type.equals("BASE_GAME") && !vault) return Optional.empty();
        if (!(row.get("isCodeRedemptionOnly") instanceof Boolean)) throw new IllegalArgumentException();
        if (!text(row, "status", 32).equals("ACTIVE") || (!vault && row.getBoolean("isCodeRedemptionOnly"))) return Optional.empty();
        for (String field : List.of("countriesBlacklist", "countriesWhitelist")) {
            if (!row.containsKey(field)) continue;
            List<String> countries = row.getList(field, String.class);
            if (countries == null) throw new IllegalArgumentException();
            if (field.equals("countriesBlacklist") ? countries.contains("US") : !countries.isEmpty() && !countries.contains("US"))
                return Optional.empty();
        }
        if (!row.containsKey("promotions")) throw new IllegalArgumentException();
        if (row.get("promotions") == null) return Optional.empty();
        Document promotions = doc(row, "promotions");
        for (Document group : list(promotions, "upcomingPromotionalOffers"))
            for (Document promotion : list(group, "promotionalOffers")) validatePromotion(promotion);
        List<Document> groups = list(promotions, "promotionalOffers");
        Instant start = null, end = null;
        for (Document group : groups) for (Document promotion : list(group, "promotionalOffers")) {
            validatePromotion(promotion);
            Instant a = Instant.parse(text(promotion, "startDate", 40)), b = Instant.parse(text(promotion, "endDate", 40));
            if (!a.isBefore(b)) throw new IllegalArgumentException();
            Document discount = doc(promotion, "discountSetting");
            if (!text(discount, "discountType", 32).equals("PERCENTAGE") || number(discount, "discountPercentage") != 0) continue;
            if (now.isBefore(a) || !now.isBefore(b)) continue;
            if (start != null) throw new IllegalArgumentException(); // Ambiguous overlapping promotion windows.
            start = a; end = b;
        }
        if (start == null) return Optional.empty();
        Document price = doc(doc(row, "price"), "totalPrice");
        long original = number(price, "originalPrice");
        if (number(price, "discountPrice") != 0 || original < 0 || number(price, "voucherDiscount") != 0)
            return Optional.empty();
        // A game that is already free to play is listed only for a timed giveaway of its own (Epic's 0% promotion), which is
        // an in-game bonus bundle claimed through Epic. Ordinary free-to-play listings carry no active promotion and never
        // get here; a promotion longer than a giveaway runs is not treated as one.
        boolean bonus = !vault && original == 0;
        if ((bonus || vault) && Duration.between(start, end).compareTo(BONUS_MAX) > 0) return Optional.empty();
        if (!text(price, "currencyCode", 3).equals("USD")) throw new IllegalArgumentException();
        URI page;
        if (vault) {
            String slug = row.getString("productSlug");
            if (slug == null || slug.equals("[]") || slug.equals("free-games")
                    || text(row, "title", 256).strip().toLowerCase(Locale.ROOT).startsWith("mystery game"))
                return Optional.empty();
            page = EpicLinks.productPage(text(row, "productSlug", 200));
            identity = "vault/" + identity;
        } else {
            List<String> slugs = list(row, "offerMappings").stream().filter(m -> "productHome".equals(m.getString("pageType")))
                    .map(m -> text(m, "pageSlug", 200)).distinct().toList();
            if (slugs.size() != 1) throw new IllegalArgumentException();
            page = EpicLinks.productPage(slugs.getFirst());
        }
        Optional<URI> image = list(row, "keyImages").stream().filter(i -> "OfferImageWide".equals(i.getString("type")))
                .map(i -> safeImage(i.getString("url"))).flatMap(Optional::stream).findFirst();
        return Optional.of(new FreebieFeed.Candidate(FreebieFeed.Provider.EPIC, identity + ":" + start + ":" + end, FreebieStore.EPIC,
                "PC, Epic Games Store", text(row, "title", 256), text(row, "description", 8000), bonus ? FreebieOffer.BONUS_STEPS : "",
                bonus || vault ? Optional.empty() : Optional.of(usd(original)), image, page, page, Optional.of(start), Optional.of(end),
                "US (en-US); availability elsewhere may differ", Optional.empty(), vault ? Optional.empty() : seller(row)));
    }
    /**
     * The games Epic lists as free in a promotion that has not started yet, soonest first. Read leniently: a row that
     * does not parse (a "Mystery Game" without a store page, say) is skipped, and an unusable body gives no games.
     */
    static List<FreebieUpcoming> upcoming(byte[] bytes, Instant now) {
        if (bytes == null || bytes.length > GamerPowerIntake.MAX_BYTES) return List.of();
        try {
            Document root = Document.parse(new String(bytes, java.nio.charset.StandardCharsets.UTF_8));
            List<FreebieUpcoming> games = new ArrayList<>();
            Set<String> seen = new HashSet<>();
            for (Document row : list(doc(doc(doc(root, "data"), "Catalog"), "searchStore"), "elements")) {
                try {
                    if (!"BASE_GAME".equals(row.getString("offerType")) || !(row.get("promotions") instanceof Document promotions)) continue;
                    Instant start = null, end = null;
                    for (Document group : list(promotions, "upcomingPromotionalOffers"))
                        for (Document promotion : list(group, "promotionalOffers")) {
                            Document discount = doc(promotion, "discountSetting");
                            if (!"PERCENTAGE".equals(discount.getString("discountType")) || number(discount, "discountPercentage") != 0) continue;
                            Instant a = Instant.parse(text(promotion, "startDate", 40)), b = Instant.parse(text(promotion, "endDate", 40));
                            if (!a.isAfter(now) || !a.isBefore(b)) continue;
                            if (start == null || a.isBefore(start)) { start = a; end = b; }
                        }
                    if (start == null) continue;
                    List<String> slugs = list(row, "offerMappings").stream().filter(m -> "productHome".equals(m.getString("pageType")))
                            .map(m -> text(m, "pageSlug", 200)).distinct().toList();
                    if (slugs.size() != 1 || !slugs.getFirst().matches("[a-z0-9]+(?:-[a-z0-9]+)*") || !seen.add(slugs.getFirst())) continue;
                    Optional<URI> image = list(row, "keyImages").stream().filter(i -> "OfferImageWide".equals(i.getString("type")))
                            .map(i -> safeImage(i.getString("url"))).flatMap(Optional::stream).findFirst();
                    games.add(new FreebieUpcoming(text(row, "title", 256), URI.create("https://store.epicgames.com/en-US/p/" + slugs.getFirst()),
                            image, start, end));
                } catch (RuntimeException unusable) { /* skip this row */ }
            }
            games.sort(Comparator.comparing(FreebieUpcoming::start));
            return List.copyOf(games);
        } catch (RuntimeException unusable) { return List.of(); }
    }

    /** Epic's seller (usually the publisher), read leniently: it only confirms a rating match, never decides an offer. */
    private static Optional<String> seller(Document row) {
        try {
            var seller = row.get("seller", Document.class);
            String name = seller == null ? null : seller.getString("name");
            return name == null || name.isBlank() || name.length() > 128 ? Optional.empty() : Optional.of(name.strip());
        } catch (RuntimeException unreadable) { return Optional.empty(); }
    }

    private static void validatePromotion(Document promotion) {
        Instant start = Instant.parse(text(promotion, "startDate", 40)), end = Instant.parse(text(promotion, "endDate", 40));
        if (!start.isBefore(end)) throw new IllegalArgumentException();
        Document discount = doc(promotion, "discountSetting");
        text(discount, "discountType", 32);
        long percentage = number(discount, "discountPercentage");
        if (percentage < 0 || percentage > 100) throw new IllegalArgumentException();
    }
    /** Epic reports prices in cents; the card shows the usual list price, e.g. {@code $19.99}. */
    static String usd(long cents) {
        return "$" + (cents / 100) + "." + String.format("%02d", cents % 100);
    }

    static Optional<URI> safeImage(String value) {
        try {
            URI uri = URI.create(value);
            return value.length() <= 512 && "https".equals(uri.getScheme()) && "cdn1.epicgames.com".equals(uri.getHost())
                    && uri.getRawUserInfo() == null && uri.getPort() == -1 && uri.getRawQuery() == null && uri.getRawFragment() == null
                    && uri.getRawPath().matches("/[A-Za-z0-9/_.-]+") && !uri.getRawPath().contains("..") ? Optional.of(uri) : Optional.empty();
        } catch (RuntimeException invalid) { return Optional.empty(); }
    }
    private static Document doc(Document parent, String name) { return Objects.requireNonNull(parent.get(name, Document.class)); }
    private static List<Document> list(Document parent, String name) { return Objects.requireNonNull(parent.getList(name, Document.class)); }
    private static long number(Document parent, String name) {
        Object value = parent.get(name);
        if (!(value instanceof Integer || value instanceof Long)) throw new IllegalArgumentException();
        return ((Number) value).longValue();
    }
    private static String text(Document parent, String name, int limit) {
        String value = parent.getString(name);
        if (value == null || value.isBlank() || value.length() > limit) throw new IllegalArgumentException();
        return value;
    }
    private static String identifier(Document row, String name) {
        String value = text(row, name, 64);
        if (!value.matches("[a-zA-Z0-9_-]{1,64}")) throw new IllegalArgumentException();
        return value;
    }
    private static FreebieFeed.Result failed() {
        return new FreebieFeed.Result(FreebieFeed.State.FAILED, List.of(), Optional.empty(), "invalid Epic promotions envelope");
    }
}

