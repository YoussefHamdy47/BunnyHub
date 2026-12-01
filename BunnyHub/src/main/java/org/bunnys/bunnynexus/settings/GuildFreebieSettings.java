package org.bunnys.bunnynexus.settings;

import net.dv8tion.jda.api.Permission;
import net.dv8tion.jda.api.entities.Guild;
import net.dv8tion.jda.api.entities.Member;
import net.dv8tion.jda.api.entities.Role;
import net.dv8tion.jda.api.entities.channel.middleman.GuildMessageChannel;
import net.dv8tion.jda.api.entities.channel.middleman.StandardGuildMessageChannel;
import org.bunnys.bunnynexus.commands.freebies.DealBoardSetup;
import org.bunnys.bunnynexus.commands.freebies.FreebieAutoSetup;
import org.bunnys.bunnynexus.commands.freebies.FreebieCatchUp;
import org.bunnys.bunnynexus.commands.freebies.FreebieExistingSetup;
import org.bunnys.bunnynexus.commands.freebies.FreebieServerSetup;
import org.bunnys.bunnynexus.deals.DealRepository;
import org.bunnys.bunnynexus.deals.DealSystem;
import org.bunnys.bunnynexus.freebies.FreebieSection;
import org.bunnys.bunnynexus.freebies.FreebieStore;
import org.bunnys.bunnynexus.freebies.FreebieSubscriptions;
import org.bunnys.bunnynexus.freebies.FreebieSubscriptions.SaveResult;
import org.bunnys.bunnynexus.freebies.FreebieSystem;

import java.time.Instant;
import java.util.*;

/**
 * The server's free-game settings rules in one place (docs/WEBSITE_DESIGN.md section 7.4): who may change them, where
 * the bot can post and whom it can ping, and every save. The slash commands and the Discord dashboard call these, and
 * the Bot API will too, so the three can never drift apart. Moved here from {@code FreebieSettingsCommands},
 * {@code FreebieServerSetup}, {@code FreebieDashboard}, {@code FreebieDashboardActions}, {@code FreebiePingModal},
 * {@code FreebieCatchUpButtons} and {@code FreebieDeliveryAdmin} with no change in behaviour or wording.
 *
 * <p>Blocking Discord calls; call from a worker after the interaction was acknowledged, never on the gateway thread.
 */
public final class GuildFreebieSettings {
    private GuildFreebieSettings() {}

    // ------------------------------------------------------------------ who and where

    /** A role id that isn't a role of this server (only possible from the website, where ids are typed, not picked). */
    public static final String NO_SUCH_ROLE = "Pick a role from this server.";
    /** A channel id that isn't a text or announcement channel of this server; the wording {@link #destinationProblem} uses. */
    public static final String NO_SUCH_CHANNEL = "Pick a text or announcement channel in this server.";

    /** Manage Server, in the same server the control or request belongs to. */
    public static boolean canManage(Guild guild, Member member, String guildId) {
        return guild != null && member != null && guild.getId().equals(guildId) && member.hasPermission(Permission.MANAGE_SERVER);
    }

    /**
     * Why the bot can't use this channel and role, or empty when it can: the bot needs View Channel, Send Messages and
     * Embed Links there, and a role must belong to this server, not be @everyone, and be mentionable (or the bot may
     * mention everyone there). Re-run on every save, because permissions and roles change between opening a form and
     * submitting it.
     */
    public static Optional<String> destinationProblem(Guild guild, StandardGuildMessageChannel channel, Optional<Role> role) {
        return destinationProblem(guild, null, channel, role);
    }

    /**
     * As {@link #destinationProblem(Guild, StandardGuildMessageChannel, Optional)}, and the person making the change
     * ({@code actor}; null for the bot's own checks) must be able to do it themselves: see the channel (a hidden channel
     * gets the same answer as one that doesn't exist, so its name never leaks), send messages in it, and mention the role.
     * Without this a Manage Server moderator could aim alerts and pings at channels and roles they can't use.
     */
    public static Optional<String> destinationProblem(Guild guild, Member actor, StandardGuildMessageChannel channel, Optional<Role> role) {
        if (channel == null) return Optional.of(NO_SUCH_CHANNEL);
        if (actor != null && !actor.hasPermission(channel, Permission.VIEW_CHANNEL)) return Optional.of(NO_SUCH_CHANNEL);
        var self = guild.getSelfMember();
        if (!self.hasPermission(channel, Permission.VIEW_CHANNEL, Permission.MESSAGE_SEND, Permission.MESSAGE_EMBED_LINKS))
            return Optional.of("I need **View Channel**, **Send Messages** and **Embed Links** in " + channel.getAsMention() + ".");
        if (actor != null && !actor.hasPermission(channel, Permission.MESSAGE_SEND))
            return Optional.of(YOU_NEED_SEND.formatted(channel.getAsMention()));
        return role.flatMap(r -> roleProblem(guild, r, channel).or(() -> actorRoleProblem(actor, r, channel)));
    }

    static final String YOU_NEED_SEND = "You need **Send Messages** in %s yourself to choose it.";
    static final String YOU_CANT_PING = "You can't ping %s yourself, so you can't make it a ping role. Pick a role you can mention.";

    /** Why {@code actor} couldn't mention {@code role} in {@code where} themselves; empty when they could, or for the bot's checks. */
    public static Optional<String> actorRoleProblem(Member actor, Role role, net.dv8tion.jda.api.entities.channel.middleman.GuildChannel where) {
        if (actor == null || role.isMentionable()) return Optional.empty();
        boolean everyone = where == null ? actor.hasPermission(Permission.MESSAGE_MENTION_EVERYONE)
                : actor.hasPermission(where, Permission.MESSAGE_MENTION_EVERYONE);
        return everyone ? Optional.empty() : Optional.of(YOU_CANT_PING.formatted(role.getAsMention()));
    }

    /** {@code actor} may see {@code channel} and send in it (the role picker, posted where the admin chose). */
    public static Optional<String> actorChannelProblem(Member actor, net.dv8tion.jda.api.entities.channel.middleman.GuildChannel channel) {
        if (actor == null) return Optional.empty();
        if (!actor.hasPermission(channel, Permission.VIEW_CHANNEL)) return Optional.of(NO_SUCH_CHANNEL);
        if (!actor.hasPermission(channel, Permission.MESSAGE_SEND)) return Optional.of(YOU_NEED_SEND.formatted(channel.getAsMention()));
        return Optional.empty();
    }

    /**
     * Why the bot can't ping {@code role}, or empty when it can: the role must belong to this server, not be @everyone,
     * and be mentionable, or the bot may mention everyone in {@code where} (the whole server when {@code where} is null).
     */
    public static Optional<String> roleProblem(Guild guild, Role role, net.dv8tion.jda.api.entities.channel.middleman.GuildChannel where) {
        if (role.isPublicRole() || !role.getGuild().getId().equals(guild.getId()))
            return Optional.of("Pick a specific role; @everyone pings are not allowed.");
        // An app's own role (a bot or integration) is managed by Discord; nobody can be given it, so pinging it reaches no one.
        if (role.isManaged()) return Optional.of(role.getAsMention() + " belongs to an app, so it can't be a ping role. Pick another role.");
        var self = guild.getSelfMember();
        boolean everyone = where == null ? self.hasPermission(Permission.MESSAGE_MENTION_EVERYONE)
                : self.hasPermission(where, Permission.MESSAGE_MENTION_EVERYONE);
        if (!role.isMentionable() && !everyone)
            return Optional.of(role.getAsMention() + " can't be pinged by me. Make it mentionable in Server Settings → Roles.");
        return Optional.empty();
    }

    // ------------------------------------------------------------------ one section

    /** A section save: the result, and (when saved) the channel and launchers, for catch-up posts. */
    public record SectionResult(SettingResult result, Optional<String> channelId, Set<FreebieStore> stores) {}

    /**
     * Saves one section: its channel, ping role, launchers and (when not null) its ending-soon reminder and whether the
     * reminder pings. No launcher ticked turns the section off. {@code keepLauncherPings} leaves each launcher's own
     * ping alone.
     */
    public static SectionResult saveSection(Guild guild, FreebieSection section, StandardGuildMessageChannel channel, Optional<Role> role,
                                            Set<FreebieStore> stores, boolean keepLauncherPings, Integer reminderHours, Boolean reminderPing,
                                            Member actor, FreebieSubscriptions subscriptions) {
        return saveSection(guild, section, channel, role, stores, keepLauncherPings, reminderHours, reminderPing, Objects.requireNonNull(actor, "actor"),
                actor.getId(), subscriptions);
    }

    /** As above for the owner's cross-server tool, which acts as the bot (no member to check). */
    public static SectionResult saveSectionAsOwner(Guild guild, FreebieSection section, StandardGuildMessageChannel channel, Optional<Role> role,
                                                   Set<FreebieStore> stores, String ownerId, FreebieSubscriptions subscriptions) {
        return saveSection(guild, section, channel, role, stores, false, null, null, null, ownerId, subscriptions);
    }

    private static SectionResult saveSection(Guild guild, FreebieSection section, StandardGuildMessageChannel channel, Optional<Role> role,
                                             Set<FreebieStore> stores, boolean keepLauncherPings, Integer reminderHours, Boolean reminderPing,
                                             Member actor, String actorId, FreebieSubscriptions subscriptions) {
        Set<FreebieStore> picked = EnumSet.noneOf(FreebieStore.class);
        stores.stream().filter(s -> s.section() == section).forEach(picked::add);
        if (picked.isEmpty()) {
            long removed = subscriptions.clearSection(guild.getId(), section);
            return none(removed == 0 ? new SettingResult.Saved("**" + section.label() + "** was already off.", false)
                    : new SettingResult.Saved("**" + section.label() + "** is now off. Anything already being sent may still arrive.", true));
        }
        if (channel == null) return none(new SettingResult.Refused("Pick a channel for **" + section.label() + "**, or untick every launcher to turn it off."));
        var problem = destinationProblem(guild, actor, channel, role);
        if (problem.isPresent()) return none(new SettingResult.Refused(problem.get()));
        var result = subscriptions.setSection(guild.getId(), section, channel.getId(), picked, role.map(Role::getId),
                keepLauncherPings, reminderHours, reminderPing, actorId, Instant.now());
        if (result == SaveResult.LIMIT_REACHED)
            return none(new SettingResult.Refused("This server already uses " + FreebieSubscriptions.MAX_CHANNELS_PER_GUILD
                    + " alert channels. Put this section in one of those, or turn another section off first."));
        return new SectionResult(new SettingResult.Saved("**" + section.label() + "** now posts " + labels(picked) + " in " + channel.getAsMention()
                + (keepLauncherPings ? ", each launcher keeping its own ping"
                        : role.map(r -> ", pinging " + r.getAsMention()).orElse(" without a ping")) + "."
                + (reminderHours != null && reminderHours > 0 ? " Reminder " + reminderHours + " hours before a game ends"
                        + (Boolean.TRUE.equals(reminderPing) ? ", with a ping." : ", without a ping.") : "")
                + (guild.getSelfMember().hasPermission(channel, Permission.MESSAGE_HISTORY) ? ""
                : "\n⚠️ Please also give me **Read Message History** there, so retries can never double-post."), true),
                Optional.of(channel.getId()), picked);
    }

    private static SectionResult none(SettingResult result) { return new SectionResult(result, Optional.empty(), Set.of()); }

    // ------------------------------------------------------------------ launcher pings

    /** One launcher's ping role in every channel that posts that launcher; the role is checked against each of them. */
    public static SettingResult setLauncherPing(Guild guild, FreebieStore store, Optional<Role> role, Member actor, FreebieSubscriptions subscriptions) {
        for (var s : subscriptions.forGuild(guild.getId())) {
            if (s.store() != store) continue;
            var channel = guild.getChannelById(StandardGuildMessageChannel.class, s.channelId());
            if (channel == null) continue;
            var problem = destinationProblem(guild, channel, role).or(() -> role.flatMap(r -> actorRoleProblem(actor, r, channel)));
            if (problem.isPresent()) return new SettingResult.Refused(problem.get());
        }
        long changed = subscriptions.setStoreRole(guild.getId(), store, role.map(Role::getId), actor.getId(), Instant.now());
        return changed == 0 ? new SettingResult.Saved("**" + store.label() + "** isn't on any more, so there was nothing to change.", false)
                : new SettingResult.Saved("**" + store.label() + "** now " + role.map(r -> "pings " + r.getAsMention()).orElse("posts without a ping") + ".", true);
    }

    // ------------------------------------------------------------------ role picker

    /**
     * Posts the public role picker in {@code channel}. The picker hands roles out on the admin's behalf, so the admin
     * needs Manage Roles and must be able to give each role; only roles members may safely give themselves are offered.
     */
    public static SettingResult postRolePicker(Guild guild, Member actor, GuildMessageChannel channel, FreebieSubscriptions subscriptions) {
        if (!actor.hasPermission(Permission.MANAGE_ROLES)) return new SettingResult.Refused("Posting a role picker needs **Manage Roles**.");
        var yours = actorChannelProblem(actor, channel);
        if (yours.isPresent()) return new SettingResult.Refused(yours.get());
        var roles = FreebieServerSetup.pickableRoles(guild, subscriptions.forGuild(guild.getId()));
        roles.keySet().removeIf(role -> !actor.canInteract(role));
        var dealRole = DealBoardSetup.pickableRole(guild).filter(actor::canInteract);
        if (roles.isEmpty() && dealRole.isEmpty())
            return new SettingResult.Refused("No section pings a role members can safely pick. A picker role must grant nothing beyond "
                    + "@everyone, have no channel overrides, and sit below both my role and yours (auto-setup creates such roles).");
        if (!guild.getSelfMember().hasPermission(channel, Permission.VIEW_CHANNEL, Permission.MESSAGE_SEND, Permission.MESSAGE_EMBED_LINKS))
            return new SettingResult.Refused("I can't post in " + channel.getAsMention() + ". Open the dashboard in the channel where the picker should go.");
        if (channel instanceof StandardGuildMessageChannel standard)
            FreebieServerSetup.postRolePanel(guild, standard, roles, dealRole, subscriptions, Instant.now());
        else channel.sendMessage(FreebieServerSetup.rolePanel(roles, dealRole)).complete();
        return new SettingResult.Saved("Role picker posted in " + channel.getAsMention() + ".", true);
    }

    // ------------------------------------------------------------------ auto-setup and Set Up Everything

    /** Auto-setup with the admin's answer about existing channels and roles ({@code picked}); see {@link FreebieAutoSetup#run}. */
    public static SettingResult autoSetup(Guild guild, Member actor, Set<FreebieSection> sections, boolean channelPerSection,
                                          FreebieSubscriptions subscriptions, List<FreebieExistingSetup.Found> picked, FreebieCatchUp post,
                                          FreebieSystem system) {
        return SettingResult.fromNotice(FreebieAutoSetup.run(guild, actor, sections, channelPerSection, subscriptions, picked, post, system));
    }

    /**
     * "Set Up Everything": every section in one shared channel with the games free now posted, then the Deals Board
     * when alerts were saved and the board is off.
     */
    public static SettingResult setUpEverything(Guild guild, Member actor, FreebieSubscriptions subscriptions, List<FreebieExistingSetup.Found> picked,
                                                FreebieSystem system, Optional<DealSystem> deals) {
        String notice = autoSetup(guild, actor, EnumSet.allOf(FreebieSection.class), false, subscriptions, picked, FreebieCatchUp.AUTO, system).notice();
        boolean saved = !subscriptions.forGuild(guild.getId()).isEmpty();
        if (saved && deals.isPresent() && deals.get().repository().board(guild.getId()).filter(DealRepository.Board::on).isEmpty())
            notice += "\n" + DealBoardSettings.autoSetup(guild, actor, deals.get()).notice();
        return SettingResult.fromNotice(notice);
    }

    static String labels(Set<FreebieStore> stores) {
        return String.join(", ", stores.stream().sorted().map(FreebieStore::label).toList());
    }
}
