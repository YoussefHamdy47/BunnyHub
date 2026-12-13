package org.bunnys.bunnynexus.settings;

import net.dv8tion.jda.api.entities.Guild;
import net.dv8tion.jda.api.entities.Member;
import net.dv8tion.jda.api.entities.Role;
import net.dv8tion.jda.api.entities.channel.middleman.StandardGuildMessageChannel;
import org.bunnys.bunnynexus.commands.freebies.DealBoardSetup;
import org.bunnys.bunnynexus.deals.DealRepository;
import org.bunnys.bunnynexus.deals.DealStore;
import org.bunnys.bunnynexus.deals.DealSystem;

import java.util.*;

/**
 * The Deals Board's settings rules (docs/WEBSITE_DESIGN.md section 7.4), shared by the Discord dashboard and later the
 * Bot API: the same destination check as free-game channels, then the save and its side effects (old board message
 * removed, board posted, role picker rebuilt). Moved from {@code DealBoardModal} with no change in behaviour or wording.
 */
public final class DealBoardSettings {
    private DealBoardSettings() {}

    /**
     * Turns the board on or changes it. Every launcher ticked means every launcher (stored as none); a cooldown that
     * isn't one of {@link DealRepository.Ping#CHOICES} becomes the default.
     */
    public static SettingResult save(Guild guild, StandardGuildMessageChannel channel, Optional<Role> role, Set<DealStore> stores, int hours,
                                     DealRepository.Style style, Member actor, DealSystem deals) {
        Map<DealStore, Optional<Role>> same = new EnumMap<>(DealStore.class);
        for (DealStore s : DealStore.values()) if (s.console()) same.put(s, role);
        return save(guild, channel, role, same, stores, hours, style, actor, deals);
    }

    /** As above, with each console's own ping role ({@code role} is the PC launchers'). */
    public static SettingResult save(Guild guild, StandardGuildMessageChannel channel, Optional<Role> role, Map<DealStore, Optional<Role>> consoleRoles,
                                     Set<DealStore> stores, int hours, DealRepository.Style style, Member actor, DealSystem deals) {
        var problem = GuildFreebieSettings.destinationProblem(guild, java.util.Objects.requireNonNull(actor, "actor"), channel, role);
        for (var consoleRole : consoleRoles.values())
            if (problem.isEmpty() && consoleRole.isPresent()) problem = GuildFreebieSettings.destinationProblem(guild, actor, channel, consoleRole);
        if (problem.isPresent()) return new SettingResult.Refused(problem.get());
        Set<DealStore> pinging = stores.size() == DealStore.values().length ? EnumSet.noneOf(DealStore.class) : stores;
        Map<DealStore, String> consoles = new EnumMap<>(DealStore.class);
        consoleRoles.forEach((s, r) -> r.ifPresent(x -> consoles.put(s, x.getId())));
        DealBoardSetup.save(guild, channel, role.map(Role::getId), consoles, pinging, hours, style, actor.getId(), deals);
        return new SettingResult.Saved("Deals Board on in " + channel.getAsMention() + ". It appears there in a moment.", true);
    }

    /** Turns the board off; a board message is removed (posts stay) and the role picker rebuilt. */
    public static SettingResult turnOff(Guild guild, String actorId, DealSystem deals) {
        var before = deals.repository().turnOff(guild.getId(), actorId, deals.now());
        // The board message, and one a move had not yet replaced; posts stay.
        before.ifPresent(b -> b.boardMessages().forEach(m -> deals.removeBoardMessage(guild.getId(), m.channelId(), m.messageId())));
        DealBoardSetup.refreshRolePanel(guild);
        return new SettingResult.Saved("Deals Board turned off.", true);
    }

    /** Creates or reuses #deals and @Deals and turns the board on there; see {@link DealBoardSetup#autoSetup}. */
    public static SettingResult autoSetup(Guild guild, Member actor, DealSystem deals) {
        return SettingResult.fromNotice(DealBoardSetup.autoSetup(guild, actor, deals));
    }
}
