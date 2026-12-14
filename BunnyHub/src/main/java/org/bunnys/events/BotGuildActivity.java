package org.bunnys.events;

import net.dv8tion.jda.api.events.guild.GuildJoinEvent;
import net.dv8tion.jda.api.events.guild.GuildLeaveEvent;
import org.bunnys.bunnynexus.activity.BotActivity;
import org.bunnys.handler.BunnyHub;
import org.bunnys.handler.events.BunnyEvent;

import java.time.Instant;

/** Actual joins/leaves only: ready, reconnect and temporary guild-unavailable events do not post. */
@SuppressWarnings("unused") // Discovered reflectively by EventLoader.
public final class BotGuildActivity extends BunnyEvent {
    public BotGuildActivity(BunnyHub client) { super(client); }

    @Override public void onGuildJoin(GuildJoinEvent event) {
        BotActivity.notifyMembership(client, event.getGuild(), true, Instant.now());
    }

    @Override public void onGuildLeave(GuildLeaveEvent event) {
        BotActivity.notifyMembership(client, event.getGuild(), false, Instant.now());
    }
}
