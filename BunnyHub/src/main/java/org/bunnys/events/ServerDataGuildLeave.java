package org.bunnys.events;

import net.dv8tion.jda.api.events.guild.GuildLeaveEvent;
import org.bunnys.bunnynexus.accounts.ServerData;
import org.bunnys.handler.BunnyHub;
import org.bunnys.handler.events.BunnyEvent;
import org.bunnys.utils.BunnyLog;
import org.bunnys.utils.FailureDiagnostics;

import java.util.concurrent.RejectedExecutionException;

/**
 * Removes everything stored about a server when the bot is removed from it (its settings, alerts and history). When it
 * can't run now, {@code ServerSweepService} finds the server missing and removes it after 7 days.
 */
@SuppressWarnings("unused") // Discovered reflectively by EventLoader.
public class ServerDataGuildLeave extends BunnyEvent {
    public ServerDataGuildLeave(BunnyHub client) { super(client); }

    @Override
    public void onGuildLeave(GuildLeaveEvent event) {
        var mongo = client.getMongoManager();
        if (mongo == null || !mongo.isConnected()) return;
        String guildId = event.getGuild().getId();
        try {
            // Database work never runs on the gateway thread.
            client.getCommandExecutor().execute(() -> {
                // Added back in the meantime: the server's new records are not this removal's.
                if (event.getJDA().getGuildById(guildId) != null) return;
                try {
                    var data = new ServerData(mongo.getDatabase());
                    // Another bot's records (a wrong token), or nobody's yet: not ours to remove. The sweep decides.
                    if (!data.belongsTo(event.getJDA().getSelfUser().getApplicationId())) return;
                    data.delete(guildId);
                }
                catch (RuntimeException failure) {
                    BunnyLog.warning("[ServerData] Could not remove the records of a left server; the sweep will | " + FailureDiagnostics.describe(failure));
                }
            });
        } catch (RejectedExecutionException busy) {
            BunnyLog.warning("[ServerData] Busy; the sweep removes the records of a left server.");
        }
    }
}
