package org.bunnys.bunnynexus.activity;

import net.dv8tion.jda.api.JDA;
import net.dv8tion.jda.api.entities.Guild;
import net.dv8tion.jda.api.entities.SelfUser;
import net.dv8tion.jda.api.entities.channel.concrete.TextChannel;
import net.dv8tion.jda.api.sharding.ShardManager;
import org.bunnys.Deployment;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class BotActivityTest {
    Guild guild(String id, int members) {
        var guild = mock(Guild.class);
        when(guild.getId()).thenReturn(id);
        when(guild.getName()).thenReturn("A **server** @everyone");
        when(guild.getMemberCount()).thenReturn(members);
        return guild;
    }

    JDA production() {
        var jda = mock(JDA.class);
        var self = mock(SelfUser.class);
        when(self.getId()).thenReturn(Deployment.PRODUCTION_APPLICATION_ID);
        when(jda.getSelfUser()).thenReturn(self);
        return jda;
    }

    @Test void joinAndLeaveTotalsDoNotDependOnCacheUpdateOrder() {
        var jda = production();
        var first = guild("100000000000000001", 20);
        var changed = guild("100000000000000002", 30);
        when(jda.getGuilds()).thenReturn(List.of(first));
        assertEquals(new BotActivity.Totals(2, 50), BotActivity.totals(jda, changed, true));
        when(jda.getGuilds()).thenReturn(List.of(first, changed));
        assertEquals(new BotActivity.Totals(2, 50), BotActivity.totals(jda, changed, true));
        assertEquals(new BotActivity.Totals(1, 20), BotActivity.totals(jda, changed, false));
        when(jda.getGuilds()).thenReturn(List.of(first));
        assertEquals(new BotActivity.Totals(1, 20), BotActivity.totals(jda, changed, false));
    }

    @Test void countsAndDestinationIncludeOtherShards() {
        var jda = production();
        var shards = mock(ShardManager.class);
        when(jda.getShardManager()).thenReturn(shards);
        var support = guild(BotActivity.GUILD_ID, 307);
        var other = guild("100000000000000002", 40);
        when(shards.getGuilds()).thenReturn(List.of(support, other));
        when(shards.getGuildById(BotActivity.GUILD_ID)).thenReturn(support);
        var channel = mock(TextChannel.class);
        when(support.getTextChannelById(BotActivity.CHANNEL_ID)).thenReturn(channel);
        when(channel.canTalk()).thenReturn(true);
        assertEquals(new BotActivity.Totals(2, 347), BotActivity.totals(jda));
        assertSame(channel, BotActivity.channel(jda));
        when(channel.canTalk()).thenReturn(false);
        assertNull(BotActivity.channel(jda));
    }

    @Test void testBotCannotPostInTheProductionActivityChannel() {
        var jda = production();
        when(jda.getSelfUser().getId()).thenReturn(Deployment.TEST_APPLICATION_ID);
        assertFalse(BotActivity.enabled(jda));
        assertNull(BotActivity.channel(jda));
        verify(jda, never()).getGuildById(anyString());
    }

    @Test void cardsShowUsefulTotalsAndNeverEnableMentions() {
        var at = Instant.parse("2026-12-14T10:00:00Z");
        var totals = new BotActivity.Totals(84, 91305);
        var joined = BotActivity.membership(guild("100000000000000001", 10), true, totals, at);
        var left = BotActivity.membership(guild("100000000000000001", 10), false, totals, at);
        assertTrue(joined.plainText().contains("joined a server"));
        assertTrue(left.plainText().contains("left a server"));
        assertTrue(joined.plainText().contains("A \\*\\*server\\*\\*"));
        var stats = BotActivity.daily(totals, at, at.minusSeconds(90060).toEpochMilli(), 42, 12, "4.0.0");
        assertTrue(stats.plainText().contains("91,305"));
        assertTrue(stats.plainText().contains("1d 1h 1m"));
        assertTrue(stats.plainText().contains("2026-12-14"));
        assertTrue(stats.plainText().contains("include bots and overlapping memberships"));
        for (var card : List.of(joined, left, stats)) {
            assertTrue(card.message().getMentionedUsers().isEmpty());
            assertTrue(card.message().getMentionedRoles().isEmpty());
        }
    }

    @Test void statsWaitUntilEveryShardIsConnected() {
        var jda = production();
        when(jda.getStatus()).thenReturn(JDA.Status.CONNECTED);
        assertTrue(BotActivity.ready(jda));
        var shards = mock(ShardManager.class);
        when(jda.getShardManager()).thenReturn(shards);
        when(shards.getShards()).thenReturn(List.of(jda));
        assertTrue(BotActivity.ready(jda));
        when(shards.getShardsQueued()).thenReturn(1);
        assertFalse(BotActivity.ready(jda));
        when(shards.getShardsQueued()).thenReturn(0);
        when(jda.getStatus()).thenReturn(JDA.Status.ATTEMPTING_TO_RECONNECT);
        assertFalse(BotActivity.ready(jda));
    }
}
