package org.bunnys.bunnynexus.botapi;

import java.util.regex.Pattern;

/**
 * A game's own name out of a giveaway title (contract v2): the store, "Key" and "Giveaway" that aggregators add at the
 * end go, everything that belongs to the title stays. Only a bracket that holds exactly a known store or platform name
 * is dropped, and "Key" only after such a bracket or directly after a store's name, so "Life is Strange (Remastered)",
 * "Observer (System Redux)" and "The Golden Key" survive. Discord's posts are unchanged: only the Bot API uses this.
 */
final class PublicTitles {
    private PublicTitles() {}

    private static final String STORE = "(?:Epic Games Store|Epic Games|Epic|Steam|GOG(?:\\.com)?|Ubisoft(?: Connect)?|Uplay|EA(?: App| Play)?|Origin|Battle\\.net"
            + "|Amazon(?: Games| Prime)?|Prime Gaming|itch\\.io|Itchio|IndieGala|Fanatical|Humble(?: Bundle| Store)?|Microsoft Store|Windows Store"
            + "|PlayStation(?: Store)?|PSN|Xbox(?: One| Series X\\|S)?|Nintendo(?: Switch| eShop)?|Switch|Google Play|App Store|Android|iOS|PC|Mobile"
            + "|PC Windows|Stove|DRM-?Free)";
    private static final Pattern GIVEAWAY = Pattern.compile("(?i)\\s+Giveaway$");
    private static final Pattern BRACKET = Pattern.compile("(?i)\\s*[(\\[]\\s*" + STORE + "(?:\\s*[,/&+]\\s*" + STORE + ")*\\s*[)\\]]$");
    /** "Title (Steam) Key" and "Title Steam Key", also in the plural. */
    private static final Pattern KEY = Pattern.compile("(?i)(?:(\\s*[(\\[]\\s*" + STORE + "\\s*[)\\]])|\\s+(?:Steam|GOG|Epic Games|Ubisoft|Origin|EA))\\s+(?:Game\\s+)?Keys?$");
    private static final Pattern KEY_GIVEAWAY = Pattern.compile("(?i)\\bKeys?\\s+Giveaway$");

    static String clean(String raw) {
        if (raw == null) return "";
        String title = raw.strip();
        // Each rule can uncover another: "Title (Epic Games) Giveaway", "Title (Steam) Key Giveaway".
        for (int i = 0; i < 4; i++) {
            String next = GIVEAWAY.matcher(title).replaceFirst("");
            next = KEY.matcher(next).replaceFirst("");
            next = BRACKET.matcher(next).replaceFirst("").strip();
            if (next.isEmpty() || next.equals(title)) break;
            title = next;
        }
        return title;
    }

    /** A key handed out by a site, as the title says it. */
    static boolean key(String raw) {
        if (raw == null) return false;
        String title = raw.strip();
        return KEY_GIVEAWAY.matcher(title).find() || KEY.matcher(GIVEAWAY.matcher(title).replaceFirst("")).find();
    }
}
