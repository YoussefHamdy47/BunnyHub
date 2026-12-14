package org.bunnys.events;

import net.dv8tion.jda.api.JDA;
import net.dv8tion.jda.api.entities.Guild;
import net.dv8tion.jda.api.entities.SelfUser;
import net.dv8tion.jda.api.entities.channel.concrete.TextChannel;
import net.dv8tion.jda.api.events.guild.GuildJoinEvent;
import net.dv8tion.jda.api.events.guild.GuildLeaveEvent;
import net.dv8tion.jda.api.events.session.ReadyEvent;
import net.dv8tion.jda.api.requests.restaction.MessageCreateAction;
import net.dv8tion.jda.api.utils.messages.MessageCreateData;
import org.bunnys.Deployment;
import org.bunnys.bunnynexus.activity.BotActivity;
import org.bunnys.handler.BunnyHub;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class BotGuildActivityTest {
    @Test void actualJoinsAndLeavesNotifyTheChosenChannelButStartupDoesNot() {
        var client = mock(BunnyHub.class);
        var jda = mock(JDA.class);
        var self = mock(SelfUser.class);
        var support = mock(Guild.class);
        var other = mock(Guild.class);
        var channel = mock(TextChannel.class);
        var send = mock(MessageCreateAction.class, RETURNS_SELF);
        when(client.getJDA()).thenReturn(jda);
        when(jda.getSelfUser()).thenReturn(self);
        when(self.getId()).thenReturn(Deployment.PRODUCTION_APPLICATION_ID);
        when(jda.getGuildById(BotActivity.GUILD_ID)).thenReturn(support);
        when(support.getTextChannelById(BotActivity.CHANNEL_ID)).thenReturn(channel);
        when(channel.canTalk()).thenReturn(true);
        when(channel.sendMessage(any(MessageCreateData.class))).thenReturn(send);
        when(other.getId()).thenReturn("100000000000000001");
        when(other.getName()).thenReturn("New server");
        when(other.getMemberCount()).thenReturn(50);
        when(jda.getGuilds()).thenReturn(List.of());
        var listener = new BotGuildActivity(client);
        listener.onReady(mock(ReadyEvent.class));
        verifyNoInteractions(channel);
        listener.onGuildJoin(new GuildJoinEvent(jda, 1, other));
        listener.onGuildLeave(new GuildLeaveEvent(jda, 2, other));
        var messages = ArgumentCaptor.forClass(MessageCreateData.class);
        verify(channel, times(2)).sendMessage(messages.capture());
        verify(send, times(2)).setAllowedMentions(List.of());
        assertTrue(messages.getAllValues().stream().allMatch(m -> m.getMentionedUsers().isEmpty()));
    }
}
