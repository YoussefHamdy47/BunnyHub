package org.bunnys.bunnynexus.freebies;

import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Arrays;

/**
 * Launchers a server can subscribe to. The persisted id is stable; never rename it.
 * Order matters: a giveaway listing several platforms maps to the first matching entry,
 * so PC storefronts win over the generic mobile/console tags GamerPower adds alongside them.
 */
public enum FreebieStore {
    EPIC("epic", "Epic Games Store", List.of("epic games store", "epic games"), FreebieSection.MAJOR_PC),
    STEAM("steam", "Steam", List.of("steam"), FreebieSection.MAJOR_PC),
    GOG("gog", "GOG", List.of("gog"), FreebieSection.MAJOR_PC),
    UBISOFT("ubisoft", "Ubisoft Connect", List.of("ubisoft connect", "ubisoft"), FreebieSection.MAJOR_PC),
    EA("ea", "EA app", List.of("ea app", "ea origin", "origin"), FreebieSection.MAJOR_PC),
    BATTLENET("battlenet", "Battle.net", List.of("battle.net", "battlenet"), FreebieSection.MAJOR_PC),
    ITCHIO("itchio", "itch.io", List.of("itch.io", "itchio"), FreebieSection.OTHER_PC),
    DRM_FREE("drm-free", "DRM-Free / other PC", List.of("drm-free"), FreebieSection.OTHER_PC),
    PLAYSTATION("playstation", "PlayStation", List.of("playstation 5", "playstation 4", "ps5", "ps4"), FreebieSection.PLAYSTATION),
    XBOX("xbox", "Xbox", List.of("xbox series x|s", "xbox one", "xbox 360", "xbox"), FreebieSection.XBOX),
    SWITCH("switch", "Nintendo Switch", List.of("nintendo switch", "switch"), FreebieSection.SWITCH),
    /** Not a launcher: the PlayStation Plus monthly games posts ({@code consoles.ConsoleNewsSystem}). Opt-in. */
    PS_PLUS("psplus", "PS Plus monthly games", List.of(), FreebieSection.PLAYSTATION),
    /** Not a launcher: the PS Plus Extra Game Catalog posts. Opt-in; servers that had PS Plus before the split got it too. */
    PS_PLUS_CATALOG("psplus-catalog", "PS Plus Extra catalog", List.of(), FreebieSection.PLAYSTATION),
    /** Not a launcher: free in-game items for PlayStation games. Opt-in. */
    PS_ITEMS("ps-items", "PlayStation in-game items", List.of(), FreebieSection.PLAYSTATION),
    /** Not a launcher: Xbox Game Pass additions, upcoming games, games leaving and Free Play Days ({@code consoles.ConsoleNewsSystem}). */
    GAME_PASS("gamepass", "Xbox Game Pass & Free Play Days", List.of(), FreebieSection.XBOX),
    /** Not a launcher: one post per wave of games leaving Game Pass, with dates. Opt-in. */
    GAME_PASS_LEAVING("gamepass-leaving", "Leaving Game Pass soon", List.of(), FreebieSection.XBOX),
    /** Not a launcher: free in-game items for Xbox games. Opt-in. */
    XBOX_ITEMS("xbox-items", "Xbox in-game items", List.of(), FreebieSection.XBOX),
    /** Not a launcher: free in-game items for Switch games. Opt-in. */
    SWITCH_ITEMS("switch-items", "Switch in-game items", List.of(), FreebieSection.SWITCH),
    /** Not a launcher: Switch Online additions, Game Trials, free demos, free-to-play launches and big eShop sales, each checked by the owner first. Opt-in. */
    SWITCH_NEWS("switch-news", "Switch Online, trials & demos", List.of(), FreebieSection.SWITCH),
    /**
     * Retired at the console split: the old in-game items choice, now one per console. Kept only so a row not migrated
     * yet is read as itself (never as "Other"); never offered, never sent to.
     */
    CONSOLE_ITEMS("console-items", "Console in-game items", List.of(), FreebieSection.PLAYSTATION),
    ANDROID("android", "Android", List.of("android"), FreebieSection.MOBILE),
    IOS("ios", "iOS", List.of("ios"), FreebieSection.MOBILE),
    OTHER("other", "Other", List.of(), FreebieSection.OTHER_PC);

    private final String id;
    private final String label;
    private final List<String> platformTags;
    private final FreebieSection section;

    FreebieStore(String id, String label, List<String> platformTags, FreebieSection section) {
        this.id = id; this.label = label; this.platformTags = platformTags; this.section = section;
    }

    private static final java.util.Set<FreebieStore> NEWS = java.util.EnumSet.of(PS_PLUS, PS_PLUS_CATALOG, PS_ITEMS, GAME_PASS,
            GAME_PASS_LEAVING, XBOX_ITEMS, SWITCH_ITEMS, SWITCH_NEWS, CONSOLE_ITEMS);

    /** PS Plus, Game Pass, console in-game items and Switch news: console news, never a free-game offer. */
    public boolean news() { return NEWS.contains(this); }

    /** Ticked when a server turns its section on: the free games and the Game Pass update; every other news choice is opt-in. */
    public boolean defaultOn() { return !news() || this == GAME_PASS; }

    /** No longer offered or sent to ({@link #CONSOLE_ITEMS}). */
    public boolean retired() { return this == CONSOLE_ITEMS; }

    /**
     * Shown to servers as a choice: not retired, and Switch news only while its source (Nintendo Life, off unless
     * {@code NINTENDO_LIFE_ENABLED=true}) runs; with it off the choice would never post anything.
     */
    public boolean offered() { return offered(this, SwitchNewsSource.ON); }

    static boolean offered(FreebieStore store, boolean switchNewsOn) {
        return !store.retired() && (store != SWITCH_NEWS || switchNewsOn);
    }

    /** Read once, the first time a choice list is built. */
    private static final class SwitchNewsSource {
        static final boolean ON = org.bunnys.bunnynexus.nintendo.SwitchNewsSystem.enabled(org.bunnys.handler.utils.TokenLoader::getEnvQuietly);
    }

    /** The in-game items choice of each console. */
    public static FreebieStore items(FreebieSection console) {
        return switch (console) {
            case PLAYSTATION -> PS_ITEMS;
            case XBOX -> XBOX_ITEMS;
            case SWITCH -> SWITCH_ITEMS;
            default -> throw new IllegalArgumentException(console + " is not a console");
        };
    }

    public String id() { return id; }
    public String label() { return label; }
    /** The launcher's custom emoji (🎁 for "Other"). */
    public String badge() { return FreebieCards.emoji(this); }
    /** The badge as an image on Discord's CDN, the same as the cards' author icon; empty for "Other". */
    public Optional<String> iconUrl() { return Optional.ofNullable(FreebieCards.icon(this)); }
    public FreebieSection section() { return section; }

    public static Optional<FreebieStore> byId(String id) {
        for (FreebieStore store : values()) if (store.id.equals(id)) return Optional.of(store);
        return Optional.empty();
    }

    /** Maps GamerPower's comma-separated platform text ("PC, Android, iOS, Epic Games Store"). */
    public static FreebieStore fromPlatforms(String platforms) {
        if (platforms == null) return OTHER;
        List<String> tags = Arrays.stream(platforms.split(","))
                .map(tag -> tag.strip().toLowerCase(Locale.ROOT)).filter(tag -> !tag.isEmpty()).toList();
        for (FreebieStore store : values())
            for (String tag : tags) if (store.platformTags.contains(tag)) return store;
        return OTHER;
    }
}
