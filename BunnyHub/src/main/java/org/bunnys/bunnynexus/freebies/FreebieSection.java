package org.bunnys.bunnynexus.freebies;

import java.util.EnumSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;

/**
 * Groups launchers for owner review and for server settings. The major PC storefronts are the priority section:
 * their reviews go to the main review channel, and the other sections' go to the second review channel when one is
 * set. Servers configure one channel, role and launcher set per section.
 *
 * <p>The code is a stable one-character id used inside component ids and stored DM settings; never reuse or rename
 * one. {@code c} was the old single Console section: it is never reused, and anything still holding it is read as
 * all three consoles ({@link #decode}).
 */
public enum FreebieSection {
    MAJOR_PC('m', "Major PC launchers", "🏆", "free-pc-games", "Free Games: Major PC"),
    OTHER_PC('i', "Indie & other PC", "🧩", "free-indie-games", "Free Games: Indie PC"),
    PLAYSTATION('s', "PlayStation", "🎮", "free-playstation-games", "Free Games: PlayStation"),
    XBOX('x', "Xbox", "🎮", "free-xbox-games", "Free Games: Xbox"),
    SWITCH('n', "Switch", "🎮", "free-switch-games", "Free Games: Switch"),
    MOBILE('p', "Mobile", "📱", "free-mobile-games", "Free Games: Mobile");

    /** The old Console section's code: read as {@link #CONSOLES}, never written. */
    public static final char LEGACY_CONSOLE = 'c';
    /** The "Console" shortcut: all three consoles. Only a shortcut, never stored as one. */
    public static final Set<FreebieSection> CONSOLES = java.util.Collections.unmodifiableSet(EnumSet.of(PLAYSTATION, XBOX, SWITCH));

    private final char code;
    private final String label, emoji, channelName, roleName;

    FreebieSection(char code, String label, String emoji, String channelName, String roleName) {
        this.code = code; this.label = label; this.emoji = emoji; this.channelName = channelName; this.roleName = roleName;
    }

    public char code() { return code; }
    public String label() { return label; }
    public String emoji() { return emoji; }
    /** Channel and role names used by the dashboard's auto-setup. */
    public String channelName() { return channelName; }
    public String roleName() { return roleName; }
    public boolean priority() { return this == MAJOR_PC; }
    public boolean console() { return CONSOLES.contains(this); }

    /**
     * Every store of this section that isn't retired, offered or not: what settings are saved, cleared and shown as on the
     * website (contract v9) by. Discord's pickers use {@link #stores()}.
     */
    public List<FreebieStore> allStores() {
        return EnumSet.allOf(FreebieStore.class).stream().filter(store -> store.section() == this && !store.retired()).toList();
    }

    /** This section's launchers and news, in {@link FreebieStore} order; only what is {@linkplain FreebieStore#offered offered}. */
    public List<FreebieStore> stores() {
        return EnumSet.allOf(FreebieStore.class).stream().filter(store -> store.section() == this && store.offered()).toList();
    }

    public static Optional<FreebieSection> byCode(String code) {
        if (code == null || code.length() != 1) return Optional.empty();
        for (FreebieSection section : values()) if (section.code == code.charAt(0)) return Optional.of(section);
        return Optional.empty();
    }

    /** Encodes {@code sections} as their codes in declaration order ("misxnp"); the inverse of {@link #decode}. */
    public static String encode(Set<FreebieSection> sections) {
        var codes = new StringBuilder();
        for (FreebieSection section : values()) if (sections.contains(section)) codes.append(section.code);
        return codes.toString();
    }

    /** The sections {@code codes} names; the old Console code stands for all three consoles. */
    public static Set<FreebieSection> decode(String codes) {
        Set<FreebieSection> sections = EnumSet.noneOf(FreebieSection.class);
        if (codes != null) for (char c : codes.toCharArray()) {
            if (c == LEGACY_CONSOLE) sections.addAll(CONSOLES);
            else byCode(String.valueOf(c)).ifPresent(sections::add);
        }
        return sections;
    }
}
