package org.bunnys.bunnynexus.freebies;

import net.dv8tion.jda.api.JDA;
import net.dv8tion.jda.api.entities.Guild;
import net.dv8tion.jda.api.sharding.ShardManager;
import org.junit.jupiter.api.Test;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.IntStream;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class FreebieRolePanelRefreshTest {
    @Test void waitsForReadyThenRefreshesEachGuildOnceInBoundedBatches() {
        var api = mock(JDA.class);
        var guilds = IntStream.range(0, 30).mapToObj(i -> {
            var g = mock(Guild.class); when(g.getId()).thenReturn("" + i); return g;
        }).toList();
        when(api.getGuilds()).thenReturn(guilds);
        when(api.getStatus()).thenReturn(JDA.Status.LOADING_SUBSYSTEMS);
        List<Guild> calls = new ArrayList<>();
        var job = new FreebieRolePanelRefresh(() -> api, calls::add);
        job.run(); assertTrue(calls.isEmpty());
        when(api.getStatus()).thenReturn(JDA.Status.CONNECTED);
        job.run(); assertEquals(25, calls.size());
        job.run(); assertEquals(guilds, calls);
        job.run(); assertEquals(guilds, calls);
    }

    @Test void checksOtherShardsAndRetriesAFailedGuild() {
        var api = mock(JDA.class);
        var shards = mock(ShardManager.class);
        var guild = mock(Guild.class); when(guild.getId()).thenReturn("1");
        when(api.getShardManager()).thenReturn(shards);
        when(shards.getShards()).thenReturn(List.of(api));
        when(shards.getGuilds()).thenReturn(List.of(guild));
        when(api.getStatus()).thenReturn(JDA.Status.CONNECTED);
        when(shards.getShardsQueued()).thenReturn(1);
        var calls = new AtomicInteger();
        var job = new FreebieRolePanelRefresh(() -> api, g -> {
            if (calls.incrementAndGet() == 1) throw new IllegalStateException("temporary failure");
        });
        job.run(); assertEquals(0, calls.get());
        when(shards.getShardsQueued()).thenReturn(0);
        assertThrows(IllegalStateException.class, job::run);
        job.run(); job.run(); assertEquals(2, calls.get());
    }
}
