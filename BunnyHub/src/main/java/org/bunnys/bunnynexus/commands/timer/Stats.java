package org.bunnys.bunnynexus.commands.timer;

import org.bunnys.bunnynexus.timers.TimerCards;
import net.dv8tion.jda.api.events.interaction.command.SlashCommandInteractionEvent;
import net.dv8tion.jda.api.interactions.commands.OptionType;
import net.dv8tion.jda.api.interactions.commands.build.OptionData;
import org.bunnys.bunnynexus.timers.Timers;

/** {@code /timer stats}: study time, streaks, levels and per-course progress. */
public final class Stats extends TimerSubcommand {
    public Stats() {
        setName("stats");
        setDescription("View your complete study statistics, streaks, and progress.");
        addOption(new OptionData(OptionType.STRING, "timezone",
                "Save your streak timezone, e.g. Africa/Cairo (default UTC)", false));
        // Read by the handler when it defers the reply.
        addOption(new OptionData(OptionType.BOOLEAN, "ephemeral", "Hide this from others? (Default: False)", false));
    }

    @Override
    void run(SlashCommandInteractionEvent event, String userId) {
        TimerCards.show(event.getHook(), new Timers(userId, event).statDisplay(string(event, "timezone")));
    }
}
