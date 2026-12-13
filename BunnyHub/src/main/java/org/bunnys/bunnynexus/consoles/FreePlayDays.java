package org.bunnys.bunnynexus.consoles;

import java.net.URI;
import java.time.Instant;
import java.time.LocalDate;
import java.time.Month;
import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Free Play Days weeks from both sources as one list: Xbox Wire (Xbox's own post, with each game and what it needs)
 * and Pure Xbox (the weekly roundup, the backup). Two posts about the same week (their first days at most a day apart)
 * are one week: Xbox Wire's games and dates, with Pure Xbox's link kept as the backup. A week only Pure Xbox has shows
 * its dates and link and no games. Pure.
 */
public final class FreePlayDays {
    private FreePlayDays() {}

    /**
     * One week. {@code games} is empty when only Pure Xbox has it. {@code until}: the last day of the week's main
     * window; a game can end later ({@link XboxWire.Game#until}).
     */
    public record Week(LocalDate from, LocalDate until, Optional<URI> xboxWire, Optional<URI> pureXbox, Instant published,
                       List<XboxWire.Game> games) {
        public Week { games = List.copyOf(games); }

        /** The end of the week's window, Pacific time; or a later game's end. */
        public Instant ends() {
            Instant end = until.atTime(23, 59).atZone(XboxWire.PACIFIC).toInstant();
            for (var g : games) if (g.until().isAfter(end)) end = g.until();
            return end;
        }
    }

    private static final Pattern RANGE = Pattern.compile("(January|February|March|April|May|June|July|August|September|October|November|December)\\s+(\\d{1,2})"
            + "\\s*(?:-|–|—|to)\\s*(?:(January|February|March|April|May|June|July|August|September|October|November|December)\\s+)?(\\d{1,2})", Pattern.CASE_INSENSITIVE);

    /** Pure Xbox's "December 3-9" or "November 27 - December 1", in the year nearest the post; empty when unreadable. */
    static Optional<LocalDate[]> range(FreeWeekend weekend) {
        Matcher m = RANGE.matcher(weekend.dates());
        if (!m.find()) return Optional.empty();
        try {
            var published = weekend.published().atZone(XboxWire.PACIFIC).toLocalDate();
            Month first = Month.valueOf(m.group(1).toUpperCase(Locale.ROOT));
            Month last = m.group(3) == null ? first : Month.valueOf(m.group(3).toUpperCase(Locale.ROOT));
            var from = LocalDate.of(XboxWire.yearNear(published, first), first, Integer.parseInt(m.group(2)));
            var until = LocalDate.of(XboxWire.yearNear(published, last), last, Integer.parseInt(m.group(4)));
            if (until.isBefore(from)) until = until.plusYears(1);
            return Optional.of(new LocalDate[]{from, until});
        } catch (RuntimeException unreadable) { return Optional.empty(); }
    }

    /** Every week from both sources, newest first. */
    public static List<Week> merge(List<XboxWire.Week> wire, List<FreeWeekend> pure) {
        List<Week> weeks = new ArrayList<>();
        for (var w : wire) weeks.add(new Week(w.from(), w.until(), Optional.of(w.link()), Optional.empty(), w.published(), w.games()));
        for (var p : pure) {
            var dates = range(p);
            if (dates.isEmpty()) continue;
            LocalDate from = dates.get()[0];
            int same = -1;
            for (int i = 0; i < weeks.size(); i++)
                if (Math.abs(weeks.get(i).from().toEpochDay() - from.toEpochDay()) <= 1) { same = i; break; }
            if (same >= 0) {
                var w = weeks.get(same);
                if (w.pureXbox().isEmpty()) weeks.set(same, new Week(w.from(), w.until(), w.xboxWire(), Optional.of(p.link()), w.published(), w.games()));
            } else weeks.add(new Week(from, dates.get()[1], Optional.empty(), Optional.of(p.link()), p.published(), List.of()));
        }
        weeks.sort(Comparator.comparing(Week::from).reversed());
        return weeks;
    }

    /** The newest week still running at {@code now}, if any. */
    public static Optional<Week> current(List<Week> weeks, Instant now) {
        return weeks.stream().filter(w -> !w.from().atStartOfDay(XboxWire.PACIFIC).toInstant().isAfter(now) && w.ends().isAfter(now)).findFirst();
    }

    /** When the newest week was posted by either source: what "no post for 15 days" is measured from. */
    public static Optional<Instant> newestPost(List<Week> weeks) {
        return weeks.stream().map(Week::published).max(Comparator.naturalOrder());
    }
}
