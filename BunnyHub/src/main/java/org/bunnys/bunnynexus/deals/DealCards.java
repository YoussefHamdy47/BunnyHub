package org.bunnys.bunnynexus.deals;

import net.dv8tion.jda.api.components.buttons.Button;
import net.dv8tion.jda.api.entities.emoji.Emoji;
import net.dv8tion.jda.api.utils.MarkdownSanitizer;
import net.dv8tion.jda.api.utils.messages.MessageCreateData;
import net.dv8tion.jda.api.utils.messages.MessageEditData;
import org.bunnys.handler.cards.Card;

import java.util.*;

/**
 * The deals cards (docs/deals/04 and 05): the paged /deals list, the deals board and the "not available" card. Plain
 * cards with launcher emojis; every card with prices says they are US prices in USD, and every link goes straight
 * to the store's own page. Pure.
 */
public final class DealCards {
    public static final String PREFIX = "deals";
    static final String ALL = "all";
    /** Under every heading: the order. */
    static final String SUBTITLE = "-# Every deal · most loved first (high ratings from lots of players), then biggest discount, then lowest price";
    /** Above every footer: the stores price by region, so a reader elsewhere may see another price or currency. */
    static final String REGIONAL = "-# Prices are US store prices in USD. Stores price by region, so yours may be different.";
    static final String CREDIT = "Prices from each store";

    private DealCards() {}

    public static MessageCreateData list(DealSnapshot snapshot, Optional<DealStore> store, int page) {
        return listCard(snapshot, store, page).message();
    }

    public static MessageEditData listEdit(DealSnapshot snapshot, Optional<DealStore> store, int page) {
        return listCard(snapshot, store, page).edit();
    }

    /** How many pages the list has: as many as its deals need ({@link #pageStarts}). */
    public static int pages(DealSnapshot snapshot, Optional<DealStore> store) { return pageStarts(snapshot, store).size(); }

    /** Characters a list page or the board leaves free under Discord's 4000, for safety. */
    static final int ROOM = 64;
    /** A page number wider than any real one, so a page measured with it fits whatever page it turns out to be. */
    private static final int WIDEST_PAGE = 999;

    /**
     * Where each page of the list starts. Pages are filled one deal at a time for as long as the whole page (heading,
     * deals with their buttons, footer and paging buttons, emoji markup included) stays within Discord's 4000
     * characters and 40 components, so long titles make fewer deals per page and short ones more. Every deal is on
     * exactly one page; a page always has at least one.
     */
    static List<Integer> pageStarts(DealSnapshot snapshot, Optional<DealStore> store) {
        List<Deal> deals = snapshot.forStore(store);
        List<Integer> starts = new ArrayList<>(List.of(0));
        int from = 0;
        while (from < deals.size()) {
            int to = from + 1;
            while (to < deals.size() && fits(listPage(snapshot, store, deals, from, to + 1, WIDEST_PAGE - 1, WIDEST_PAGE), ROOM)) to++;
            from = to;
            if (from < deals.size()) starts.add(from);
        }
        return starts;
    }

    /** Whether the card would build with {@code room} characters to spare. */
    static boolean fits(Card.Builder card, int room) { return card.fits() && card.remainingText() >= room; }

    static Card listCard(DealSnapshot snapshot, Optional<DealStore> store, int page) {
        List<Deal> deals = snapshot.forStore(store);
        long fetched = snapshot.fetchedAt().getEpochSecond();
        if (deals.isEmpty()) {
            return Card.builder().text("### " + store.map(s -> "Deals on " + s.badge()).orElse("Deals right now") + "\nNo deals"
                            + store.map(s -> " on " + s.label).orElse("") + " right now. Deals are checked every 3 hours.")
                    .text(REGIONAL + "\n-# Updated <t:" + fetched + ":R> · " + CREDIT).build();
        }
        var starts = pageStarts(snapshot, store);
        int pages = starts.size();
        int shown = Math.clamp(page, 0, pages - 1);
        int to = shown + 1 < pages ? starts.get(shown + 1) : deals.size();
        return listPage(snapshot, store, deals, starts.get(shown), to, shown, pages).build();
    }

    /** Deals {@code from} to {@code to} of the list as page {@code page} of {@code pages}, not yet checked. */
    private static Card.Builder listPage(DealSnapshot snapshot, Optional<DealStore> store, List<Deal> deals, int from, int to, int page, int pages) {
        String heading = "### " + count(deals.size()) + store.map(s -> " deals on " + s.badge()).orElse(" deals right now");
        var card = Card.builder().text(heading + "\n" + SUBTITLE).divider();
        for (Deal deal : deals.subList(from, to)) section(card, deal, snapshot.lowest(deal));
        card.divider().text(REGIONAL + "\n-# Page " + (page + 1) + " of " + pages + " · deals " + (from + 1) + "–" + to + " of " + deals.size()
                + " · updated <t:" + snapshot.fetchedAt().getEpochSecond() + ":R> · " + CREDIT);
        if (pages > 1) card.buttons(paging(store, page, pages));
        return card;
    }

    /** Previous / Next. A disabled button gets its own ID so the two never collide. */
    static List<Button> paging(Optional<DealStore> store, int page, int pages) {
        String filter = PREFIX + ":page:" + store.map(s -> s.choice).orElse(ALL) + ":";
        var previous = page == 0 ? Button.secondary(filter + "prev-off", "Previous").asDisabled()
                : Button.secondary(filter + (page - 1), "Previous");
        var next = page >= pages - 1 ? Button.secondary(filter + "next-off", "Next").asDisabled()
                : Button.secondary(filter + (page + 1), "Next");
        return List.of(previous, next);
    }

    /** Most games per launcher on the board, so it stays easy to read; fewer when they would not fit. */
    public static final int PER_LAUNCHER = 4;
    /** Launchers in board order. */
    static final List<DealStore> BOARD_ORDER = List.of(DealStore.values());
    /** Kept free on the board for the "new deals" line and role mentions a repost adds above it. */
    static final int NOTICE_ROOM = 500;
    /** A role ID as long as any, to measure the board with its role button. */
    private static final String WIDEST_ROLE = "9".repeat(20);

    /** Why a board is (re)posted: the new deals it names, and the role pinged for them, if any. */
    public record Notice(List<String> pingRoles, List<Deal> newDeals) {
        public static final Notice NONE = new Notice(List.of(), List.of());
        public Notice { pingRoles = List.copyOf(pingRoles); }
        public Notice(Optional<String> pingRole, List<Deal> newDeals) { this(pingRole.stream().toList(), newDeals); }
        String mentions() { return String.join(" ", pingRoles.stream().map(r -> "<@&" + r + ">").toList()); }
    }

    /**
     * What the board shows: the highest-ranked deals of every launcher that has any, in board order. Launchers take
     * turns adding their next deal (up to {@value #PER_LAUNCHER} each) while the whole board, with room for a notice and
     * the role button, still fits one message; so every launcher shows its best deals before any shows more. Every
     * launcher with deals keeps its heading, count and button, even when no line of it fits.
     */
    public static Map<DealStore, List<Deal>> boardDeals(DealSnapshot snapshot) {
        Map<DealStore, List<Deal>> all = new LinkedHashMap<>();
        for (DealStore store : BOARD_ORDER) {
            var deals = snapshot.forStore(Optional.of(store));
            if (!deals.isEmpty()) all.put(store, deals);
        }
        Map<DealStore, Integer> take = new EnumMap<>(DealStore.class);
        all.keySet().forEach(store -> take.put(store, 0));
        for (int round = 0; round < PER_LAUNCHER; round++) {
            for (DealStore store : all.keySet()) {
                if (all.get(store).size() <= round || take.get(store) < round) continue; // Out of deals, or out of room earlier.
                take.put(store, round + 1);
                if (!fits(boardPage(snapshot, Notice.NONE, Optional.of(WIDEST_ROLE), shown(all, take)), NOTICE_ROOM + ROOM)) take.put(store, round);
            }
        }
        return shown(all, take);
    }

    private static Map<DealStore, List<Deal>> shown(Map<DealStore, List<Deal>> all, Map<DealStore, Integer> take) {
        Map<DealStore, List<Deal>> out = new LinkedHashMap<>();
        all.forEach((store, deals) -> out.put(store, deals.subList(0, take.get(store))));
        return out;
    }

    /**
     * The deals board a server picks in setup: one block per launcher, and one button per launcher that shows anyone
     * that launcher's full list privately, page by page. Shared by everyone, so it has no paging of its own.
     */
    public static MessageCreateData board(DealSnapshot snapshot, Notice notice) { return board(snapshot, notice, Optional.empty()); }

    /** {@code role}: the board's ping role, offered as a "Ping Me for Deals" button; a second press removes it. */
    public static MessageCreateData board(DealSnapshot snapshot, Notice notice, Optional<String> role) {
        return boardCard(snapshot, notice, role).message();
    }

    /** Edits drop the "new deals" line: it belongs to the post that announced them. */
    public static MessageEditData boardEdit(DealSnapshot snapshot) { return boardEdit(snapshot, Optional.empty()); }

    public static MessageEditData boardEdit(DealSnapshot snapshot, Optional<String> role) { return boardCard(snapshot, Notice.NONE, role).edit(); }

    static Card boardCard(DealSnapshot snapshot, Notice notice) { return boardCard(snapshot, notice, Optional.empty()); }

    /** Always builds: {@link #boardDeals} left room for the notice; a notice longer than that is dropped. */
    static Card boardCard(DealSnapshot snapshot, Notice notice, Optional<String> role) {
        var shown = boardDeals(snapshot);
        var card = boardPage(snapshot, notice, role, shown);
        return (card.fits() ? card : boardPage(snapshot, Notice.NONE, role, shown)).build();
    }

    private static Card.Builder boardPage(DealSnapshot snapshot, Notice notice, Optional<String> role, Map<DealStore, List<Deal>> shown) {
        var card = Card.builder();
        String names = newNames(notice.newDeals());
        if (!notice.pingRoles().isEmpty() && !names.isEmpty())
            card.above(notice.mentions() + " New deals: " + names).mentionRoles(notice.pingRoles());
        int all = snapshot.deals().size();
        card.text("### " + (all == 0 ? "Deals right now" : count(all) + " deals right now") + "\n" + SUBTITLE
                + (notice.pingRoles().isEmpty() && !names.isEmpty() ? "\n**New:** " + names : "")).divider();
        if (shown.isEmpty()) card.text("No deals right now. This board updates every few hours.");
        List<Button> launchers = new ArrayList<>();
        if (!shown.isEmpty()) launchers.add(Button.primary(PREFIX + ":store:" + ALL, "See All " + all + " Deals"));
        for (var entry : shown.entrySet()) {
            DealStore store = entry.getKey();
            int total = snapshot.forStore(Optional.of(store)).size(), listed = entry.getValue().size();
            var block = new StringBuilder(store.emoji.map(e -> e + " ").orElse("") + "**" + store.label + "**"
                    + (total > listed ? listed == 0 ? " · " + count(total) + " deals" : " · top " + listed + " of " + count(total) : ""));
            for (Deal deal : entry.getValue()) block.append("\n").append(compactLine(deal, snapshot.lowest(deal)));
            if (total > listed)
                block.append("\n-# + ").append(count(total - listed)).append(" more on ").append(store.label)
                        .append(" · tap **").append(store.label).append(" (").append(total).append(")** below");
            card.text(block.toString());
            var button = Button.secondary(PREFIX + ":store:" + store.choice, store.label + " (" + total + ")");
            launchers.add(store.emoji.map(e -> button.withEmoji(Emoji.fromFormatted(e))).orElse(button));
        }
        if (!shown.isEmpty()) role.ifPresent(r -> launchers.add(Button.secondary(
                org.bunnys.bunnynexus.freebies.FreebieSubscriptions.ROLE_BUTTON + ":" + r,
                org.bunnys.bunnynexus.freebies.FreebieSubscriptions.DEALS_ROLE_BUTTON_LABEL)));
        card.divider().text(links(REGIONAL + "\n-# Updated <t:" + snapshot.fetchedAt().getEpochSecond() + ":R> · " + CREDIT
                + " · The buttons open every deal, only for you"));
        for (int i = 0; i < launchers.size(); i += 5) card.buttons(launchers.subList(i, Math.min(launchers.size(), i + 5)));
        return card;
    }

    /**
     * A post of the posts style: these deals as sections with their own store button, then the button that opens every
     * deal privately and the role button. {@code first}: the opening post ("Deals right now"); later ones say how
     * many deals are new. {@code ping}: the role mentioned above the card, only when this post may ping.
     */
    public static MessageCreateData post(DealSnapshot snapshot, List<Deal> deals, boolean first, Optional<String> ping, Optional<String> role) {
        return postCard(snapshot, deals, first, ping, role).message();
    }

    /** {@code pings}: the roles to mention (each launcher's own), none for a quiet post. */
    public static MessageCreateData post(DealSnapshot snapshot, List<Deal> deals, boolean first, List<String> pings, Optional<String> role) {
        return postCard(snapshot, deals, first, pings, role).message();
    }

    /** Most deals one post lists; Discord allows 40 components and each deal is a section (3). */
    static final int PER_POST = 8;

    static Card postCard(DealSnapshot snapshot, List<Deal> deals, boolean first, Optional<String> ping, Optional<String> role) {
        return postCard(snapshot, deals, first, ping.stream().toList(), role);
    }

    static Card postCard(DealSnapshot snapshot, List<Deal> deals, boolean first, List<String> pings, Optional<String> role) {
        var card = Card.builder();
        var listed = deals.subList(0, Math.min(PER_POST, deals.size()));
        if (!pings.isEmpty()) card.above(String.join(" ", pings.stream().map(r -> "<@&" + r + ">").toList()) + " "
                + (listed.size() == 1 ? "A new deal" : listed.size() + " new deals") + ": " + newNames(listed)).mentionRoles(pings);
        card.text("### " + (first ? "Deals right now" : listed.size() == 1 ? "New deal" : listed.size() + " new deals") + "\n" + SUBTITLE).divider();
        for (Deal deal : listed) section(card, deal, snapshot.lowest(deal));
        // Never a silent cut: the rest are named as a count and are one tap away.
        if (deals.size() > listed.size()) card.text("-# + " + count(deals.size() - listed.size()) + (first ? " more deals" : " more new deals") + " · tap **See All** below");
        int all = snapshot.deals().size();
        card.divider().text(links(REGIONAL + "\n-# Prices checked <t:" + snapshot.fetchedAt().getEpochSecond() + ":R> · " + CREDIT
                + (first ? " · New deals get a post of their own here" : "")));
        List<Button> buttons = new ArrayList<>();
        if (all > 0) buttons.add(Button.primary(PREFIX + ":store:" + ALL, "See All " + all + " Deals"));
        role.ifPresent(r -> buttons.add(Button.secondary(org.bunnys.bunnynexus.freebies.FreebieSubscriptions.ROLE_BUTTON + ":" + r,
                org.bunnys.bunnynexus.freebies.FreebieSubscriptions.DEALS_ROLE_BUTTON_LABEL)));
        if (!buttons.isEmpty()) card.buttons(buttons);
        return card.build();
    }

    /** A public card's footer with "Add BunnyNexus · Join our server" under it, once the bot is ready. */
    static String links(String footer) {
        return footer + org.bunnys.bunnynexus.freebies.FreebieInvite.subtext().map(s -> "\n" + s).orElse("");
    }

    /** "[Title](link) · **$1.99** ~~$39.99~~ · 95% off · 96% positive (120K reviews) · ends <t:…:R>". */
    static String compactLine(Deal deal) { return compactLine(deal, false); }

    /** {@code low}: at the lowest price tracked for it ({@link DealPrices}). */
    static String compactLine(Deal deal, boolean low) {
        return "[" + title(deal, 60) + "](" + deal.link() + ") · **" + money(deal.saleCents()) + "** ~~" + money(deal.normalCents())
                + "~~ · " + deal.percentOff() + "% off" + (low ? " · " + LOWEST : "") + " · " + rating(deal)
                + deal.endsAt().map(end -> " · ends <t:" + end.getEpochSecond() + ":R>").orElse("");
    }

    /** The badge of a deal at the lowest price tracked for it. */
    static final String LOWEST = "**Lowest price we've seen**";

    /**
     * Star emojis to the nearest quarter, then "96% positive (120K reviews)" / "rated 4.6/5 (1.2K reviews)": the
     * rating and how many people it comes from. Without the emojis (just after a start) the text alone.
     */
    static String rating(Deal deal) {
        if (deal.reviews() <= 0) return NOT_RATED;
        String stars = org.bunnys.bunnynexus.ratings.Stars.of(stars(deal));
        return (stars.isEmpty() ? "" : stars + " ") + deal.ratingText() + " (" + count(deal.reviews()) + (deal.critics() ? " critic" : "") + " reviews)";
    }

    /** A deal nobody has rated yet (or whose store page was not read yet): ranked after the rated ones. */
    static final String NOT_RATED = "not rated yet";

    /** Steam's percent positive or GOG's stars, out of 5. */
    static double stars(Deal deal) {
        return deal.store().stars ? deal.rating() / 10.0 : org.bunnys.bunnynexus.ratings.Stars.fromPercent(deal.rating());
    }

    /** 950, 1.2K, 12K, 120K, 1.3M: short enough for a deal line. */
    static String count(long n) { return org.bunnys.bunnynexus.ratings.Stars.count(n); }

    /** Each title keeps its platform badge, including when the same game is on several stores. */
    static String newNames(List<Deal> deals) {
        var names = deals.stream().limit(3).map(d -> d.store().emoji.map(e -> e + " ").orElse(d.store().label + " ")
                + "**" + text(org.bunnys.bunnynexus.details.GameTitles.plain(d.title()), 60) + "**").toList();
        return String.join(", ", names) + (deals.size() > 3 ? " and " + (deals.size() - 3) + " more" : "");
    }

    public static Card unavailable() {
        return Card.builder().text("### Deals\nDeals aren't available right now. Try again in a little while.").build();
    }

    private static void section(Card.Builder card, Deal deal, boolean low) {
        String link = deal.link().toString();
        card.section("**[" + title(deal, 100) + "](" + link + ")**\n" + line(deal, low), Button.link(link, "Open on " + deal.store().label));
    }

    static String line(Deal deal) { return line(deal, false); }

    /** "<emoji> Steam · **$1.99** ~~$39.99~~ · 95% off · ★★★★¾ 96% positive (12K reviews) · ends <t:…:R>". */
    static String line(Deal deal, boolean low) {
        List<String> parts = new ArrayList<>(List.of(deal.store().badge(), "**" + money(deal.saleCents()) + "** ~~" + money(deal.normalCents()) + "~~",
                deal.percentOff() + "% off"));
        if (low) parts.add(LOWEST);
        parts.add(rating(deal));
        deal.endsAt().ifPresent(end -> parts.add("ends <t:" + end.getEpochSecond() + ":R>"));
        return String.join(" · ", parts);
    }

    /** Square brackets in a title would end the markdown link early. */
    private static String title(Deal deal, int max) {
        return text(org.bunnys.bunnynexus.details.GameTitles.plain(deal.title()).replace('[', '(').replace(']', ')'), max);
    }

    static String money(long cents) { return String.format(Locale.ROOT, "$%d.%02d", cents / 100, cents % 100); }

    /** Escapes markdown and caps length (same rules as the free-game cards). */
    static String text(String raw, int max) {
        if (raw == null || raw.isBlank()) return "—";
        String clean = MarkdownSanitizer.escape(raw.replace("\r", "").replace("\n", " ").strip());
        if (clean.length() <= max) return clean;
        int cut = max - 1;
        if (Character.isHighSurrogate(clean.charAt(cut - 1))) cut--;
        while (cut > 0 && clean.charAt(cut - 1) == '\\') cut--;
        return clean.substring(0, cut) + "…";
    }
}
