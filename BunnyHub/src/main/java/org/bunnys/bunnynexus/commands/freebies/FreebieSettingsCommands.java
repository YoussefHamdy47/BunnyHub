package org.bunnys.bunnynexus.commands.freebies;

import net.dv8tion.jda.api.Permission;
import net.dv8tion.jda.api.components.actionrow.ActionRow;
import net.dv8tion.jda.api.entities.Guild;
import net.dv8tion.jda.api.entities.MessageEmbed;
import net.dv8tion.jda.api.entities.Role;
import net.dv8tion.jda.api.entities.channel.middleman.StandardGuildMessageChannel;
import org.bunnys.bunnynexus.freebies.FreebieSystem;
import org.bunnys.handler.commands.context.CommandContext;
import org.bunnys.utils.Embeds;

import java.util.List;
import java.util.Optional;

/**
 * {@code /freebie}: opens the dashboard, which is the one place to set up, change and turn off free-game alerts.
 * Also the destination check shared by every way of saving a section.
 */
public final class FreebieSettingsCommands {
    private FreebieSettingsCommands() {}

    /** Runs on the command worker after the handler deferred an ephemeral reply. */
    public static void openDashboard(CommandContext ctx) {
        if (!ctx.isFromGuild() || ctx.getMember() == null) {
            ctx.replyTransient(Embeds.error("Free-game alerts", "Use this inside a server.")); return;
        }
        // Run from someone's account install in a server the bot hasn't joined: nothing to set up there yet.
        if (ctx.getGuild().isDetached()) {
            ctx.replyTransient(Embeds.error("Free-game alerts", "Add me to this server first, then run this again.")); return;
        }
        if (!ctx.getMember().hasPermission(Permission.MANAGE_SERVER)) {
            ctx.replyTransient(Embeds.error("Free-game alerts", "You need **Manage Server** to change free-game alerts.")); return;
        }
        var system = FreebieSystem.current().orElse(null);
        if (system == null) { ctx.replyTransient(Embeds.error("Free-game alerts", "Free-game alerts are not available right now.")); return; }
        var reply = FreebieDashboard.dashboard(ctx.getGuild(), system.subscriptions().forGuild(ctx.getGuild().getId()), null);
        ctx.replyCard(reply.card(), true);
    }

    // The destination check moved to org.bunnys.bunnynexus.settings.GuildFreebieSettings.destinationProblem.

    /** Ephemeral answer, optionally with follow-up controls; sent and edited as a Components V2 card. */
    public record Reply(MessageEmbed embed, List<ActionRow> rows) {
        public org.bunnys.handler.cards.Card card() { return org.bunnys.handler.cards.Card.fromEmbed(embed, rows); }
    }
}
