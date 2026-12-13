package org.bunnys.bunnynexus.details;

import java.util.regex.Pattern;

/**
 * A game's title as shown, on the site and in Discord: the ™ and ® stores add ("Battlefield™ 6", "MySims™") are
 * dropped, and the spaces they leave behind are tidied. Only what is shown changes: stored titles, matching and links
 * keep the store's own spelling. Pure.
 */
public final class GameTitles {
    private GameTitles() {}

    private static final Pattern MARKS = Pattern.compile("\\s*[\u2122\u00ae]");
    /** "(TM)" and "(R)" written out, as some stores do; only in that exact form. */
    private static final Pattern WRITTEN = Pattern.compile("\\s*\\((?:TM|R)\\)(?=\\s|$|[:,.!?)])");

    /** The title without ™ and ®; null stays null. "Battlefield™ 6" is "Battlefield 6", "MySims™: Kingdom" "MySims: Kingdom". */
    public static String plain(String title) {
        if (title == null) return null;
        String out = WRITTEN.matcher(MARKS.matcher(title).replaceAll("")).replaceAll("");
        out = out.replaceAll("[ \\t]{2,}", " ").strip();
        return out.isEmpty() ? title.strip() : out;
    }
}
