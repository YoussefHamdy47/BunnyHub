package org.bunnys.services;

import net.dv8tion.jda.api.JDA;
import org.bunnys.bunnynexus.accounts.ServerData;
import org.bunnys.handler.BunnyHub;
import org.bunnys.handler.BunnyService;
import org.bunnys.utils.BunnyLog;
import org.bunnys.utils.FailureDiagnostics;

import java.time.Instant;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

/** Looks every few hours for servers the bot was removed from while it was offline ({@link ServerData#sweep}). */
@SuppressWarnings("unused") // Discovered reflectively by BunnyServices.
public final class ServerSweepService implements BunnyService {
    static final long FIRST_MINUTES = 15, EVERY_MINUTES = 6 * 60;
    private ScheduledExecutorService executor;

    @Override public String name() { return "server-sweep"; }

    @Override public void start(BunnyHub client) {
        executor = Executors.newSingleThreadScheduledExecutor(Thread.ofPlatform().name("ServerSweep").daemon().factory());
        executor.scheduleWithFixedDelay(() -> {
            try { run(client); }
            catch (RuntimeException failure) { BunnyLog.warning("[ServerData] Sweep failed | " + FailureDiagnostics.describe(failure)); }
        }, FIRST_MINUTES, EVERY_MINUTES, TimeUnit.MINUTES);
    }

    static void run(BunnyHub client) {
        JDA jda = client.getJDA();
        var mongo = client.getMongoManager();
        if (!ready(jda) || mongo == null || !mongo.isConnected()) return;
        var swept = new ServerData(mongo.getDatabase()).sweep(Instant.now(), jda.getSelfUser().getApplicationId(), seen(jda));
        swept.braked().ifPresent(why -> BunnyLog.warning("[ServerData] Sweep stopped: " + why + ". Nothing more was removed."));
        if (!swept.removed().isEmpty()) BunnyLog.info("[ServerData] Removed the records of " + swept.removed().size() + " server(s) missing for 7 days.");
    }

    /** Across every shard. A shard that drops out during the sweep makes everything present, so nothing more is removed. */
    static ServerData.Seen seen(JDA jda) {
        var shards = jda.getShardManager();
        return new ServerData.Seen() {
            @Override public long servers() { return shards == null ? jda.getGuildCache().size() : shards.getGuildCache().size(); }
            @Override public boolean present(String id) {
                return !ready(jda) || (shards == null ? jda.getGuildById(id) : shards.getGuildById(id)) != null;
            }
            @Override public boolean unavailable(String id) {
                long guild = Long.parseLong(id);
                return shards == null ? jda.isUnavailable(guild) : shards.getShards().stream().anyMatch(s -> s.isUnavailable(guild));
            }
        };
    }

    /** Every shard is connected, so a server that isn't in the cache really isn't there. */
    static boolean ready(JDA jda) {
        if (jda == null) return false;
        var shards = jda.getShardManager();
        if (shards == null) return jda.getStatus() == JDA.Status.CONNECTED;
        return shards.getShardsQueued() == 0 && shards.getShards().stream().allMatch(s -> s.getStatus() == JDA.Status.CONNECTED);
    }

    @Override public void shutdown() { if (executor != null) executor.shutdownNow(); }
}
