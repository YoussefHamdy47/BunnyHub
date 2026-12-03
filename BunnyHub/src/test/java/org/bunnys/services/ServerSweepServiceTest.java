package org.bunnys.services;

import net.dv8tion.jda.api.JDA;
import net.dv8tion.jda.api.sharding.ShardManager;
import org.bunnys.handler.BunnyHub;
import org.bunnys.handler.database.MongoManager;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class ServerSweepServiceTest {
    JDA shard(JDA.Status status) {
        var jda = mock(JDA.class);
        when(jda.getStatus()).thenReturn(status);
        return jda;
    }

    @Test void everyShardMustBeConnected() {
        assertFalse(ServerSweepService.ready(null));
        assertTrue(ServerSweepService.ready(shard(JDA.Status.CONNECTED)));
        assertFalse(ServerSweepService.ready(shard(JDA.Status.ATTEMPTING_TO_RECONNECT)));
        var jda = shard(JDA.Status.CONNECTED);
        var shards = mock(ShardManager.class);
        when(jda.getShardManager()).thenReturn(shards);
        var other = shard(JDA.Status.LOADING_SUBSYSTEMS);
        when(shards.getShards()).thenReturn(List.of(jda, other));
        assertFalse(ServerSweepService.ready(jda));
        when(other.getStatus()).thenReturn(JDA.Status.CONNECTED);
        assertTrue(ServerSweepService.ready(jda));
        when(shards.getShardsQueued()).thenReturn(1);
        assertFalse(ServerSweepService.ready(jda), "a shard that hasn't started yet");
    }

    @Test void aShardThatDropsOutMakesEverythingPresent() {
        var jda = shard(JDA.Status.CONNECTED);
        var guilds = mock(net.dv8tion.jda.api.utils.cache.SnowflakeCacheView.class);
        when(guilds.size()).thenReturn(2L);
        when(jda.getGuildCache()).thenReturn(guilds);
        var seen = ServerSweepService.seen(jda);
        assertEquals(2, seen.servers());
        assertFalse(seen.present("123456789012345678"));
        when(jda.getStatus()).thenReturn(JDA.Status.DISCONNECTED);
        assertTrue(seen.present("123456789012345678"));
    }

    @Test void itReadsNothingBeforeThen() {
        var hub = mock(BunnyHub.class);
        var mongo = mock(MongoManager.class);
        var loading = shard(JDA.Status.LOADING_SUBSYSTEMS);
        when(mongo.isConnected()).thenReturn(true);
        when(hub.getMongoManager()).thenReturn(mongo);
        when(hub.getJDA()).thenReturn(loading);
        ServerSweepService.run(hub);
        verify(mongo, never()).getDatabase();
    }
}
