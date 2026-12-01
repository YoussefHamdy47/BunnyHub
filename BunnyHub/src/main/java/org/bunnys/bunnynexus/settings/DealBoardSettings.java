package org.bunnys.bunnynexus.settings;

import net.dv8tion.jda.api.entities.Guild;
import net.dv8tion.jda.api.entities.Member;
import net.dv8tion.jda.api.entities.Role;
import net.dv8tion.jda.api.entities.channel.middleman.StandardGuildMessageChannel;
import org.bunnys.bunnynexus.commands.freebies.DealBoardSetup;
import org.bunnys.bunnynexus.deals.DealRepository;
import org.bunnys.bunnynexus.deals.DealStore;
import org.bunnys.bunnynexus.deals.DealSystem;

import java.util.EnumSet;
import java.util.Optional;
import java.util.Set;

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
        var problem = GuildFreebieSettings.destinationProblem(guild, java.util.Objects.requireNonNull(actor, "actor"), channel, role);
        if (problem.isPresent()) return new SettingResult.Refused(problem.get());
        Set<DealStore> pinging = stores.size() == DealStore.values().length ? EnumSet.noneOf(DealStore.class) : stores;
        DealBoardSetup.save(guild, channel, role.map(Role::getId), pinging, hours, style, actor.getId(), deals);
        return new SettingResult.Saved("Deals Board on in " + channel.getAsMention() + ". It appears there in a moment.", true);
    }

    /** Turns the board off; a board message is removed (posts stay) and the role picker rebuilt. */
    public static SettingResult turnOff(Guild guild, String actorId, DealSystem deals) {
        var before = deals.repository().turnOff(guild.getId(), actorId, deals.now());
        before.filter(b -> b.messageId().isPresent() && b.style() == DealRepository.Style.BOARD)
                .ifPresent(b -> deals.removeBoardMessage(guild.getId(), b.channelId(), b.messageId().get()));
        DealBoardSetup.refreshRolePanel(guild);
        return new SettingResult.Saved("Deals Board turned off.", true);
    }

    /** Creates or reuses #deals and @Deals and turns the board on there; see {@link DealBoardSetup#autoSetup}. */
    public static SettingResult autoSetup(Guild guild, Member actor, DealSystem deals) {
        return SettingResult.fromNotice(DealBoardSetup.autoSetup(guild, actor, deals));
    }
}
