package org.bunnys.bunnynexus.consolegames;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.bunnys.bunnynexus.details.DetailsText;
import org.bunnys.bunnynexus.details.GameDetails;
import org.bunnys.bunnynexus.details.MediaHosts;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * A console game's details from its own store, from reads the bot already makes: the Microsoft Store catalog (the
 * same {@code displaycatalog} products read as Game Pass) and the PlayStation Store's product page (the page the deals
 * read for ratings). Only the store's own facts and media are kept: its description, pictures, trailer, release date,
 * companies, genres, players' star rating and ESRB rating. Never third-party text. Pure.
 */
public final class ConsoleGameDetails {
    private ConsoleGameDetails() {}

    /** The store players' average out of 5, and how many rated. */
    public record Rating(double stars, long count) {}

    /**
     * What a read gives. {@code esrb}: the ESRB rating's letters ({@code E}, {@code E10}, {@code T}, {@code M},
     * {@code AO}, {@code RP}), empty when the store gives none. {@code art}: the store's wide art, best first.
     */
    public record Fetched(GameDetails details, Optional<Rating> rating, Optional<String> esrb) {}

    static final int MAX_BYTES = 4 * 1024 * 1024;
    private static final ObjectMapper JSON = new ObjectMapper();

    /** {@code mature}, {@code adult} or {@code none} from the ESRB rating, as for Steam games in contract v6; empty when not known. */
    public static Optional<String> level(Optional<String> esrb) {
        return esrb.map(r -> switch (r) {
            case "AO" -> "adult";
            case "M" -> "mature";
            case "RP" -> null;
            default -> "none";
        });
    }

    // ---- Xbox ---------------------------------------------------------------------------------------------------------

    private static final Map<String, String> XBOX_ESRB = Map.of("ESRB:E", "E", "ESRB:E10", "E10", "ESRB:T", "T", "ESRB:M", "M", "ESRB:AO", "AO",
            "ESRB:RP", "RP", "ESRB:EC", "E");

    /** One product from a {@code displaycatalog} answer (which may hold several); empty when it isn't there or has no title. */
    public static Optional<Fetched> xbox(byte[] body, String productId, Instant now) {
        if (body == null || body.length > MAX_BYTES) return Optional.empty();
        try {
            for (JsonNode p : JSON.readTree(new String(body, StandardCharsets.UTF_8)).path("Products")) {
                if (!productId.equals(p.path("ProductId").asText())) continue;
                JsonNode local = p.path("LocalizedProperties").path(0), market = p.path("MarketProperties").path(0);
                String title = DetailsText.line(local.path("ProductTitle").asText(""), GameDetails.MAX_TITLE);
                if (title.isEmpty()) return Optional.empty();
                List<String> shots = new ArrayList<>(), art = new ArrayList<>();
                Map<String, String> byPurpose = new LinkedHashMap<>();
                for (JsonNode img : local.path("Images")) {
                    String url = https(img.path("Uri").asText(""));
                    if (url == null || MediaHosts.allowed(url).isEmpty()) continue;
                    String purpose = img.path("ImagePurpose").asText("");
                    if ("Screenshot".equals(purpose)) { if (img.path("Width").asInt() >= 1280) shots.add(url); }
                    else byPurpose.putIfAbsent(purpose, url);
                }
                for (String purpose : List.of("SuperHeroArt", "TitledHeroArt", "BoxArt", "Poster"))
                    Optional.ofNullable(byPurpose.get(purpose)).ifPresent(art::add);
                GameDetails.Trailer trailer = null;
                for (JsonNode v : local.path("CMSVideos")) {
                    if (!"trailer".equalsIgnoreCase(v.path("VideoPurpose").asText())) continue;
                    String hls = MediaHosts.allowed(v.path("HLS").asText("")).orElse(null);
                    if (hls == null) continue;
                    String poster = Optional.ofNullable(https(v.path("PreviewImage").path("Uri").asText(""))).flatMap(MediaHosts::allowed).orElse(null);
                    trailer = new GameDetails.Trailer(poster == null ? null : poster + "?w=1280", null, null, hls);
                    break;
                }
                Set<String> platforms = new LinkedHashSet<>();
                for (JsonNode sku : p.path("DisplaySkuAvailabilities"))
                    for (JsonNode a : sku.path("Availabilities"))
                        for (JsonNode pl : a.path("Conditions").path("ClientConditions").path("AllowedPlatforms")) {
                            String name = pl.path("PlatformName").asText();
                            if ("Windows.Xbox".equals(name)) platforms.add("xbox");
                            if ("Windows.Desktop".equals(name)) platforms.add("pc");
                        }
                List<String> genres = new ArrayList<>();
                for (JsonNode c : p.path("Properties").path("Categories")) genres.add(c.asText());
                if (genres.isEmpty() && !p.path("Properties").path("Category").asText("").isEmpty()) genres.add(p.path("Properties").path("Category").asText());
                String release = date(market.path("OriginalReleaseDate").asText(""));
                Optional<String> esrb = Optional.empty();
                for (JsonNode r : market.path("ContentRatings"))
                    if ("ESRB".equals(r.path("RatingSystem").asText())) esrb = Optional.ofNullable(XBOX_ESRB.get(r.path("RatingId").asText()));
                Optional<Rating> rating = Optional.empty();
                for (JsonNode u : market.path("UsageData"))
                    if ("AllTime".equals(u.path("AggregateTimeSpan").asText()) && u.path("RatingCount").asLong() > 0)
                        rating = Optional.of(new Rating(Math.round(u.path("AverageRating").asDouble() * 10) / 10.0, u.path("RatingCount").asLong()));
                String store = "https://www.xbox.com/en-US/games/store/x/" + productId;
                var details = details("xbox:" + productId, title, "xbox", now, local.path("ShortDescription").asText(""),
                        local.path("ProductDescription").asText(""), genres, names(local.path("DeveloperName").asText("")),
                        names(local.path("PublisherName").asText("")), release, List.copyOf(platforms), shots, "?w=640", "?w=1920", trailer, esrb, store, art);
                return Optional.of(new Fetched(details, rating, esrb));
            }
        } catch (Exception unreadable) { return Optional.empty(); }
        return Optional.empty();
    }

    // ---- PlayStation --------------------------------------------------------------------------------------------------

    private static final Pattern PS_CACHE = Pattern.compile("<script id=\"env:[^\"]{1,80}\" type=\"application/json\">(.*?)</script>", Pattern.DOTALL);
    private static final Map<String, String> PS_ESRB = Map.of("ESRB_EVERYONE", "E", "ESRB_EVERYONE_10", "E10", "ESRB_TEEN", "T", "ESRB_MATURE", "M",
            "ESRB_ADULTS_ONLY", "AO", "ESRB_RATING_PENDING", "RP", "ESRB_EARLY_CHILDHOOD", "E");

    /**
     * The product page's own data: its components' caches merged, then the product and its concept. Empty when the page
     * has no such product or no name.
     */
    public static Optional<Fetched> playstation(byte[] body, String productId, Instant now) {
        if (body == null || body.length > MAX_BYTES) return Optional.empty();
        try {
            Map<String, Map<String, JsonNode>> merged = new HashMap<>();
            Matcher m = PS_CACHE.matcher(new String(body, StandardCharsets.UTF_8));
            while (m.find()) {
                JsonNode cache;
                try { cache = JSON.readTree(m.group(1)).path("cache"); } catch (Exception skip) { continue; }
                for (var e : cache.properties()) {
                    var into = merged.computeIfAbsent(e.getKey(), k -> new LinkedHashMap<>());
                    // Components ask for different fields: the first value wins, but a longer list (all the media, not just the cover) replaces a shorter one.
                    for (var f : e.getValue().properties())
                        into.merge(f.getKey(), f.getValue(), (old, next) -> old.isArray() && next.isArray() && next.size() > old.size() ? next : old);
                }
            }
            var product = merged.get("Product:" + productId);
            if (product == null) return Optional.empty();
            String title = DetailsText.line(text(product.get("name")), GameDetails.MAX_TITLE);
            if (title.isEmpty()) return Optional.empty();
            Map<String, JsonNode> concept = Optional.ofNullable(product.get("concept")).map(c -> merged.get(c.path("__ref").asText())).orElse(Map.of());
            String shortText = "", longText = "";
            for (JsonNode d : Optional.ofNullable(product.get("descriptions")).orElse(JSON.createArrayNode())) {
                if ("SHORT".equals(d.path("type").asText()) && shortText.isEmpty()) shortText = d.path("value").asText("");
                if ("LONG".equals(d.path("type").asText()) && longText.isEmpty()) longText = d.path("value").asText("");
            }
            List<String> shots = new ArrayList<>(), art = new ArrayList<>();
            Map<String, String> byRole = new LinkedHashMap<>();
            GameDetails.Trailer trailer = null;
            for (JsonNode media : List.of(Optional.ofNullable(product.get("media")).orElse(JSON.createArrayNode()),
                    Optional.ofNullable(concept.get("media")).orElse(JSON.createArrayNode()))) {
                for (JsonNode x : media) {
                    String url = MediaHosts.allowed(x.path("url").asText("")).orElse(null);
                    if (url == null) continue;
                    String role = x.path("role").asText("");
                    if ("VIDEO".equals(x.path("type").asText())) {
                        if (trailer == null && url.toLowerCase(Locale.ROOT).contains(".mp4")) trailer = new GameDetails.Trailer(null, url, null, null);
                    } else if ("SCREENSHOT".equals(role)) { if (!shots.contains(url)) shots.add(url); }
                    else byRole.putIfAbsent(role, url);
                }
            }
            for (String role : List.of("MASTER", "GAMEHUB_COVER_ART", "SIXTEEN_BY_NINE_BANNER", "BACKGROUND"))
                Optional.ofNullable(byRole.get(role)).ifPresent(art::add);
            List<String> genres = new ArrayList<>();
            for (JsonNode g : Optional.ofNullable(product.get("localizedGenres")).or(() -> Optional.ofNullable(concept.get("localizedGenres"))).orElse(JSON.createArrayNode()))
                genres.add(g.path("value").asText(""));
            List<String> platforms = new ArrayList<>();
            for (JsonNode pl : Optional.ofNullable(product.get("platforms")).orElse(JSON.createArrayNode())) {
                String slug = pl.asText("").toLowerCase(Locale.ROOT);
                if (slug.matches("ps[0-9]|psvr2?")) platforms.add(slug);
            }
            Optional<String> esrb = Optional.ofNullable(product.get("contentRating")).map(r -> PS_ESRB.get(r.path("name").asText()));
            Optional<Rating> rating = Optional.ofNullable(product.get("starRating")).filter(r -> r.path("totalRatingsCount").asLong() > 0)
                    .map(r -> new Rating(Math.round(r.path("averageRating").asDouble() * 10) / 10.0, r.path("totalRatingsCount").asLong()));
            String store = "https://store.playstation.com/en-us/product/" + productId;
            var details = details("playstation:" + productId, title, "playstation", now, shortText, longText, genres, List.of(),
                    names(text(product.get("publisherName"))), date(text(product.get("releaseDate"))), platforms, shots, "?w=640", "?w=1920",
                    trailer, esrb, store, art);
            return Optional.of(new Fetched(details, rating, esrb));
        } catch (Exception unreadable) { return Optional.empty(); }
    }

    // ---- shared -------------------------------------------------------------------------------------------------------

    private static GameDetails details(String id, String title, String source, Instant now, String shortText, String longText, List<String> genres,
                                       List<String> developers, List<String> publishers, String release, List<String> platforms, List<String> shots,
                                       String thumb, String full, GameDetails.Trailer trailer, Optional<String> esrb, String store, List<String> art) {
        List<String> about = DetailsText.paragraphs(longText, GameDetails.MAX_ABOUT);
        String lead = DetailsText.line(shortText, GameDetails.MAX_SHORT);
        // A short text that only repeats the title, or a slogan of a few words, says nothing: the first paragraph is the lead then.
        if (lead.equalsIgnoreCase(title) || lead.split("\\s+").length < 6) lead = "";
        var cleanGenres = DetailsText.names(genres, GameDetails.MAX_GENRES, 40);
        boolean horror = cleanGenres.stream().anyMatch(g -> g.toLowerCase(Locale.ROOT).contains("horror"));
        var screenshots = shots.stream().limit(GameDetails.MAX_SCREENSHOTS).map(u -> new GameDetails.Screenshot(sized(u, thumb), sized(u, full))).toList();
        // ESRB, not Steam's descriptors: the console level is carried beside the details, so descriptors stay unknown here.
        var mature = new GameDetails.Mature(false, "AO".equals(esrb.orElse("")), horror, null);
        return new GameDetails(id, title, source, now, lead.isEmpty() ? null : lead, about, cleanGenres, List.of(),
                DetailsText.names(developers, GameDetails.MAX_COMPANIES, 120), DetailsText.names(publishers, GameDetails.MAX_COMPANIES, 120),
                release, null, platforms, screenshots, trailer, null, mature, new GameDetails.Languages(List.of(), 0), null, new GameDetails.Links(store),
                art.stream().map(u -> sized(u, full)).distinct().limit(4).toList());
    }

    /** The store's picture at a width: both stores take {@code ?w=}. A URL that already has a query is kept as it is. */
    static String sized(String url, String query) { return url.contains("?") ? url : url + query; }

    private static String https(String url) {
        if (url == null || url.isEmpty()) return null;
        return url.startsWith("//") ? "https:" + url : url;
    }

    private static String text(JsonNode n) { return n == null || n.isNull() ? "" : n.asText(""); }

    private static List<String> names(String raw) { return raw == null || raw.isBlank() ? List.of() : List.of(raw.strip()); }

    /** The day of an ISO time, or of a plain date; null when unreadable or a placeholder far in the past or future. */
    static String date(String raw) {
        if (raw == null || raw.isBlank()) return null;
        try {
            LocalDate day = raw.length() == 10 ? LocalDate.parse(raw) : OffsetDateTime.parse(raw.replaceFirst("(\\.\\d{1,9})\\d*Z$", "$1Z")).toLocalDate();
            return day.getYear() < 1970 || day.getYear() > 2100 ? null : day.toString();
        } catch (RuntimeException unreadable) { return null; }
    }
}
