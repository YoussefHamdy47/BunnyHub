package org.bunnys.bunnynexus.details;

import okhttp3.Dns;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import org.bson.Document;
import org.bunnys.bunnynexus.freebies.FreebieHttp;
import org.bunnys.bunnynexus.freebies.GamerPowerFeed;

import java.io.IOException;
import java.net.InetAddress;
import java.net.URLEncoder;
import java.net.UnknownHostException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.*;

/**
 * Steam game details from {@code IStoreBrowseService/GetItems} (up to 50 apps a call) and the English tag names from
 * {@code IStoreService/GetTagList} (section 6.6). Both are Steam's public, keyless endpoints the bot already calls.
 *
 * <p>What the real responses carry (captured 2026-11-30, {@code src/test/resources/steam/getitems-details-2026-11-30.json}):
 * the description as BBCode ({@code full_description_bbcode}), tags as IDs with weights, languages, content descriptors
 * and controller support as numeric codes, screenshots and trailers as CDN paths. There is no genre field: genres are
 * the item's tags that are also Steam's store genres. Steam's Metacritic data is never requested.
 */
public final class SteamDetails implements AutoCloseable {
    static final String API = "api.steampowered.com";
    static final int MAX_BATCH = 50, MAX_BYTES = 4 * 1024 * 1024;
    static final Duration TIMEOUT = Duration.ofSeconds(20);
    /** Steam's CDNs for item assets and trailers (checked live 2026-11-30). */
    static final String ASSETS = "https://shared.akamai.steamstatic.com/store_item_assets/", VIDEO = "https://video.akamai.steamstatic.com/store_trailers/";

    /** Steam's store genres: tags with these names are the game's genres. */
    static final List<String> STORE_GENRES = List.of("Action", "Adventure", "Casual", "Indie", "RPG", "Simulation", "Strategy", "Sports",
            "Racing", "Massively Multiplayer", "Free to Play", "Early Access");
    /** Steam's ELanguage codes (its published enum), in English. */
    static final Map<Integer, String> LANGUAGES = Map.ofEntries(Map.entry(0, "English"), Map.entry(1, "German"), Map.entry(2, "French"),
            Map.entry(3, "Italian"), Map.entry(4, "Korean"), Map.entry(5, "Spanish (Spain)"), Map.entry(6, "Simplified Chinese"),
            Map.entry(7, "Traditional Chinese"), Map.entry(8, "Russian"), Map.entry(9, "Thai"), Map.entry(10, "Japanese"),
            Map.entry(11, "Portuguese (Portugal)"), Map.entry(12, "Polish"), Map.entry(13, "Danish"), Map.entry(14, "Dutch"),
            Map.entry(15, "Finnish"), Map.entry(16, "Norwegian"), Map.entry(17, "Swedish"), Map.entry(18, "Hungarian"), Map.entry(19, "Czech"),
            Map.entry(20, "Romanian"), Map.entry(21, "Turkish"), Map.entry(22, "Portuguese (Brazil)"), Map.entry(23, "Bulgarian"),
            Map.entry(24, "Greek"), Map.entry(25, "Arabic"), Map.entry(26, "Ukrainian"), Map.entry(27, "Spanish (Latin America)"),
            Map.entry(28, "Vietnamese"), Map.entry(29, "Indonesian"));
    /** Content descriptor IDs: 1 some nudity or sexual content, 2 frequent violence or gore, 3 adult-only sexual, 4 frequent nudity or sexual, 5 general mature. */
    static final Set<Integer> SEXUAL = Set.of(1, 3, 4), VIOLENT = Set.of(2);
    /** Controller category IDs: 28 full support, 18 partial. */
    static final int FULL_CONTROLLER = 28, PARTIAL_CONTROLLER = 18;

    private final OkHttpClient client = FreebieHttp.client(SteamDetails::lookup, TIMEOUT);
    private final FreebieHttp.Calls calls = new FreebieHttp.Calls();
    private final String userAgent;

    public SteamDetails(String userAgent) { this.userAgent = userAgent; }

    static List<InetAddress> lookup(String host) throws UnknownHostException {
        if (!API.equals(host)) throw new UnknownHostException("Unapproved details host");
        var addresses = Dns.SYSTEM.lookup(host).stream().filter(GamerPowerFeed::isPublic).toList();
        if (addresses.isEmpty()) throw new UnknownHostException("No public details address");
        return addresses;
    }

    static String itemsUrl(Collection<Long> appIds) {
        if (appIds.isEmpty() || appIds.size() > MAX_BATCH) throw new IllegalArgumentException("1 to 50 apps");
        var ids = new StringJoiner(",");
        for (long id : appIds) ids.add("{\"appid\":" + id + "}");
        String input = "{\"ids\":[" + ids + "],\"context\":{\"language\":\"english\",\"country_code\":\"US\"},\"data_request\":{"
                + "\"include_basic_info\":true,\"include_full_description\":true,\"include_screenshots\":true,\"include_trailers\":true,"
                + "\"include_release\":true,\"include_platforms\":true,\"include_tag_count\":20,\"include_supported_languages\":true,"
                + "\"include_ratings\":true,\"include_reviews\":true,\"include_assets\":true}}";
        return "https://" + API + "/IStoreBrowseService/GetItems/v1/?input_json=" + URLEncoder.encode(input, StandardCharsets.UTF_8);
    }

    static String tagListUrl() { return "https://" + API + "/IStoreService/GetTagList/v1/?language=english"; }

    /** One GetItems call: raw body. */
    public byte[] items(Collection<Long> appIds) throws IOException { return get(itemsUrl(appIds)); }

    /** The English tag names. */
    public Map<Integer, String> tagNames() throws IOException { return tagNames(get(tagListUrl())); }

    private byte[] get(String url) throws IOException {
        var request = new Request.Builder().url(url).header("Accept", "application/json").header("User-Agent", userAgent).get().build();
        return calls.execute(client, request, response -> {
            if (response.code() != 200) throw new IOException("HTTP " + response.code());
            byte[] body = response.body().byteStream().readNBytes(MAX_BYTES + 1);
            if (body.length > MAX_BYTES) throw new IOException("response too large");
            return body;
        });
    }

    // ------------------------------------------------------------------ pure parsing

    static Map<Integer, String> tagNames(byte[] body) {
        Map<Integer, String> names = new HashMap<>();
        try {
            for (Document t : Document.parse(new String(body, StandardCharsets.UTF_8)).get("response", Document.class).getList("tags", Document.class, List.of()))
                if (t.get("tagid") instanceof Number id && t.getString("name") != null) names.put(id.intValue(), DetailsText.line(t.getString("name"), 60));
        } catch (RuntimeException unreadable) { return Map.of(); }
        return names;
    }

    /** Details for every game in a GetItems response, by app ID. Unreadable items are skipped. */
    static Map<Long, GameDetails> parse(byte[] body, Map<Integer, String> tagNames, Set<Long> horror, Instant now) {
        Map<Long, GameDetails> out = new LinkedHashMap<>();
        List<Document> items;
        try {
            items = Document.parse(new String(body, StandardCharsets.UTF_8)).get("response", Document.class).getList("store_items", Document.class, List.of());
        } catch (RuntimeException unreadable) { return out; }
        for (Document item : items) {
            try {
                if (!(item.get("appid") instanceof Number appNumber) || !Boolean.TRUE.equals(item.get("success") instanceof Number s ? s.intValue() == 1 : item.get("success")))
                    continue;
                long appId = appNumber.longValue();
                GameDetails d = item(item, appId, tagNames, horror.contains(appId), now);
                if (d != null) out.put(appId, d);
            } catch (RuntimeException skipped) {
                // One odd item never costs the others their details.
            }
        }
        return out;
    }

    private static GameDetails item(Document item, long appId, Map<Integer, String> tagNames, boolean horrorFlag, Instant now) {
        String title = DetailsText.line(item.getString("name"), GameDetails.MAX_TITLE);
        if (title.isEmpty()) return null;
        Document basic = sub(item, "basic_info");
        String shortDescription = DetailsText.line(basic.getString("short_description"), GameDetails.MAX_SHORT);
        List<String> about = DetailsText.paragraphs(item.getString("full_description_bbcode"), GameDetails.MAX_ABOUT);

        List<String> allTags = new ArrayList<>();
        for (Document t : item.getList("tags", Document.class, List.of()))
            if (t.get("tagid") instanceof Number id && tagNames.containsKey(id.intValue())) allTags.add(tagNames.get(id.intValue()));
        List<String> genres = allTags.stream().filter(STORE_GENRES::contains).limit(GameDetails.MAX_GENRES).toList();
        List<String> tags = DetailsText.names(allTags, GameDetails.MAX_TAGS, 60);

        Document release = sub(item, "release");
        String releaseDate = null, releaseText = null;
        if (release.get("steam_release_date") instanceof Number date && date.longValue() > 0)
            releaseDate = LocalDate.ofInstant(Instant.ofEpochSecond(date.longValue()), ZoneOffset.UTC).toString();
        if (release.getString("custom_release_date_message") != null) releaseText = DetailsText.line(release.getString("custom_release_date_message"), 60);
        if (releaseText != null && releaseText.isEmpty()) releaseText = null;

        Document platforms = sub(item, "platforms");
        List<String> systems = new ArrayList<>();
        if (Boolean.TRUE.equals(platforms.get("windows"))) systems.add("windows");
        if (Boolean.TRUE.equals(platforms.get("mac"))) systems.add("mac");
        if (Boolean.TRUE.equals(platforms.get("steamos_linux"))) systems.add("linux");

        List<GameDetails.Screenshot> shots = new ArrayList<>();
        for (Document s : sub(item, "screenshots").getList("all_ages_screenshots", Document.class, List.of())) {
            String file = s.getString("filename");
            if (file == null) continue;
            Optional<String> full = MediaHosts.allowed(ASSETS + file);
            Optional<String> thumb = MediaHosts.allowed(ASSETS + file.replaceFirst("\\.jpg(\\?|$)", ".600x338.jpg$1"));
            if (full.isPresent() && thumb.isPresent()) shots.add(new GameDetails.Screenshot(thumb.get(), full.get()));
            if (shots.size() == GameDetails.MAX_SCREENSHOTS) break;
        }

        GameDetails.Trailer trailer = null;
        for (Document t : sub(item, "trailers").getList("highlights", Document.class, List.of())) {
            if (!Boolean.TRUE.equals(t.get("all_ages"))) continue;
            String poster = t.getString("screenshot_full") == null ? null : MediaHosts.allowed(ASSETS + "steam/apps/" + t.getString("screenshot_full")).orElse(null);
            String mp4 = null, webm = null, hls = null;
            for (Document m : t.getList("microtrailer", Document.class, List.of())) {
                String url = m.getString("filename") == null ? null : MediaHosts.allowed(VIDEO + m.getString("filename")).orElse(null);
                if ("video/mp4".equals(m.getString("type"))) mp4 = url;
                if ("video/webm".equals(m.getString("type"))) webm = url;
            }
            for (Document a : t.getList("adaptive_trailers", Document.class, List.of()))
                if ("hls_h264".equals(a.getString("encoding")) && a.getString("cdn_path") != null)
                    hls = MediaHosts.allowed(VIDEO + a.getString("cdn_path")).orElse(null);
            if (poster != null || mp4 != null || webm != null || hls != null) trailer = new GameDetails.Trailer(poster, mp4, webm, hls);
            break;
        }

        GameDetails.Reviews reviews = null;
        Document summary = sub(sub(item, "reviews"), "summary_filtered");
        if (summary.get("review_count") instanceof Number count && count.longValue() > 0 && summary.get("percent_positive") instanceof Number pct)
            reviews = new GameDetails.Reviews(Math.max(0, Math.min(100, pct.intValue())), count.longValue(),
                    DetailsText.line(summary.getString("review_score_label"), 40));

        Set<Integer> descriptors = new HashSet<>();
        for (Object o : item.getList("content_descriptorids", Object.class, List.of())) if (o instanceof Number n) descriptors.add(n.intValue());
        boolean horror = horrorFlag || allTags.contains("Horror") || allTags.contains("Psychological Horror") || allTags.contains("Survival Horror");
        var mature = new GameDetails.Mature(descriptors.stream().anyMatch(VIOLENT::contains), descriptors.stream().anyMatch(SEXUAL::contains), horror,
                descriptors.stream().sorted().toList());

        List<String> languages = new ArrayList<>();
        for (Document l : item.getList("supported_languages", Document.class, List.of()))
            if (Boolean.TRUE.equals(l.get("supported")) && l.get("elanguage") instanceof Number code && LANGUAGES.containsKey(code.intValue())
                    && !languages.contains(LANGUAGES.get(code.intValue()))) languages.add(LANGUAGES.get(code.intValue()));
        var shown = languages.subList(0, Math.min(languages.size(), GameDetails.MAX_LANGUAGES_SHOWN));

        Set<Integer> controller = new HashSet<>();
        for (Object o : sub(item, "categories").getList("controller_categoryids", Object.class, List.of())) if (o instanceof Number n) controller.add(n.intValue());
        String pad = controller.contains(FULL_CONTROLLER) ? "full" : controller.contains(PARTIAL_CONTROLLER) ? "partial" : null;

        return new GameDetails("steam:" + appId, title, "steam", now, shortDescription, about, genres, tags,
                companies(basic, "developers"), companies(basic, "publishers"), releaseDate, releaseText, systems, shots, trailer, reviews,
                mature, new GameDetails.Languages(shown, languages.size() - shown.size()), pad,
                new GameDetails.Links("https://store.steampowered.com/app/" + appId + "/"), art(sub(item, "assets"), shots));
    }

    /** The store's own art: the card-size capsule first, then the widest pictures (library hero, first screenshot). */
    private static List<String> art(Document assets, List<GameDetails.Screenshot> shots) {
        List<String> out = new ArrayList<>();
        String format = assets.getString("asset_url_format");
        for (String key : List.of("main_capsule", "library_hero_2x")) {
            String file = assets.getString(key);
            if (format == null || file == null || !file.matches("[A-Za-z0-9_./-]{1,200}")) continue;
            MediaHosts.allowed(ASSETS + format.replace("${FILENAME}", file)).ifPresent(out::add);
        }
        if (!shots.isEmpty()) out.add(shots.getFirst().full());
        return out;
    }

    private static List<String> companies(Document basic, String field) {
        List<String> names = new ArrayList<>();
        for (Document c : basic.getList(field, Document.class, List.of())) if (c.getString("name") != null) names.add(c.getString("name"));
        return DetailsText.names(names, GameDetails.MAX_COMPANIES, 100);
    }

    private static Document sub(Document d, String key) {
        Object v = d.get(key);
        return v instanceof Document doc ? doc : new Document();
    }

    @Override public void close() { calls.close(); }
}
