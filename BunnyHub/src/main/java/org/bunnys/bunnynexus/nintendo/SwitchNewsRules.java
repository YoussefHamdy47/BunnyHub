package org.bunnys.bunnynexus.nintendo;

import java.time.*;
import java.time.format.TextStyle;
import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Which Nintendo Life headlines are worth the owner's look, and what we would post for them. Nintendo Life is a tip
 * source only: its headline and description are read here to decide the type, find game names and a date, and are
 * then dropped. What we post is ours: a title built from a fixed pattern per type, filled with facts (game names,
 * dates), and a label. A name we can't find is left as a blank ({@code {game}}) for the owner to fill in.
 *
 * <p>Pure: no I/O.
 */
public final class SwitchNewsRules {
    private SwitchNewsRules() {}

    /**
     * The kinds of news, each with our own title pattern, label and how long an item stays. {@code fixedPattern}: the
     * title is the pattern filled with names only, no free text, so automatic posting may later be switched on for it.
     * Trials and sales are never automatic: their label depends on a date read from free text.
     */
    public enum Type {
        NSO("nso", "Switch Online addition", "Switch Online adds {games}", "With Switch Online", Duration.ofDays(14), true, false),
        TRIAL("trial", "Game Trial", "{game}: try it with Switch Online until {date}", "Try until {date}", Duration.ofDays(7), false, true),
        F2P("f2p", "Free-to-play launch", "{game}: free to play", "Free to play", Duration.ofDays(7), false, false),
        DEMO("demo", "Free demo", "{game}: free demo out now", "Free demo", Duration.ofDays(7), false, false),
        SALE("sale", "eShop sale", "{sale}: eShop sale until {date}", "eShop sale until {date}", Duration.ofDays(7), false, false);

        public final String id, name, titlePattern, labelPattern;
        public final Duration keep;
        /** Only the pattern and names: may post automatically once the owner switches that on. */
        public final boolean fixedPattern;
        /** The label needs an end date. */
        public final boolean needsDate;

        Type(String id, String name, String titlePattern, String labelPattern, Duration keep, boolean fixedPattern, boolean needsDate) {
            this.id = id; this.name = name; this.titlePattern = titlePattern; this.labelPattern = labelPattern; this.keep = keep;
            this.fixedPattern = fixedPattern; this.needsDate = needsDate;
        }

        /** Needs a membership, is a trial or is a sale: never called "free". */
        public boolean neverFree() { return this == NSO || this == TRIAL || this == SALE; }

        /** Never posted automatically, whatever the approval rate. */
        public boolean reviewOnly() { return !fixedPattern; }

        public static Optional<Type> byId(String id) { return Arrays.stream(values()).filter(t -> t.id.equals(id)).findFirst(); }
    }

    /**
     * What a headline matched: our proposed title and label (blanks left as {@code {game}}, {@code {games}},
     * {@code {sale}} or {@code {date}}), the game names found, the end date found, and when the item stops being offered.
     */
    public record Match(Type type, List<String> games, Optional<LocalDate> until, String title, String label, Instant expiresAt) {
        public Match { games = List.copyOf(games); }
        /** Every blank is filled: nothing for the owner to type. */
        public boolean complete() { return !SwitchNewsRules.hasBlank(title) && !SwitchNewsRules.hasBlank(label); }
    }

    private static final int I = Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE;
    private static final Pattern SWITCH_ONLINE = Pattern.compile("\\b(nintendo\\s+)?switch\\s+online\\b|\\bNSO\\b", I);
    private static final Pattern ADDS = Pattern.compile("\\b(adds?|added|joins?|joining|now available|coming|arrives?|arriving|launch(es)?)\\b", I);
    private static final Pattern LIBRARY = Pattern.compile("\\b(NES|SNES|N64|Nintendo 64|Game ?Boy( Advance| Color)?|GBA|GameCube|Mega Drive|Genesis|"
            + "Virtual Boy|Expansion Pack|classics?|retro)\\b", I);
    private static final Pattern TRIAL = Pattern.compile("\\bgame\\s+trials?\\b", I);
    private static final Pattern FREE_TRIAL = Pattern.compile("\\bfree\\s+trial\\b", I);
    private static final Pattern F2P = Pattern.compile("\\bfree[- ]to[- ]play\\b", I);
    private static final Pattern RELEASED = Pattern.compile("\\b(out now|available now|now available|launch(es|ed)?|shadow[- ]?drop(s|ped)?|is now|arrives?|released?|drops?|now live|live now)\\b", I);
    private static final Pattern DEMO = Pattern.compile("\\bdemo\\b", I);
    private static final Pattern DEMO_OUT = Pattern.compile("\\b(out now|available|drops?|dropped|now live|live now|free|released?|arrives?|download)\\b", I);
    private static final Pattern ESHOP = Pattern.compile("\\beshop\\b", I);
    private static final Pattern SALE = Pattern.compile("\\b(sale|deals)\\b", I);

    /** The type a Nintendo Life item is, or empty when it isn't one we look at. The first type that matches wins. */
    public static Optional<Type> type(String headline, String description, String link) {
        String h = Objects.requireNonNullElse(headline, ""), all = h + " " + Objects.requireNonNullElse(description, "");
        if (TRIAL.matcher(all).find() || (FREE_TRIAL.matcher(all).find() && SWITCH_ONLINE.matcher(all).find())) return Optional.of(Type.TRIAL);
        if (SWITCH_ONLINE.matcher(h).find() && ADDS.matcher(h).find() && LIBRARY.matcher(all).find()) return Optional.of(Type.NSO);
        if (F2P.matcher(h).find() && RELEASED.matcher(all).find()) return Optional.of(Type.F2P);
        if (DEMO.matcher(h).find() && DEMO_OUT.matcher(all).find()) return Optional.of(Type.DEMO);
        if (ESHOP.matcher(h).find() && SALE.matcher(h).find()) return Optional.of(Type.SALE);
        if (link != null && link.contains("/guides/") && SALE.matcher(h).find() && ESHOP.matcher(all).find()) return Optional.of(Type.SALE);
        return Optional.empty();
    }

    /** The whole decision for one item: empty when it isn't one we look at. {@code published}: when Nintendo Life posted it. */
    public static Optional<Match> match(String headline, String description, String link, Instant published, Instant now) {
        var type = type(headline, description, link);
        if (type.isEmpty()) return Optional.empty();
        String h = clean(headline);
        List<String> games = games(type.get(), h);
        Optional<LocalDate> until = type.get() == Type.TRIAL || type.get() == Type.SALE
                ? endDate(h + " " + Objects.requireNonNullElse(description, ""), LocalDate.ofInstant(now, ZoneOffset.UTC)) : Optional.empty();
        String title = fill(type.get().titlePattern, games, until, type.get() == Type.SALE ? saleName(h) : Optional.empty());
        String label = fill(type.get().labelPattern, games, until, Optional.empty());
        if (!type.get().needsDate && until.isEmpty()) label = label.replace(" until {date}", "");
        Instant from = published.isAfter(now) ? now : published;
        Instant expires = until.map(d -> d.plusDays(1).atStartOfDay(ZoneOffset.UTC).toInstant()).orElse(from.plus(type.get().keep));
        return Optional.of(new Match(type.get(), games, until, title, label, expires));
    }

    // ---- game names: facts, from the headline's shape only ----------------------------------------------------------

    private static final Pattern NSO_JOIN = Pattern.compile("^(.+?)\\s+(?:join|joins|are joining|is joining|come to|comes to|are coming to|is coming to|"
            + "arrive on|arrives on|arrive|arrives|now available on|available on|added to|land on|lands on)\\s+(?:the\\s+)?(?:nintendo\\s+)?switch online\\b", I);
    private static final Pattern NSO_ADDS = Pattern.compile("switch online(?:\\s*\\+\\s*expansion pack)?(?:'s\\s+\\w+(?:\\s+\\w+)?\\s+library)?\\s+(?:adds|has added|is adding|gets)\\s+(.+?)$", I);
    private static final Pattern TRIAL_NAME = Pattern.compile("(?:game trial|free trial)[^:]*:\\s*(.+?)$|^(.+?)\\s+is\\s+(?:the\\s+)?(?:next\\s+|latest\\s+)?(?:nintendo\\s+)?switch online\\s+(?:game\\s+)?trial", I);
    private static final Pattern F2P_NAME = Pattern.compile("^(.+?)\\s+(?:is|goes|launches|launched|shadow[- ]?drops|arrives|is now|is out now|out now)\\b.*free[- ]to[- ]play|^free[- ]to[- ]play\\s+(.+?)\\s+(?:is|launches|arrives|out)\\b", I);
    private static final Pattern DEMO_NAME = Pattern.compile("^(.+?)(?:'s|’s)?\\s+(?:free\\s+)?(?:switch\\s+)?demo\\b|\\bdemo\\s+for\\s+(.+?)\\s+(?:is|now|out|available|drops|arrives)\\b", I);
    /** A count or a kind of thing rather than names ("Three Game Boy Classics"): no names found. */
    private static final Pattern GENERIC = Pattern.compile("\\b(one|two|three|four|five|six|seven|eight|nine|ten|\\d+|more|new|another|classics?|games|titles|"
            + "these|some|several|batch|wave|retro)\\b", I);

    static List<String> games(Type type, String headline) {
        Matcher m;
        return switch (type) {
            case NSO -> {
                m = NSO_JOIN.matcher(headline);
                if (m.find()) yield names(m.group(1));
                m = NSO_ADDS.matcher(headline);
                yield m.find() ? names(m.group(1)) : List.of();
            }
            case TRIAL -> (m = TRIAL_NAME.matcher(headline)).find() ? name(first(m)) : List.of();
            case F2P -> (m = F2P_NAME.matcher(headline)).find() ? name(first(m)) : List.of();
            case DEMO -> (m = DEMO_NAME.matcher(headline)).find() ? name(first(m)) : List.of();
            case SALE -> List.of();
        };
    }

    private static String first(Matcher m) {
        for (int g = 1; g <= m.groupCount(); g++) if (m.group(g) != null) return m.group(g);
        return "";
    }

    private static List<String> name(String raw) {
        String n = tidy(raw);
        return plausible(n) ? List.of(n) : List.of();
    }

    /** "A, B And C" as three names; nothing at all if any of them doesn't look like a name. */
    private static List<String> names(String raw) {
        String list = tidy(raw).replaceAll("(?i)\\s+(to|on|for|in)\\s+(the\\s+)?(nintendo\\s+)?(switch|nso|expansion pack).*$", "");
        List<String> out = new ArrayList<>();
        for (String part : list.split("(?i)\\s*,\\s*|\\s+(?:and|&)\\s+")) {
            String n = tidy(part);
            if (n.isEmpty()) continue;
            if (!plausible(n)) return List.of();
            out.add(n);
        }
        return out.size() > 8 ? List.of() : out;
    }

    private static String tidy(String raw) {
        String n = Objects.requireNonNullElse(raw, "").strip()
                .replaceAll("^(?i)(nintendo\\s+switch\\s+online(\\s*\\+\\s*expansion pack)?\\s*:?\\s*|news:\\s*|round up:\\s*)", "")
                .replaceAll("[\"“”‘’']+$", "").replaceAll("^[\"“”‘’']+", "")
                .replaceAll("[.!?:,;]+$", "").strip();
        return n.replaceAll("\\s+", " ");
    }

    private static boolean plausible(String n) {
        return n.length() >= 2 && n.length() <= 60 && !GENERIC.matcher(n).find() && Character.isLetterOrDigit(n.codePointAt(0))
                && !n.toLowerCase(Locale.ROOT).startsWith("nintendo switch online") && n.split(" ").length <= 8;
    }

    private static Optional<String> saleName(String headline) {
        Matcher m = Pattern.compile("^(?:guide:\\s*)?(?:.*?)['‘“\"]([^'’”\"]{3,40})['’”\"]\\s+(?:eshop\\s+)?sale", I).matcher(headline);
        return m.find() ? Optional.of(tidy(m.group(1))).filter(SwitchNewsRules::plausibleSale) : Optional.empty();
    }

    private static boolean plausibleSale(String n) { return n.length() >= 3 && n.length() <= 40; }

    // ---- dates ------------------------------------------------------------------------------------------------------

    private static final String MONTHS = "(jan(?:uary)?|feb(?:ruary)?|mar(?:ch)?|apr(?:il)?|may|june?|july?|aug(?:ust)?|sep(?:t(?:ember)?)?|oct(?:ober)?|nov(?:ember)?|dec(?:ember)?)";
    private static final Pattern DAY_MONTH = Pattern.compile("\\b(?:until|till|ends?|ending|runs? until|through|to)\\s+(?:on\\s+)?(?:\\w+day,?\\s+)?(\\d{1,2})(?:st|nd|rd|th)?\\s+(?:of\\s+)?" + MONTHS + "\\b", I);
    private static final Pattern MONTH_DAY = Pattern.compile("\\b(?:until|till|ends?|ending|runs? until|through|to)\\s+(?:on\\s+)?(?:\\w+day,?\\s+)?" + MONTHS + "\\s+(\\d{1,2})(?:st|nd|rd|th)?\\b", I);

    /** The end date the text gives ("until 15th December", "ends December 15"), the next such day from {@code today}. */
    static Optional<LocalDate> endDate(String text, LocalDate today) {
        Matcher m = DAY_MONTH.matcher(text);
        if (m.find()) return day(Integer.parseInt(m.group(1)), m.group(2), today);
        m = MONTH_DAY.matcher(text);
        if (m.find()) return day(Integer.parseInt(m.group(2)), m.group(1), today);
        return Optional.empty();
    }

    private static Optional<LocalDate> day(int day, String month, LocalDate today) {
        String m3 = month.substring(0, 3).toLowerCase(Locale.ROOT);
        for (Month candidate : Month.values())
            if (candidate.getDisplayName(TextStyle.SHORT, Locale.ENGLISH).toLowerCase(Locale.ROOT).startsWith(m3)) {
                try {
                    var date = LocalDate.of(today.getYear(), candidate, day);
                    // Up to a month back is this year (a sale that already ended); otherwise a past day means next year.
                    if (date.isBefore(today.minusDays(31))) date = date.plusYears(1);
                    return Optional.of(date);
                } catch (DateTimeException impossible) { return Optional.empty(); }
            }
        return Optional.empty();
    }

    // ---- our text ---------------------------------------------------------------------------------------------------

    /** "Sat 19 Dec": the date as our cards write it. */
    public static String plainDay(LocalDate d) {
        return d.getDayOfWeek().getDisplayName(TextStyle.SHORT, Locale.ENGLISH) + " " + d.getDayOfMonth() + " "
                + d.getMonth().getDisplayName(TextStyle.SHORT, Locale.ENGLISH);
    }

    static String fill(String pattern, List<String> games, Optional<LocalDate> until, Optional<String> sale) {
        String out = pattern;
        if (!games.isEmpty()) {
            out = out.replace("{games}", joined(games)).replace("{game}", games.getFirst());
        }
        if (until.isPresent()) out = out.replace("{date}", plainDay(until.get()));
        if (sale.isPresent()) out = out.replace("{sale}", sale.get());
        return out;
    }

    static String joined(List<String> names) {
        if (names.size() == 1) return names.getFirst();
        return String.join(", ", names.subList(0, names.size() - 1)) + " and " + names.getLast();
    }

    private static final Pattern BLANK = Pattern.compile("\\{(game|games|sale|date)}");

    public static boolean hasBlank(String text) { return text != null && BLANK.matcher(text).find(); }

    private static final Pattern FREE = Pattern.compile("\\bfree\\b", I);

    /**
     * Why the owner's title and label can't be posted, or empty when they can: no blanks left, a sensible length, and
     * never "free" for something that needs a membership, is a trial or is a sale; a trial says until when.
     */
    public static Optional<String> problem(Type type, String title, String label, Optional<LocalDate> until) {
        if (title == null || title.isBlank()) return Optional.of("Type a title.");
        if (title.strip().length() > 120) return Optional.of("Keep the title under 120 characters.");
        if (label == null || label.isBlank()) return Optional.of("Type a label.");
        if (label.strip().length() > 40) return Optional.of("Keep the label under 40 characters.");
        if (hasBlank(title) || hasBlank(label)) return Optional.of("Fill in the blanks in braces, such as {game}, first.");
        if (type.neverFree() && (FREE.matcher(title).find() || FREE.matcher(label).find()))
            return Optional.of("Don't call this free: it " + (type == Type.SALE ? "is a sale." : type == Type.TRIAL ? "is a trial." : "needs Switch Online."));
        if (type.needsDate && until.isEmpty()) return Optional.of("Give the date the trial ends.");
        return Optional.empty();
    }

    /** Headline text for matching: entities and spacing tidied. */
    static String clean(String headline) {
        return Objects.requireNonNullElse(headline, "").replace("&amp;", "&").replace("&#039;", "'").replace("&quot;", "\"")
                .replaceAll("\\s+", " ").strip();
    }
}
