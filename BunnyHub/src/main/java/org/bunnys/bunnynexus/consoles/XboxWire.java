package org.bunnys.bunnynexus.consoles;

import org.bson.Document;
import org.w3c.dom.Element;
import org.w3c.dom.NodeList;

import javax.xml.XMLConstants;
import javax.xml.parsers.DocumentBuilderFactory;
import java.io.ByteArrayInputStream;
import java.net.URI;
import java.text.Normalizer;
import java.time.*;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Xbox Wire, Xbox's own news site, read from its public RSS feeds: the "Free Play Days" tag (each week's games and
 * what each needs) and the "Xbox Game Pass" tag (the "Coming to Xbox Game Pass" posts, with arrival and leaving
 * dates). Only what a sentence clearly says is used: a game whose window or requirement can't be read is left out.
 * Pure parsing.
 */
public final class XboxWire {
    static final String HOST = "news.xbox.com";
    static final String FREE_PLAY_FEED = "https://" + HOST + "/en-us/tag/free-play-days/feed/";
    static final String GAME_PASS_FEED = "https://" + HOST + "/en-us/tag/xbox-game-pass/feed/";
    /** Xbox states times in Pacific time. */
    static final ZoneId PACIFIC = ZoneId.of("America/Los_Angeles");

    private XboxWire() {}

    /**
     * One game of a Free Play Days week. {@code until}: when it can no longer be played; {@code exact} false when the
     * post gave only a day (then {@code until} is the end of that day, Pacific time, and only the date is shown).
     * {@code gamePass}: the lowest Game Pass plan the post names as needed ("Essential"), empty when anyone with an
     * Xbox account can play.
     */
    public record Game(String title, Instant until, boolean exact, Optional<String> gamePass, Optional<String> productId, Optional<String> image) {
        public Game(String title, Instant until, boolean exact, Optional<String> gamePass) {
            this(title, until, exact, gamePass, Optional.empty(), Optional.empty());
        }

        Game withImage(String url) { return new Game(title, until, exact, gamePass, productId, Optional.of(url)); }
    }

    /** One Free Play Days post: the week's main window ({@code from} to {@code until}, days) and its games. */
    public record Week(LocalDate from, LocalDate until, URI link, Instant published, List<Game> games) {
        public Week { games = List.copyOf(games); }

        Document toDocument() {
            return new Document("from", from.toString()).append("until", until.toString()).append("link", link.toString())
                    .append("published", Date.from(published)).append("games", games.stream().map(g -> new Document("title", g.title())
                            .append("until", Date.from(g.until())).append("exact", g.exact()).append("gamePass", g.gamePass().orElse(null))
                            .append("productId", g.productId().orElse(null)).append("image", g.image().orElse(null))).toList());
        }

        static Optional<Week> read(Document d) {
            try {
                var link = URI.create(d.getString("link"));
                if (!HOST.equals(link.getHost())) return Optional.empty();
                List<Game> games = d.getList("games", Document.class, List.of()).stream().map(g -> new Game(g.getString("title"),
                        g.getDate("until").toInstant(), g.getBoolean("exact", false), Optional.ofNullable(g.getString("gamePass")),
                        Optional.ofNullable(g.getString("productId")).filter(id -> STORE_ID.matcher(id).matches()),
                        Optional.ofNullable(g.getString("image")).filter(GamePass::imageHost))).toList();
                return Optional.of(new Week(LocalDate.parse(d.getString("from")), LocalDate.parse(d.getString("until")), link,
                        d.getDate("published").toInstant(), games));
            } catch (RuntimeException unreadable) { return Optional.empty(); }
        }
    }

    /** Game Pass dates by {@link #normalize normalized} title, from the newest posts first (a newer post wins). */
    public record Dates(Map<String, LocalDate> leaving, Map<String, LocalDate> coming) {
        public static final Dates NONE = new Dates(Map.of(), Map.of());
        public Dates { leaving = Map.copyOf(leaving); coming = Map.copyOf(coming); }

        Document toDocument() {
            var l = new Document();
            leaving.forEach((k, v) -> l.append(k, v.toString()));
            var c = new Document();
            coming.forEach((k, v) -> c.append(k, v.toString()));
            return new Document("leaving", l).append("coming", c);
        }

        static Dates read(Document d) {
            if (d == null) return NONE;
            try {
                return new Dates(days(d.get("leaving", Document.class)), days(d.get("coming", Document.class)));
            } catch (RuntimeException unreadable) { return NONE; }
        }

        private static Map<String, LocalDate> days(Document d) {
            Map<String, LocalDate> out = new HashMap<>();
            if (d != null) d.forEach((k, v) -> out.put(k, LocalDate.parse((String) v)));
            return out;
        }
    }

    private record Item(String title, URI link, Instant published, List<String> categories, String html) {}

    // ---- Free Play Days

    private static final String MONTHS = "(January|February|March|April|May|June|July|August|September|October|November|December)";
    private static final String DATE = "(?:(?:Mon|Tues|Wednes|Thurs|Fri|Satur|Sun)day,?\\s+)?" + MONTHS + "\\s+(\\d{1,2})(?:st|nd|rd|th)?(?:,?\\s+(\\d{4}))?"
            + "(?:\\s+at\\s+(\\d{1,2})(?::(\\d{2}))?\\s*(am|pm|a\\.m\\.|p\\.m\\.)\\s*(?:PT|PST|PDT)?)?";
    private static final Pattern MAIN = Pattern.compile("^(.+?)\\s+(?:are|is)\\s+available\\s+this\\s+weekend\\s+for\\s+xbox\\s+game\\s+pass\\s+([a-z ,]+?)\\s+members?"
            + "\\s+to\\s+play\\s+from\\s+" + DATE + "\\s+(?:until|through|to)\\s+" + DATE, Pattern.CASE_INSENSITIVE);
    private static final Pattern ANYONE = Pattern.compile("^(?:additionally,?\\s+|also,?\\s+|plus,?\\s+)?(.+?)\\s+(?:is|are)\\s+(?:free\\s+for\\s+all\\s+xbox\\s+members|available\\s+for\\s+everyone)"
            + "\\s+to\\s+try(?:\\s+for\\s+free)?\\s+from\\s+" + DATE + "\\s+(?:until|through|to)\\s+" + DATE, Pattern.CASE_INSENSITIVE);
    private static final Pattern SENTENCE_END = Pattern.compile("(?<=[.!?])\\s+(?=[A-Z])");
    /** The opening words of a post before its first list ("Press start on a free-to-play weekend!"). */
    private static final Pattern LEAD_IN = Pattern.compile("^.*?!\\s+(?=[A-Z0-9])");

    /** The Free Play Days weeks in the feed, newest first; posts that can't be read are skipped. */
    public static List<Week> freePlayWeeks(byte[] rss) {
        List<Week> weeks = new ArrayList<>();
        for (Item item : items(rss)) {
            if (!item.title().toLowerCase(Locale.ROOT).startsWith("free play days") && !item.categories().contains("Free Play Days")) continue;
            try { week(item).ifPresent(weeks::add); }
            catch (RuntimeException unreadable) { /* skip this post */ }
        }
        weeks.sort(Comparator.comparing(Week::published).reversed());
        return weeks;
    }

    static Optional<Week> week(Item item) {
        String text = text(item.html());
        LocalDate published = item.published().atZone(PACIFIC).toLocalDate();
        Map<String, Game> games = new LinkedHashMap<>();
        LocalDate from = null, until = null;
        for (String sentence : SENTENCE_END.split(text)) {
            Matcher main = MAIN.matcher(sentence.strip());
            if (main.find() && from == null) {
                Optional<String> plan = lowestPlan(main.group(2));
                if (plan.isEmpty()) continue;
                Moment start = moment(main, 3, published), end = moment(main, 9, published);
                from = start.day();
                until = end.day();
                for (String title : titles(LEAD_IN.matcher(main.group(1)).replaceFirst("")))
                    games.putIfAbsent(title, new Game(title, end.instant(), end.exact(), plan));
            }
        }
        if (from == null) return Optional.empty();
        // Games anyone can play: these replace a listing in the main sentence.
        for (String sentence : SENTENCE_END.split(text)) {
            Matcher anyone = ANYONE.matcher(sentence.strip());
            if (!anyone.find()) continue;
            Moment end = moment(anyone, 8, published);
            for (String title : titles(anyone.group(1))) games.put(title, new Game(title, end.instant(), end.exact(), Optional.empty()));
        }
        // Each game's store page, from the post's own link on its name.
        var links = storeLinks(item.html());
        List<Game> linked = games.values().stream().map(g -> {
            var id = Optional.ofNullable(links.get(normalize(g.title()))).or(() -> Optional.ofNullable(links.get(base(g.title()))));
            return new Game(g.title(), g.until(), g.exact(), g.gamePass(), id, Optional.empty());
        }).toList();
        return Optional.of(new Week(from, until, item.link(), item.published(), linked));
    }

    static final Pattern STORE_ID = Pattern.compile("^[0-9A-Z]{12}$");
    /** {@code <a href="https://www.xbox.com/en-GB/games/store/diablo-iv/9nqrcd3w41l3">Diablo IV</a>}. */
    private static final Pattern STORE_LINK = Pattern.compile("<a\\s[^>]*href=\"https://(?:www\\.)?xbox\\.com/[a-zA-Z-]{2,5}/games/store/[^/\"]+/([0-9A-Za-z]{12})/?\"[^>]*>(.*?)</a>",
            Pattern.CASE_INSENSITIVE | Pattern.DOTALL);

    /** The product IDs the post links game names to, by {@link #normalize normalized} link text; the first link of a name wins. */
    static Map<String, String> storeLinks(String html) {
        Map<String, String> out = new HashMap<>();
        Matcher m = STORE_LINK.matcher(html);
        while (m.find()) {
            String name = normalize(text(m.group(2)));
            if (!name.isEmpty()) out.putIfAbsent(name, m.group(1).toUpperCase(Locale.ROOT));
        }
        return out;
    }

    private static final Pattern SUFFIX = Pattern.compile("\\s+(?:season\\s+\\d+|game\\s+preview|(?:standard|deluxe|digital\\s+deluxe|ultimate|gold|complete|definitive"
            + "|premium|enhanced|anniversary|special|game\\s+of\\s+the\\s+year|goty|cross\\s+gen|xbox\\s+series\\s+x\\s+s|xbox\\s+one)\\s+edition)$");

    /**
     * A {@link #normalize normalized} title without a season or edition at its end ("Diablo IV Season 16" and "Diablo IV"
     * are both "diablo iv"). Only for finding a game's picture, never for its dates.
     */
    static String base(String title) {
        String s = normalize(title);
        for (int i = 0; i < 2; i++) {
            String next = SUFFIX.matcher(s).replaceFirst("");
            if (next.equals(s) || next.isEmpty()) break;
            s = next;
        }
        return s;
    }

    /** The same game for picture purposes: equal titles, or equal without a season or edition at the end. */
    static boolean sameGame(String a, String b) {
        String na = normalize(a), nb = normalize(b);
        return !na.isEmpty() && (na.equals(nb) || base(a).equals(base(b)));
    }

    /** "Ultimate, Premium and Essential" is "Essential": the lowest plan named. */
    static Optional<String> lowestPlan(String plans) {
        String p = plans.toLowerCase(Locale.ROOT);
        if (p.contains("essential")) return Optional.of("Essential");
        if (p.contains("core")) return Optional.of("Core");
        if (p.contains("standard")) return Optional.of("Standard");
        if (p.contains("premium")) return Optional.of("Premium");
        if (p.contains("ultimate")) return Optional.of("Ultimate");
        return Optional.empty();
    }

    /** "House Flipper 2, Descenders Next and Train Sim World 7" as three titles. Titles with ", " in them are split too. */
    static List<String> titles(String list) {
        List<String> out = new ArrayList<>();
        for (String part : list.split("\\s*,\\s+(?:and\\s+)?|\\s+and\\s+|\\s*&\\s+(?=[A-Z])")) {
            String t = part.strip().replaceAll("^(?:and|plus)\\s+", "").replaceAll("[.!]+$", "").strip();
            if (!t.isEmpty() && t.length() <= 120 && !out.contains(t)) out.add(t);
        }
        return out;
    }

    private record Moment(LocalDate day, Instant instant, boolean exact) {}

    /** The date at {@code group} (month), {@code group+1} (day), {@code +2} (year), {@code +3..+5} (hour, minute, am/pm). */
    private static Moment moment(Matcher m, int group, LocalDate published) {
        Month month = Month.valueOf(m.group(group).toUpperCase(Locale.ROOT));
        int day = Integer.parseInt(m.group(group + 1));
        int year = m.group(group + 2) != null ? Integer.parseInt(m.group(group + 2)) : yearNear(published, month);
        LocalDate date = LocalDate.of(year, month, day);
        if (m.group(group + 3) == null) return new Moment(date, date.atTime(23, 59).atZone(PACIFIC).toInstant(), false);
        int hour = Integer.parseInt(m.group(group + 3)) % 12;
        if (m.group(group + 5).toLowerCase(Locale.ROOT).startsWith("p")) hour += 12;
        int minute = m.group(group + 4) == null ? 0 : Integer.parseInt(m.group(group + 4));
        return new Moment(date, date.atTime(hour, minute).atZone(PACIFIC).toInstant(), true);
    }

    /** A date without a year belongs to the year that puts it closest to the post. */
    static int yearNear(LocalDate published, Month month) {
        int year = published.getYear();
        int diff = month.getValue() - published.getMonthValue();
        if (diff < -6) return year + 1;
        if (diff > 6) return year - 1;
        return year;
    }

    // ---- Game Pass dates

    private static final Pattern LEAVING = Pattern.compile("<h[2-4][^>]*>\\s*(?:<[^>]+>\\s*)*Leaving\\s+" + MONTHS + "\\s+(\\d{1,2})(?:st|nd|rd|th)?\\s*(?:<[^>]+>\\s*)*</h[2-4]>"
            + "(.*?)(?=<h[1-4]|$)", Pattern.CASE_INSENSITIVE | Pattern.DOTALL);
    private static final Pattern LIST_TITLE = Pattern.compile("<li[^>]*>\\s*<em>(.*?)</em>", Pattern.DOTALL);
    /** {@code <strong><em>Title</em> (Cloud, Console, and PC) – December 2</strong>}. */
    private static final Pattern COMING = Pattern.compile("<strong>\\s*<em>((?:(?!</?em>|</?strong>).)*)</em>\\s*(?:\\([^)]*\\)\\s*)*(?:&#8211;|&#8212;|–|—|-)\\s*" + MONTHS + "\\s+(\\d{1,2})(?:st|nd|rd|th)?\\s*</strong>",
            Pattern.CASE_INSENSITIVE | Pattern.DOTALL);

    /** Leaving and arrival dates from the feed's "Coming to Xbox Game Pass" posts; a newer post's date wins. */
    public static Dates gamePassDates(byte[] rss) {
        Map<String, LocalDate> leaving = new HashMap<>(), coming = new HashMap<>();
        List<Item> posts = new ArrayList<>(items(rss));
        posts.sort(Comparator.comparing(Item::published).reversed());
        for (Item item : posts) {
            if (!item.title().toLowerCase(Locale.ROOT).contains("game pass")) continue;
            LocalDate published = item.published().atZone(PACIFIC).toLocalDate();
            try {
                Matcher l = LEAVING.matcher(item.html());
                while (l.find()) {
                    Month month = Month.valueOf(l.group(1).toUpperCase(Locale.ROOT));
                    var day = LocalDate.of(yearNear(published, month), month, Integer.parseInt(l.group(2)));
                    Matcher t = LIST_TITLE.matcher(l.group(3));
                    while (t.find()) { String key = normalize(text(t.group(1))); if (!key.isEmpty()) leaving.putIfAbsent(key, day); }
                }
                Matcher c = COMING.matcher(item.html());
                while (c.find()) {
                    Month month = Month.valueOf(c.group(2).toUpperCase(Locale.ROOT));
                    String key = normalize(text(c.group(1)));
                    if (!key.isEmpty()) coming.putIfAbsent(key, LocalDate.of(yearNear(published, month), month, Integer.parseInt(c.group(3))));
                }
            } catch (RuntimeException unreadable) { /* skip this post */ }
        }
        return new Dates(leaving, coming);
    }

    /**
     * The form titles are matched in: accents and symbols (™, ®, punctuation) dropped, lower case, single spaces.
     * Matching is exact on this form, never fuzzy.
     */
    public static String normalize(String title) {
        String s = Normalizer.normalize(title.replaceAll("[\u2122\u00ae\u00a9\u2120]", ""), Normalizer.Form.NFKD).replaceAll("\\p{M}+", "").toLowerCase(Locale.ROOT)
                .replace("&", " and ").replaceAll("[^a-z0-9]+", " ").strip();
        return s.replaceAll("\\s+", " ");
    }

    // ---- RSS

    private static List<Item> items(byte[] rss) {
        List<Item> out = new ArrayList<>();
        org.w3c.dom.Document xml;
        try {
            var factory = DocumentBuilderFactory.newInstance();
            factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
            factory.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true);
            factory.setExpandEntityReferences(false);
            xml = factory.newDocumentBuilder().parse(new ByteArrayInputStream(rss));
        } catch (Exception unreadable) { return List.of(); }
        NodeList items = xml.getElementsByTagName("item");
        for (int i = 0; i < items.getLength(); i++) {
            try {
                var item = (Element) items.item(i);
                var link = URI.create(tag(item, "link").strip());
                if (!"https".equals(link.getScheme()) || !HOST.equals(link.getHost())) continue;
                var published = ZonedDateTime.parse(tag(item, "pubDate").strip(), DateTimeFormatter.RFC_1123_DATE_TIME).toInstant();
                List<String> categories = new ArrayList<>();
                NodeList cats = item.getElementsByTagName("category");
                for (int c = 0; c < cats.getLength(); c++) categories.add(cats.item(c).getTextContent().strip());
                out.add(new Item(PsPlusPost.spaces(tag(item, "title")).strip(), link, published, categories, tag(item, "content:encoded")));
            } catch (RuntimeException unreadable) { /* skip this item */ }
        }
        return out;
    }

    private static String tag(Element item, String name) {
        NodeList nodes = item.getElementsByTagName(name);
        return nodes.getLength() == 0 ? "" : nodes.item(0).getTextContent();
    }

    /** HTML as plain text: tags removed, entities decoded, " ," joined, single spaces. */
    static String text(String html) {
        String s = html.replaceAll("(?is)<(script|style)[^>]*>.*?</\\1>", " ").replaceAll("<[^>]+>", " ");
        s = s.replace("&#8211;", "–").replace("&#8212;", "—").replace("&#8217;", "’").replace("&#8216;", "‘").replace("&#8220;", "“")
                .replace("&#8221;", "”").replace("&#038;", "&").replace("&amp;", "&").replace("&nbsp;", " ").replace("&#160;", " ")
                .replace("&quot;", "\"").replace("&#39;", "'").replace("&lt;", "<").replace("&gt;", ">").replace(' ', ' ');
        return s.replaceAll("\\s+", " ").replaceAll("\\s+([,.!?:;)])", "$1").strip();
    }
}
