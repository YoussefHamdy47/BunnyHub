package org.bunnys.bunnynexus.commands.freebies;

import net.dv8tion.jda.api.interactions.commands.OptionType;
import net.dv8tion.jda.api.interactions.commands.build.OptionData;
import org.bunnys.bunnynexus.freebies.FreebieSystem;
import org.bunnys.bunnynexus.nintendo.SwitchNewsRules;
import org.bunnys.bunnynexus.nintendo.SwitchNewsSystem;
import org.bunnys.handler.BunnyHub;
import org.bunnys.handler.commands.BunnySubcommand;
import org.bunnys.handler.commands.context.CommandContext;
import org.bunnys.utils.Embeds;

/**
 * /freebie-admin switch-news [type] [auto]: the owner's record per Switch news type, and automatic posting on or off.
 * On only under the auto-on rule (a fixed title pattern, 20 decisions, 95% approved unchanged); trials and sales never.
 */
public final class SwitchAutoCommand extends BunnySubcommand {
    public SwitchAutoCommand() {
        setName("switch-news");
        setDescription("Switch news review record, and automatic posting per type");
        var type = new OptionData(OptionType.STRING, "type", "The kind of Switch news", false);
        for (var t : SwitchNewsRules.Type.values()) type.addChoice(t.name, t.id);
        addOption(type);
        addOption(new OptionData(OptionType.STRING, "auto", "Automatic posting for that type", false).addChoice("On", "on").addChoice("Off", "off"));
    }

    @Override public void execute(BunnyHub client, CommandContext ctx) {
        var system = FreebieSystem.current().orElse(null);
        String text;
        if (system == null) text = FreebieSystem.unavailable();
        else if (!system.config().isOwner(ctx.getUser().getId())) text = "Only freebie owners can use this.";
        else {
            String type = ctx.getString("type", ""), auto = ctx.getString("auto", "");
            if (!type.isEmpty() && !auto.isEmpty()) text = SwitchNewsSystem.setAuto(type, "on".equals(auto));
            else if (!auto.isEmpty()) text = "Pick the type too.";
            else text = SwitchNewsSystem.summary();
        }
        ctx.replyCard(org.bunnys.handler.cards.Card.fromEmbed(Embeds.of(null, "Switch news", text).build()), true);
    }
}
