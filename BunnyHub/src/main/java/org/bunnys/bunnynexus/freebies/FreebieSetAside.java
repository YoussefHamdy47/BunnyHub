package org.bunnys.bunnynexus.freebies;

import org.bunnys.utils.BunnyLog;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.function.Consumer;

/**
 * The rule that an offer never disappears silently: every report that gets no review card says why in the log, as a
 * warning (always printed, so Railway shows it). Feeds repeat the same report every few minutes, so each reason is
 * logged once per offer and reason per process, not once per poll. Never logs provider text beyond the offer's ID,
 * launcher and the title already stored.
 */
final class FreebieSetAside {
    private FreebieSetAside() {}

    /** Keys already logged; bounded so a long uptime with a busy feed stays flat. */
    private static final int REMEMBERED = 5000;
    private static final Map<String, Boolean> LOGGED = Collections.synchronizedMap(new LinkedHashMap<>(256, 0.75f, true) {
        @Override protected boolean removeEldestEntry(Map.Entry<String, Boolean> eldest) { return size() > REMEMBERED; }
    });
    static volatile Consumer<String> log = BunnyLog::warning;

    /** Logs "[Freebies] Set aside, no review card: {@code what}: {@code why}" once per {@code key} and reason. */
    static void note(String key, String what, String why) {
        if (LOGGED.putIfAbsent(key + "|" + why, Boolean.TRUE) != null) return;
        log.accept("[Freebies] Set aside, no review card: " + what + ": " + why);
    }

    /** How many listings of another kind one log line names; the rest are counted. */
    static final int NAMED = 5;

    /**
     * GamerPower listings of another kind (DLC, loot, beta): one short line about those not logged before, with their
     * count and the first {@value #NAMED} IDs. A listing already logged is never logged again in this process.
     */
    static void otherKinds(java.util.List<String> idsAndKinds) {
        var fresh = idsAndKinds.stream().filter(k -> LOGGED.putIfAbsent("kind|" + k, Boolean.TRUE) == null).toList();
        if (fresh.isEmpty()) return;
        log.accept("[Freebies] Set aside, no review card: GamerPower " + fresh.size() + " listing(s) that are not games: "
                + String.join(", ", fresh.subList(0, Math.min(NAMED, fresh.size())))
                + (fresh.size() > NAMED ? " and " + (fresh.size() - NAMED) + " more" : ""));
    }

    /** Something worth saying every time, such as an offer put back in review. */
    static void tell(String text) { log.accept("[Freebies] " + text); }

    /** For tests. */
    static void forget() { LOGGED.clear(); }

    /** "Title (offer id, source identity)" from a stored offer, for a log line. */
    static String describe(org.bson.Document offer, String identity) {
        String title = offer.getString("title");
        String safe = title == null ? "untitled" : title.replaceAll("[\\p{Cntrl}]", " ").strip();
        if (safe.length() > 80) safe = safe.substring(0, 79) + "…";
        return "\"" + safe + "\" (" + offer.getString("_id") + ", " + identity + ")";
    }
}
