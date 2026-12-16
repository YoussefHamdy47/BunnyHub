package org.bunnys.bunnynexus.freebies;

import net.dv8tion.jda.api.JDA;
import net.dv8tion.jda.api.entities.Guild;
import java.util.HashSet;
import java.util.Set;
import java.util.function.Consumer;
import java.util.function.Supplier;

/** Quietly rebuild saved role pickers once per start, in small batches after all shards are ready. */
final class FreebieRolePanelRefresh implements Runnable {
    static final int BATCH = 25;
    private final Supplier<JDA> jda;
    private final Consumer<Guild> refresh;
    private final Set<String> refreshed = new HashSet<>();

    FreebieRolePanelRefresh(Supplier<JDA> jda, Consumer<Guild> refresh) { this.jda = jda; this.refresh = refresh; }

    @Override public void run() {
        var api = jda.get();
        if (api == null) return;
        var shards = api.getShardManager();
        if (shards == null ? api.getStatus() != JDA.Status.CONNECTED
                : shards.getShardsQueued() != 0 || shards.getShards().isEmpty()
                || shards.getShards().stream().anyMatch(s -> s.getStatus() != JDA.Status.CONNECTED)) return;
        int checked = 0;
        for (var guild : shards == null ? api.getGuilds() : shards.getGuilds()) {
            if (refreshed.contains(guild.getId())) continue;
            refresh.accept(guild); // A synchronous failure leaves this guild for the next tick.
            refreshed.add(guild.getId());
            if (++checked >= BATCH) break;
        }
    }
}
