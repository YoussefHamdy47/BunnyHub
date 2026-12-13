package org.bunnys.bunnynexus.settings;

import net.dv8tion.jda.api.Permission;
import net.dv8tion.jda.api.entities.Guild;
import net.dv8tion.jda.api.entities.Member;
import net.dv8tion.jda.api.entities.Role;
import net.dv8tion.jda.api.entities.channel.middleman.StandardGuildMessageChannel;
import org.bunnys.bunnynexus.commands.freebies.FreebieServerSetup;
import org.bunnys.bunnynexus.deals.DealRepository;
import org.bunnys.bunnynexus.deals.DealStore;
import org.bunnys.bunnynexus.freebies.FreebieRolePickers;
import org.bunnys.bunnynexus.freebies.FreebieSection;
import org.bunnys.bunnynexus.freebies.FreebieStore;
import org.bunnys.bunnynexus.freebies.FreebieSubscriptions.Subscription;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * One server's settings as the website shows them (docs/WEBSITE_DESIGN.md sections 5.4 and 7.5), read from what the
 * Discord dashboard reads: the saved subscriptions, the role picker and the deals board, plus the channels the bot can
 * post in and the roles it can ping, each with the reason from {@link GuildFreebieSettings} when it can't. Nothing here
 * writes. {@code version} is the section 7.5 {@code v}: the first 16 bytes of the SHA-256 of the saved settings in a
 * fixed order, as hex, so any change in Discord or on the web changes it.
 */
public final class GuildSettingsView {
    private GuildSettingsView() {}

    public record Launcher(FreebieStore store, boolean on, Optional<String> channelId, Optional<String> roleId) {}

    /**
     * @param channelId the section's channel when all its launchers share one (the dashboard's case), else the first
     * @param roleId    the section's ping when every launcher pings the same role, else empty (see each launcher)
     */
    public record Section(FreebieSection section, boolean on, Optional<String> channelId, Optional<String> roleId,
                          List<Launcher> launchers, int reminderHours, boolean reminderPing) {}

    public record Picker(String channelId, String messageId) {}

    /** {@code roleId}: the PC launchers' ping role; {@code consoleRoles}: each console's that has one. */
    public record DealsBoard(boolean on, String channelId, DealRepository.Style style, Optional<String> roleId,
                             Set<DealStore> pingStores, int pingEveryHours, Map<DealStore, String> consoleRoles) {
        public DealsBoard { consoleRoles = Map.copyOf(consoleRoles); }
        public DealsBoard(boolean on, String channelId, DealRepository.Style style, Optional<String> roleId, Set<DealStore> pingStores, int pingEveryHours) {
            this(on, channelId, style, roleId, pingStores, pingEveryHours, DealRepository.Ping.sameForConsoles(roleId));
        }
    }

    /** A text or announcement channel; {@code problem} is empty when the bot can post there. */
    public record Channel(String id, String name, boolean announcement, Optional<String> problem) {}

    /** A role that is not @everyone and not managed; {@code problem} is empty when the bot can ping it. */
    public record PingRole(String id, String name, int color, boolean pickable, Optional<String> problem) {}

    public record Snapshot(String guildId, List<Section> sections, Optional<Picker> picker, Optional<DealsBoard> deals,
                           List<Channel> channels, List<PingRole> roles, String version) {}

    /**
     * @param viewer the person the page is for: only channels they can see are listed, and channels they can't send in
     *               or roles they can't mention carry the reason (audit finding 1); null for the bot's own view
     */
    public static Snapshot read(Guild guild, Member viewer, List<Subscription> saved, Optional<FreebieRolePickers.Picker> picker,
                                Optional<DealRepository.Board> board) {
        Optional<DealsBoard> deals = board.filter(DealRepository.Board::on).map(b -> new DealsBoard(true, b.channelId(), b.style(),
                b.ping().roleId(), b.ping().stores(), b.ping().everyHours(), b.ping().consoleRoles()));
        Optional<Picker> shownPicker = picker.map(p -> new Picker(p.channelId(), p.messageId()));
        return of(guild.getId(), saved, shownPicker, deals, channels(guild, viewer), roles(guild, viewer));
    }

    /** The server's settings now as {@code viewer} may see them, from the running systems; empty while free-game alerts are starting. */
    public static Optional<Snapshot> current(Guild guild, Member viewer) {
        var freebies = org.bunnys.bunnynexus.freebies.FreebieSystem.current();
        if (guild == null || freebies.isEmpty()) return Optional.empty();
        var subscriptions = freebies.get().subscriptions();
        var board = org.bunnys.bunnynexus.deals.DealSystem.current().flatMap(d -> d.repository().board(guild.getId()));
        return Optional.of(read(guild, viewer, subscriptions.forGuild(guild.getId()), subscriptions.rolePickers().find(guild.getId()), board));
    }

    /** A snapshot from parts already read (the Bot API's tests build one without Discord). */
    public static Snapshot of(String guildId, List<Subscription> saved, Optional<Picker> picker, Optional<DealsBoard> deals,
                              List<Channel> channels, List<PingRole> roles) {
        return new Snapshot(guildId, sections(saved), picker, deals, List.copyOf(channels), List.copyOf(roles), version(saved, picker, deals));
    }

    static List<Section> sections(List<Subscription> saved) {
        List<Section> out = new ArrayList<>();
        for (FreebieSection section : FreebieSection.values()) {
            List<Launcher> launchers = new ArrayList<>();
            List<Subscription> mine = saved.stream().filter(s -> s.store().section() == section)
                    .sorted(Comparator.comparing((Subscription s) -> s.store().ordinal()).thenComparing(Subscription::channelId)).toList();
            for (FreebieStore store : section.allStores()) {
                var found = mine.stream().filter(s -> s.store() == store).findFirst();
                launchers.add(new Launcher(store, found.isPresent(), found.map(Subscription::channelId), found.flatMap(Subscription::roleId)));
            }
            Set<Optional<String>> roles = new HashSet<>();
            mine.forEach(s -> roles.add(s.roleId()));
            out.add(new Section(section, !mine.isEmpty(), mine.stream().map(Subscription::channelId).findFirst(),
                    roles.size() == 1 ? roles.iterator().next() : Optional.empty(), List.copyOf(launchers),
                    mine.stream().mapToInt(Subscription::reminderHours).max().orElse(0), mine.stream().anyMatch(Subscription::reminderPing)));
        }
        return List.copyOf(out);
    }

    static List<Channel> channels(Guild guild, Member viewer) {
        List<Channel> out = new ArrayList<>();
        for (var channel : guild.getChannels()) {
            if (!(channel instanceof StandardGuildMessageChannel c)) continue;
            if (viewer != null && !viewer.hasPermission(c, Permission.VIEW_CHANNEL)) continue;
            out.add(new Channel(c.getId(), c.getName(), c.getType() == net.dv8tion.jda.api.entities.channel.ChannelType.NEWS,
                    GuildFreebieSettings.destinationProblem(guild, viewer, c, Optional.empty()).map(p -> plain(guild, p))));
        }
        return List.copyOf(out);
    }

    static List<PingRole> roles(Guild guild, Member viewer) {
        List<PingRole> out = new ArrayList<>();
        var self = guild.getSelfMember();
        for (Role role : guild.getRoles()) {
            if (role.isPublicRole() || role.isManaged()) continue;
            out.add(new PingRole(role.getId(), role.getName(), role.getColorRaw(), FreebieServerSetup.selfAssignable(role, self),
                    GuildFreebieSettings.roleProblem(guild, role, null).or(() -> GuildFreebieSettings.actorRoleProblem(viewer, role, null))
                            .map(p -> plain(guild, p))));
        }
        return List.copyOf(out);
    }

    private static final Pattern CHANNEL = Pattern.compile("<#([0-9]{1,20})>"), ROLE = Pattern.compile("<@&([0-9]{1,20})>");

    /** The dashboard's wording without Discord markup: bold removed, mentions as {@code #name} and {@code @name}. */
    public static String plain(Guild guild, String text) {
        String out = text.replace("**", "");
        out = replace(CHANNEL, out, id -> Optional.ofNullable(guild.getGuildChannelById(id)).map(c -> "#" + c.getName()).orElse("that channel"));
        out = replace(ROLE, out, id -> Optional.ofNullable(guild.getRoleById(id)).map(r -> "@" + r.getName()).orElse("that role"));
        return out;
    }

    private static String replace(Pattern pattern, String text, java.util.function.Function<String, String> name) {
        Matcher m = pattern.matcher(text);
        StringBuilder out = new StringBuilder();
        while (m.find()) m.appendReplacement(out, Matcher.quoteReplacement(name.apply(m.group(1))));
        m.appendTail(out);
        return out.toString();
    }

    /** Section 7.5: the saved settings in a fixed order, hashed. */
    static String version(List<Subscription> saved, Optional<Picker> picker, Optional<DealsBoard> deals) {
        StringBuilder text = new StringBuilder("v1\n");
        saved.stream().map(s -> s.channelId() + '|' + s.store().id() + '|' + s.roleId().orElse("") + '|' + s.reminderHours() + '|' + s.reminderPing())
                .sorted().forEach(line -> text.append("sub ").append(line).append('\n'));
        picker.ifPresent(p -> text.append("picker ").append(p.channelId()).append('|').append(p.messageId()).append('\n'));
        deals.ifPresent(d -> text.append("deals ").append(d.channelId()).append('|').append(d.style().id).append('|')
                .append(d.roleId().orElse("")).append('|').append(d.pingStores().stream().map(Enum::name).sorted().toList())
                .append('|').append(d.pingEveryHours()).append('\n'));
        try {
            byte[] hash = MessageDigest.getInstance("SHA-256").digest(text.toString().getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(hash, 0, 16);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
